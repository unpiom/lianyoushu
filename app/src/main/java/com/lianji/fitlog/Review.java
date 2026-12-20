package com.lianji.fitlog;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Locale;

import static com.lianji.fitlog.Ui.*;

final class Review {
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy年M月", Locale.SIMPLIFIED_CHINESE);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE);
    private static final DateTimeFormatter RANGE = DateTimeFormatter.ofPattern("M/d", Locale.SIMPLIFIED_CHINESE);
    private final MainActivity activity;
    private final Ui ui;
    private final Editors editors;
    private LocalDate selected;

    Review(MainActivity activity, Ui ui, Editors editors, Bundle saved) {
        this.activity = activity;
        this.ui = ui;
        this.editors = editors;
        if (saved != null && saved.containsKey("reviewDate")) selected = LocalDate.parse(saved.getString("reviewDate"));
    }

    void save(Bundle state) {
        if (selected != null) state.putString("reviewDate", selected.toString());
    }

    LocalDate selection(LocalDate today) {
        if (selected == null || selected.isAfter(today)) selected = today;
        return selected;
    }

    static final class Data {
        final LocalDate monday, sunday;
        final YearMonth month;
        final Map<LocalDate, List<Journal.Session>> byDay = new HashMap<>();
        final List<Journal.Session> choices = new ArrayList<>();
        final TrainingStats.Period week = new TrainingStats.Period();
        final List<Journal.Weight> weights;
        final List<Journal.Measurement> waist;
        final TrainingStats stats;

        Data(Store store, LocalDate today, LocalDate selected) {
            monday = selected.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            sunday = monday.plusDays(6);
            month = YearMonth.from(selected);
            LocalDate first = monday.isBefore(month.atDay(1)) ? monday : month.atDay(1);
            LocalDate last = sunday.isAfter(month.atEndOfMonth()) ? sunday : month.atEndOfMonth();
            LocalDate end = sunday.isAfter(today) ? today : sunday;
            LocalDate since = selected.minusDays(27);
            List<Journal.Session> history = store.checkIns(first.isBefore(since) ? first : since, last);
            stats = new TrainingStats(selected, history);
            for (Journal.Session item : history) {
                byDay.computeIfAbsent(item.date, ignored -> new ArrayList<>()).add(item);
                if (!item.date.isBefore(monday) && !item.date.isAfter(end)) week.add(item);
            }
            // Historical plans are only suggestions for manual entry. They never supply statistics.
            List<Journal.WorkoutDraft> drafts = store.drafts(selected, selected);
            for (Journal.Session scheduled : Journal.sessionsOn(selected, store.schedule(selected, selected), history, drafts)) {
                if (!scheduled.done && drafts.stream().noneMatch(d -> d.plan.id == scheduled.plan.id))
                    choices.add(scheduled);
            }
            for (Journal.Plan plan : store.cards()) {
                if (drafts.stream().noneMatch(d -> d.plan.id == plan.id))
                    choices.add(Journal.Session.card(selected, plan));
            }
            weights = store.weights(end.minusDays(13), end);
            waist = store.waistReadings(today.minusDays(29), today);
        }
    }

    void show(LinearLayout page, LocalDate today, Data data) {
        ui.add(page, weekCard(today, data.monday, data.sunday, data.week, data.weights), 0);
        ui.add(page, calendar(today, data.month, data.byDay), 13);
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading(DAY.format(selected) + "训练", 18), 1, 0);
        if (!data.choices.isEmpty()) title.addView(ui.secondary("补打卡", () -> {
            String[] labels = data.choices.stream().map(s -> (s.source == Journal.Source.FIXED ? "当日排期 · " : "卡片 · ")
                    + s.plan.name + " · " + s.plan.minutes + " 分钟").toArray(String[]::new);
            new AlertDialog.Builder(activity).setTitle("选择要补记的训练")
                    .setItems(labels, (dialog, which) -> editors.quickCheckIn(data.choices.get(which)))
                    .setNegativeButton("取消", null).show();
        }));
        ui.add(page, title, 17);
        List<Journal.Session> day = data.byDay.get(selected);
        if (day == null) {
            ui.add(page, ui.text("这天还没有训练记录。", 14, MUTED, false), 8);
        } else {
            for (Journal.Session session : day) ui.add(page, sessionCard(session), 8);
        }
        ui.add(page, new AnalysisCards(activity, ui).training(data.stats), 13);
        ui.add(page, waistCard(today, data.waist), 13);
    }

    private View weekCard(LocalDate today, LocalDate monday, LocalDate sunday, TrainingStats.Period week,
                          List<Journal.Weight> weights) {
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading(today.isAfter(sunday) ? "当周复盘" : "本周复盘", 18), 1, 0);
        title.addView(ui.pill(RANGE.format(monday) + "—" + RANGE.format(sunday), TINT, GREEN));
        ui.add(card, title, 0);

        LinearLayout stats = ui.row();
        stats.setGravity(Gravity.TOP);
        ui.weighted(stats, metric("完成训练", week.sessions + " 次"), 0.86f, 0);
        ui.weighted(stats, metric("实际训练时长", week.timed == 0 ? "—" : Ui.duration(week.seconds)), 1.14f, 10);
        ui.add(card, stats, 13);
        int days = week.days.size();
        TrainingStats.Totals totals = week.total;
        ui.add(card, ui.text("训练 " + days + " 天" + (totals.sets == 0 ? "" : " · 已记 " + totals.sets + " 组")
                + (totals.withReps == 0 ? "" : " · " + totals.reps + " 次动作")
                + (totals.withVolume == 0 ? "" : " · 负重总量 " + MainActivity.kg(totals.volume) + " kg"),
                13, GREEN, true), 8);
        if (week.timed < week.sessions) {
            ui.add(card, ui.text(week.timed + " / " + week.sessions + " 次训练有时长记录", 12, MUTED, false), 8);
        }

        ui.divider(card, 13);
        LocalDate end = sunday.isAfter(today) ? today : sunday;
        LocalDate first = end.minusDays(6);
        LocalDate previous = first.minusDays(1);
        double newer = Journal.average(Journal.between(weights, first, end));
        double older = Journal.average(Journal.between(weights, previous.minusDays(6), previous));
        LinearLayout averages = ui.row();
        averages.setGravity(Gravity.TOP);
        ui.weighted(averages, metric("近 7 天均重", weight(newer)), 1, 0);
        ui.weighted(averages, metric("前 7 天均重", weight(older)), 1, 10);
        ui.add(card, averages, 10);
        if (!Double.isNaN(newer) && !Double.isNaN(older)) {
            double difference = Math.round((newer - older) * 100) / 100.0;
            ui.add(card, ui.text("两段均重变化  " + (difference > 0 ? "+" : "") + MainActivity.kg(difference) + " kg",
                    13, GREEN, true), 6);
        }
        return card;
    }

    private LinearLayout metric(String label, String value) {
        LinearLayout result = ui.column();
        ui.add(result, ui.text(label, 13, MUTED, false), 0);
        ui.add(result, ui.text(value, 20, TEXT, true), 3);
        return result;
    }

    private String weight(double kg) {
        return Double.isNaN(kg) ? "—" : MainActivity.kg(kg) + " kg";
    }

    private View calendar(LocalDate today, YearMonth month, Map<LocalDate, List<Journal.Session>> byDay) {
        LinearLayout card = ui.card();
        LinearLayout toolbar = ui.row();
        Button previous = ui.secondary("‹", () -> changeMonth(month.minusMonths(1), today));
        previous.setContentDescription("上个月");
        toolbar.addView(previous, new LinearLayout.LayoutParams(ui.dp(48), WRAP));
        TextView title = ui.heading(MONTH.format(month), 18);
        title.setGravity(Gravity.CENTER);
        ui.weighted(toolbar, title, 1, 0);
        Button next = ui.secondary("›", () -> changeMonth(month.plusMonths(1), today));
        next.setContentDescription("下个月");
        boolean hasNext = month.isBefore(YearMonth.from(today));
        next.setEnabled(hasNext);
        next.setAlpha(hasNext ? 1f : 0.45f);
        toolbar.addView(next, new LinearLayout.LayoutParams(ui.dp(48), WRAP));
        ui.add(card, toolbar, 0);

        LinearLayout titles = ui.row();
        for (String label : MainActivity.DAYS) {
            TextView cell = ui.text(label, 12, MUTED, true);
            cell.setGravity(Gravity.CENTER);
            ui.weighted(titles, cell, 1, 0);
        }
        ui.add(card, titles, 8);
        int offset = month.atDay(1).getDayOfWeek().getValue() - 1;
        for (int rowIndex = 0; rowIndex * 7 < offset + month.lengthOfMonth(); rowIndex++) {
            LinearLayout row = ui.row();
            for (int column = 0; column < 7; column++) {
                int day = rowIndex * 7 + column - offset + 1;
                View cell;
                if (day < 1 || day > month.lengthOfMonth()) cell = new Space(activity);
                else {
                    LocalDate date = month.atDay(day);
                    List<Journal.Session> sessions = byDay.get(date);
                    cell = dayCell(date, today, sessions == null ? 0 : sessions.size());
                }
                ui.weighted(row, cell, 1, column == 0 ? 0 : 2);
            }
            ui.add(card, row, 3);
        }
        return card;
    }

    private View dayCell(LocalDate date, LocalDate today, int completed) {
        boolean active = date.equals(selected);
        boolean future = date.isAfter(today);
        int fill = date.equals(today) ? BACKGROUND : WHITE;
        int color = future ? 0xff87978d : TEXT;
        String status = future ? "日期尚未到来" : "没有训练记录";
        if (!future && completed > 0) {
            fill = GREEN;
            color = WHITE;
            status = "训练 " + completed + " 次";
        }

        LinearLayout cell = ui.column();
        cell.setGravity(Gravity.CENTER);
        cell.setMinimumHeight(ui.dp(44));
        cell.setBackground(ui.ripple(fill, active ? FOREST : 0, 10));
        cell.setSelected(active);
        cell.setContentDescription(MainActivity.FULL_DATE.format(date) + "，" + status);
        if (!future) {
            cell.setFocusable(true);
            cell.setOnClickListener(view -> {
                if (!active) {
                    selected = date;
                    activity.refresh();
                }
            });
        }
        TextView number = ui.text(Integer.toString(date.getDayOfMonth()), 13, color, true);
        number.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        cell.addView(number, new LinearLayout.LayoutParams(WRAP, WRAP));
        View selectionDot = new View(activity);
        if (active) selectionDot.setBackground(ui.shape(color, 0, 4));
        LinearLayout.LayoutParams spot = new LinearLayout.LayoutParams(ui.dp(5), ui.dp(5));
        spot.topMargin = ui.dp(1);
        cell.addView(selectionDot, spot);
        return cell;
    }

    private void changeMonth(YearMonth next, LocalDate today) {
        LocalDate date = next.atDay(Math.min(selected.getDayOfMonth(), next.lengthOfMonth()));
        selected = date.isAfter(today) ? today : date;
        activity.refresh();
    }

    private View sessionCard(Journal.Session session) {
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading(session.plan.name, 17), 1, 0);
        ui.add(card, title, 0);
        String duration = session.durationSeconds == null ? "暂无时长记录" : Ui.duration(session.durationSeconds);
        String subtitle = session.sets.isEmpty() ? duration : duration + " · 完成 " + session.sets.size() + " 组";
        ui.add(card, ui.text(subtitle, 14, MUTED, false), 4);
        if (!session.sets.isEmpty()) ui.add(card, ui.secondary("查看逐组记录", () -> sessionDetails(session)), 8);
        return card;
    }

    private void sessionDetails(Journal.Session session) {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = ui.column();
        ui.padding(body, 20, 12, 20, 12);
        scroll.addView(body, new ScrollView.LayoutParams(MATCH, WRAP));
        for (int index = 0; index < session.plan.exercises.size(); index++) {
            int number = 0;
            StringBuilder summary = new StringBuilder();
            for (Journal.SetLog log : session.sets) {
                if (log.exerciseIndex != index) continue;
                if (number > 0) summary.append('\n');
                summary.append("第 ").append(++number).append(" 组    ").append(WorkoutActivity.setSummary(log));
            }
            if (number > 0) {
                ui.add(body, ui.heading(session.plan.exercises.get(index).name, 16), 9);
                TextView sets = ui.text(summary.toString(), 14, MUTED, false);
                sets.setLineSpacing(ui.dp(4), 1f);
                ui.add(body, sets, 6);
            }
        }
        new AlertDialog.Builder(activity).setTitle(session.plan.name).setView(scroll).setPositiveButton("完成", null).show();
    }

    private View waistCard(LocalDate today, List<Journal.Measurement> readings) {
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading("近 30 天腰围", 18), 1, 0);
        title.addView(ui.pill("cm", TINT, GREEN));
        ui.add(card, title, 0);
        if (readings.isEmpty()) {
            ui.add(card, ui.text("记录腰围后生成曲线。", 14, MUTED, false), 8);
            return card;
        }
        TextView selection = ui.text("", 14, GREEN, true);
        showWaistValue(selection, readings.get(readings.size() - 1));
        ui.add(card, selection, 8);
        MeasurementChart<Journal.Measurement> chart = new MeasurementChart<>(activity, today, readings, "腰围", "厘米",
                false, value -> showWaistValue(selection, value));
        LinearLayout.LayoutParams chartSize = new LinearLayout.LayoutParams(MATCH, ui.dp(149));
        chartSize.topMargin = ui.dp(4);
        card.addView(chart, chartSize);
        return card;
    }

    private void showWaistValue(TextView label, Journal.Measurement value) {
        label.setText(DAY.format(value.date) + "  ·  " + MainActivity.kg(value.value) + " cm");
        ui.editNumber(label, "编辑腰围", () -> editors.editWaist(value.date));
    }
}
