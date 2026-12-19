package com.lianji.fitlog;

import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

import static com.lianji.fitlog.Ui.*;
import static com.lianji.fitlog.MainActivity.kg;

final class AnalysisCards {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M/d", Locale.CHINA);
    private final MainActivity activity;
    private final Ui ui;

    AnalysisCards(MainActivity activity, Ui ui) {
        this.activity = activity;
        this.ui = ui;
    }

    View forecast(RecordForecast forecast) {
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading("称重达标记录预测", 18), 1, 0);
        title.addView(ui.pill("实验", TINT, GREEN));
        ui.add(card, title, 0);
        ui.add(card, ui.text("从明天起，至少记录一次达标体重的可能性。", 14, TEXT, false), 8);
        if (forecast == null) {
            ui.add(card, ui.text("近 7 天至少要有 3 天称重记录。", 13, MUTED, false), 8);
            return card;
        }
        if (forecast.probability.length == 0) {
            ui.add(card, ui.text("历史样本不足。可用的 7 天观察窗口已有 " + forecast.windows
                    + " 个，至少需要 " + RecordForecast.MIN_WINDOWS + " 个。", 13, MUTED, false), 8);
        } else {
            LinearLayout row = ui.row();
            row.setGravity(Gravity.TOP);
            for (int i = 0; i < RecordForecast.HORIZONS.length; i++) {
                LinearLayout column = ui.column();
                String label = RecordForecast.HORIZONS[i] + " 天内";
                ui.add(column, ui.text(label, 13, MUTED, false), 0);
                String value = "—";
                if (i < forecast.probability.length) {
                    double p = forecast.probability[i];
                    value = p < 0.05 ? "<5%" : p > 0.95 ? ">95%" : Math.round(p * 20) * 5 + "%";
                }
                ui.add(column, ui.text(value, 21, GREEN, true), 4);
                ui.weighted(row, column, 1, i == 0 ? 0 : 6);
            }
            ui.add(card, row, 14);
            String extra = forecast.probability.length < 3 ? "横线表示历史不足。" : "";
            ui.add(card, ui.text("参考 " + forecast.windows + " 个历史窗口。" + extra
                    + "漏记会影响估计，长期预测误差可能较大。", 13, MUTED, false), 10);
        }
        ui.add(card, ui.secondary("了解估算方法", () -> new AlertDialog.Builder(activity)
                .setTitle("怎样理解这个概率")
                .setMessage("趋势线反映整体变化。这里统计未来实际记录中是否至少有一次达到目标，含等于目标。没称重的日子不补值，整个窗口没记录就没有达标记录。\n\n"
                        + "取近一年内的历史窗口。起点前 7 天（含当天）至少有 3 天称重，且后续观察期已结束。以最近一次体重和 7 天均重的平均值为参照，"
                        + "把过去的波动按原方向和反方向各模拟一次，再统计达标比例。各期限共用同一批窗口。\n\n"
                        + "窗口可能重叠。公开数据回测中，不同人和不同方向的表现有差异。结果未经个人校准，仅供参考。")
                .setPositiveButton("知道了", null).show()), 10);
        return card;
    }

    View training(TrainingStats stats) {
        LinearLayout card = ui.card();
        ui.add(card, ui.heading("近 28 天训练分析", 18), 0);
        LocalDate end = stats.end;
        ui.add(card, ui.text("截至 " + MainActivity.FULL_DATE.format(end) + "，含临时训练", 13, MUTED, false), 5);
        TrainingStats.Period a = stats.previous, b = stats.recent;
        if (a.sessions + b.sessions == 0) {
            ui.add(card, ui.text("这段时间还没有已完成的训练。", 14, MUTED, false), 12);
            return card;
        }
        row(card, "统计区间", range(end.minusDays(14)), range(end));
        ui.divider(card, 8);
        row(card, "训练天数", String.valueOf(a.days.size()), String.valueOf(b.days.size()));
        row(card, "打卡次数", String.valueOf(a.sessions), String.valueOf(b.sessions));
        row(card, "其中临时", String.valueOf(a.temporary), String.valueOf(b.temporary));
        row(card, "已记时长", time(a), time(b));
        totals(card, a.total, b.total);
        ui.divider(card, 11);
        ui.add(card, ui.text("负重总量为每组重量乘次数后求和。仅统计已填字段，缺失项显示为横线。", 12, MUTED, false), 9);
        String volume = a.total.sets + b.total.sets == 0 ? "" : "，" + (a.total.withVolume + b.total.withVolume)
                + "/" + (a.total.sets + b.total.sets) + " 组可算负重总量";
        ui.add(card, ui.text("两段合计有 " + (a.timed + b.timed) + "/" + (a.sessions + b.sessions)
                + " 次打卡记录时长" + volume + "。", 12, MUTED, false), 4);
        if (!stats.movements.isEmpty()) {
            ui.add(card, ui.secondary("按动作比较（" + stats.movements.size() + "）", () -> movements(stats)), 12);
        } else {
            ui.add(card, ui.text("保存逐组记录后可按动作比较。", 13, MUTED, false), 8);
        }
        return card;
    }

    private static String range(LocalDate end) {
        return DATE.format(end.minusDays(13)) + "–" + DATE.format(end);
    }

    private static String time(TrainingStats.Period period) {
        return period.timed == 0 ? "—" : Ui.duration(period.seconds);
    }

    private void row(LinearLayout body, String label, String a, String b) {
        LinearLayout row = ui.row();
        ui.weighted(row, ui.text(label, 13, MUTED, false), 1, 0);
        TextView left = ui.text(a, 13, TEXT, false);
        TextView right = ui.text(b, 13, GREEN, true);
        left.setGravity(Gravity.END);
        right.setGravity(Gravity.END);
        ui.weighted(row, left, 1.2f, 4);
        ui.weighted(row, right, 1.2f, 4);
        ui.add(body, row, 9);
    }

    private void totals(LinearLayout card, TrainingStats.Totals a, TrainingStats.Totals b) {
        row(card, "已记组数", String.valueOf(a.sets), String.valueOf(b.sets));
        row(card, "动作次数", a.withReps == 0 ? "—" : String.valueOf(a.reps),
                b.withReps == 0 ? "—" : String.valueOf(b.reps));
        row(card, "负重总量", a.withVolume == 0 ? "—" : kg(a.volume) + " kg",
                b.withVolume == 0 ? "—" : kg(b.volume) + " kg");
    }

    private void movements(TrainingStats stats) {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = ui.column();
        ui.padding(body, 20, 8, 20, 20);
        scroll.addView(body);
        ui.add(body, ui.text("按训练时保存的动作名称合并。", 13, MUTED, false), 0);
        for (Map.Entry<String, TrainingStats.Movement> item : stats.movements.entrySet()) {
            TrainingStats.Totals a = item.getValue().previous, b = item.getValue().recent;
            ui.divider(body, 12);
            ui.add(body, ui.heading(item.getKey(), 16), 12);
            row(body, "统计区间", range(stats.end.minusDays(14)), range(stats.end));
            totals(body, a, b);
            row(body, "最高负重", a.maxLoad == null ? "—" : kg(a.maxLoad) + " kg",
                    b.maxLoad == null ? "—" : kg(b.maxLoad) + " kg");
            row(body, "可算总量", a.withVolume + "/" + a.sets + " 组", b.withVolume + "/" + b.sets + " 组");
        }
        new AlertDialog.Builder(activity).setTitle("动作变化").setView(scroll).setPositiveButton("完成", null).show();
    }
}
