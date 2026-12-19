package com.lianji.fitlog;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** stdin: sorted ISO date and daily weight, comma-separated, one independent series per invocation. */
public final class Backtest {
    public static void main(String[] args) throws Exception {
        List<Journal.Weight> rows = new ArrayList<>();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        String line;
        while ((line = in.readLine()) != null) {
            String[] fields = line.split(",");
            LocalDate date = LocalDate.parse(fields[0]);
            if (!rows.isEmpty() && !date.isAfter(rows.get(rows.size() - 1).date)) {
                throw new IllegalArgumentException("Expected unique increasing dates");
            }
            rows.add(new Journal.Weight(date, Double.parseDouble(fields[1]), true));
        }
        LocalDate end = rows.get(rows.size() - 1).date;
        int first = 0;
        for (int i = 0; i < rows.size(); i++) {
            Journal.Weight now = rows.get(i);
            while (rows.get(first).date.isBefore(now.date.minusDays(RecordForecast.DAYS - 1))) first++;
            List<Journal.Weight> past = rows.subList(first, i + 1);
            for (Journal.Direction direction : new Journal.Direction[]{Journal.Direction.LOSS, Journal.Direction.GAIN}) {
                double step = direction == Journal.Direction.GAIN ? 1 : -1;
                Journal.Goal goal = new Journal.Goal(now.value * (1 + step * 0.015), direction);
                RecordForecast forecast = RecordForecast.estimate(past, now.date, goal);
                if (forecast == null || forecast.probability.length == 0) continue;
                RecordForecast baseline = RecordForecast.estimate(past, now.date, goal, false);
                for (int k = 0; k < forecast.probability.length; k++) {
                    int h = RecordForecast.HORIZONS[k];
                    LocalDate deadline = now.date.plusDays(h);
                    if (deadline.isAfter(end)) continue;
                    int hit = 0;
                    for (int j = i + 1; j < rows.size() && !rows.get(j).date.isAfter(deadline); j++) {
                        if (goal.gap(rows.get(j).value) <= 1e-9) {
                            hit = 1;
                            break;
                        }
                    }
                    System.out.printf(Locale.ROOT, "%s,%s,%d,%.10f,%.10f,%d%n", now.date, direction, h,
                            forecast.probability[k], baseline.probability[k], hit);
                }
            }
        }
    }
}
