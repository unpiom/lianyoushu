package com.lianji.fitlog;

import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.lianji.fitlog.MainActivity.*;
import static com.lianji.fitlog.Ui.*;

final class WeightPage {
    private final MainActivity activity;
    private final Ui ui;
    private final Editors editors;
    private final LocalDate today;
    private final JournalTasks tasks;
    private final ArrayList<String> cursors;
    private boolean loading;

    WeightPage(MainActivity activity, Ui ui, Editors editors, LocalDate today,
               JournalTasks tasks, ArrayList<String> cursors) {
        this.activity = activity;
        this.ui = ui;
        this.editors = editors;
        this.today = today;
        this.tasks = tasks;
        this.cursors = cursors;
    }

    void show(LinearLayout page, Readings readings, List<Journal.Weight> weights) {
        Double todayWeight = readings.todayWeight;
        if (todayWeight == null) ui.add(page, ui.primary("记录今日体重", () -> editors.editWeight(LocalDate.now())), 0);
        List<Journal.Weight> recent = readings.recent;
        LinearLayout chartCard = ui.card();
        LinearLayout chartTitle = ui.row();
        ui.weighted(chartTitle, ui.heading("近 30 天体重", 18), 1, 0);
        chartTitle.addView(ui.pill("kg", TINT, GREEN));
        ui.add(chartCard, chartTitle, 0);

        FrameLayout chartArea = new FrameLayout(activity);
        TextView selection = ui.text("", 14, MUTED, true);
        if (!recent.isEmpty()) {
            showChartValue(selection, recent.get(recent.size() - 1));
            ui.add(chartCard, selection, 7);
        }
        MeasurementChart<Journal.Weight> chart = new MeasurementChart<>(activity, today, recent, "体重", "公斤",
                true, value -> showChartValue(selection, value));
        chartArea.addView(chart, new FrameLayout.LayoutParams(MATCH, MATCH));
        if (recent.isEmpty()) {
            TextView empty = ui.pill("记录体重后生成曲线", BACKGROUND, MUTED);
            chartArea.addView(empty, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));
        }
        LinearLayout.LayoutParams chartParams = new LinearLayout.LayoutParams(MATCH, chart.heightWithLabels(164));
        chartParams.topMargin = ui.dp(5);
        chartCard.addView(chartArea, chartParams);
        ui.divider(chartCard, 7);

        LinearLayout stats = ui.row();
        ui.weighted(stats, ui.text("7 天均重", 15, TEXT, true), 1, 0);
        stats.addView(activity.weightValue(readings.weekAverage, 21, GREEN, MUTED));
        ui.add(chartCard, stats, 10);
        ui.add(chartCard, ui.text("按最近 7 个自然日内的已记录体重计算", 12, MUTED, false), 5);
        ui.add(page, chartCard, todayWeight == null ? 12 : 0);

        ui.add(page, ui.heading("记录历史", 18), 19);
        LinearLayout history = ui.card();
        ui.add(page, history, 8);
        showRows(history, weights);
    }

    private void showRows(LinearLayout history, List<Journal.Weight> weights) {
        history.removeAllViews();
        if (weights.isEmpty()) ui.add(history, ui.text("暂无体重记录。", 14, MUTED, false), 0);
        for (int i = 0; i < Math.min(Store.PAGE_SIZE, weights.size()); i++) {
            Journal.Weight weight = weights.get(i);
            boolean editable = canEdit(weight);
            LinearLayout row = ui.row();
            row.setMinimumHeight(ui.dp(48));
            String dateLabel = FULL_DATE.format(weight.date);
            TextView date = ui.text(dateLabel, 14, TEXT, false);
            date.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ui.weighted(row, date, 1, 0);
            String kgLabel = kg(weight.value);
            TextView value = ui.text(kgLabel + " kg", 15, editable ? GREEN : TEXT, true);
            value.setContentDescription(dateLabel + "，" + kgLabel + " 公斤"
                    + (weight.locked ? "，已确认" : ""));
            row.addView(value);
            if (editable) {
                Runnable edit = () -> editors.editWeight(weight.date);
                ui.padding(value, 8, 8, 8, 8);
                ui.editNumber(value, "修改体重", edit);
                Button modify = ui.secondary("修改", edit);
                modify.setContentDescription("修改" + dateLabel + "的体重");
                row.addView(modify);
            }
            boolean first = i == 0;
            if (!first) ui.divider(history, 4);
            ui.add(history, row, first ? 0 : 4);
        }
        LinearLayout actions = ui.row();
        if (!cursors.isEmpty()) {
            ui.weighted(actions, ui.secondary("查看较新记录", () -> load(history, null)), 1, 0);
        }
        if (weights.size() > Store.PAGE_SIZE) {
            LocalDate end = weights.get(Store.PAGE_SIZE - 1).date;
            ui.weighted(actions, ui.secondary("查看更早记录", () -> load(history, end)), 1, cursors.isEmpty() ? 0 : 8);
        }
        if (actions.getChildCount() > 0) ui.add(history, actions, 8);
    }

    private void load(LinearLayout history, LocalDate older) {
        if (loading) return;
        loading = true;
        int size = cursors.size();
        LocalDate before = older != null ? older : size > 1 ? LocalDate.parse(cursors.get(size - 2)) : null;
        tasks.read(db -> db.weightPage(before), rows -> {
            loading = false;
            if (!history.isAttachedToWindow()) return;
            if (older == null) cursors.remove(size - 1);
            else cursors.add(older.toString());
            showRows(history, rows);
            activity.scrollToHistory(history);
        }, () -> loading = false);
    }

    private boolean canEdit(Journal.Weight weight) {
        return !weight.date.isAfter(today);
    }

    private void showChartValue(TextView label, Journal.Weight weight) {
        boolean editable = canEdit(weight);
        label.setText(HEADER_DATE.format(weight.date) + "  ·  " + kg(weight.value) + " kg");
        label.setTextColor(editable ? GREEN : MUTED);
        ui.editNumber(label, "编辑体重", editable ? () -> editors.editWeight(weight.date) : null);
    }
}
