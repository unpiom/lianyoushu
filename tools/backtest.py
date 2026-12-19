"""Run from the repository root with a JDK and Python 3.9+, passing four downloaded files."""
import csv
import datetime as dt
import hashlib
import io
import json
from pathlib import Path
import statistics
import subprocess
import sys
import tempfile

FILES = [
    ("DASL", "77eaf94e13b08e23fdba37482536d61f09989ffe50870bb43eaebfe2055bc3b4"),
    ("Figshare", "06eb61d89b76f99121766cfdaa99f1b867812c50d2f56353ab8549030ab3fe0b"),
    ("VITALISE", "80c4eac7368aad68a6ee600248d8dec24dc1506c5e267f4bf121b28ce48aacc2"),
]


def read_series(file, name, expected):
    data = Path(file).read_bytes()
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError("Source file differs from the documented snapshot: " + name)
    days = {}
    if name == "VITALISE":
        for item in json.loads(data):
            weight = item["physiological_monitoring"]["body_weight"]
            day = dt.datetime.fromisoformat(weight["effective_time_frame"]["date_time"]).date()
            days.setdefault(day, []).append(float(weight["body_weight"]["value"]))
        return "".join(f"{day},{statistics.mean(days[day])}\n" for day in sorted(days))
    table = csv.reader(io.StringIO(data.decode("utf-8-sig")), delimiter="\t" if name == "DASL" else ",")
    next(table)
    for row in table:
        date = dt.datetime.strptime(row[0], "%m/%d/%Y" if name == "DASL" else "%B %d, %Y %I:%M:%S %p")
        days.setdefault(date.date(), []).append(float(row[1]))
    return "".join(f"{day},{statistics.mean(days[day])}\n" for day in sorted(days))


def report(name, scores):
    for h in (7, 14, 56):
        group = [r for r in scores if int(r[2]) == h]
        for direction in ("ALL", "LOSS", "GAIN"):
            sample = [r for r in group if direction == "ALL" or r[1] == direction]
            if not sample:
                print(f"{name},{h},{direction},0,NA,NA")
                continue
            brier = [statistics.mean((float(r[k]) - int(r[5]))**2 for r in sample) for k in (3, 4)]
            print(f"{name},{h},{direction},{len(sample)},{brier[0]:.5f},{brier[1]:.5f}")
        for i in range(5):
            bucket = [r for r in group if min(4, int(float(r[3])*5)) == i]
            if not bucket:
                continue
            p = statistics.mean(float(r[3]) for r in bucket)
            y = statistics.mean(int(r[5]) for r in bucket)
            print(f"bin,{name},{h},{i},{len(bucket)},{p:.5f},{y:.5f}")


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit("python tools/backtest.py fitness.txt weight.csv vitalise.json plos.csv")
    src = Path("app/src/main/java/com/lianji/fitlog")
    with tempfile.TemporaryDirectory() as out:
        subprocess.run(["javac", "-encoding", "UTF-8", "-d", out, src / "Journal.java",
                        src / "WorkoutClock.java", src / "RecordForecast.java", "tools/Backtest.java"], check=True)
        def evaluate(series):
            scores = subprocess.run(["java", "-cp", out, "com.lianji.fitlog.Backtest"], text=True,
                                    input=series, capture_output=True, check=True).stdout
            return list(csv.reader(io.StringIO(scores)))

        for file, (name, digest) in zip(sys.argv[1:4], FILES):
            series = read_series(file, name, digest)
            print(name, len(series.splitlines()), "days")
            report(name, evaluate(series))

        data = Path(sys.argv[4]).read_bytes()
        if hashlib.sha256(data).hexdigest() != "bab8ba05988432190a1a04fddf8d040f0cfaa962c2ef5f996561416cf1ab6b7e":
            raise ValueError("Unexpected PLOS supplement")
        people = {}
        for row in csv.DictReader(io.StringIO(data.decode("utf-8-sig"))):
            if row["body_weight"] != "NA":
                day = dt.date(2000, 1, 1) + dt.timedelta(days=int(row["day"]))
                people.setdefault(row["subject"], {})[day] = float(row["body_weight"])
        scores = []
        for days in people.values():
            scores.extend(evaluate("".join(f"{day},{days[day]}\n" for day in sorted(days))))
        print("PLOS", len(people), "people", sum(map(len, people.values())), "days")
        report("PLOS", scores)
