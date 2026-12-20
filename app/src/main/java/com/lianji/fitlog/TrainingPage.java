package com.lianji.fitlog;

import android.app.AlertDialog;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static com.lianji.fitlog.MainActivity.*;
import static com.lianji.fitlog.Ui.*;

final class TrainingPage {
    private final MainActivity activity;
    private final Ui ui;
    private final Editors editors;
    private final LocalDate today;
    private final List<Journal.WorkoutDraft> drafts;
    private final PlanFiles planFiles;

    TrainingPage(MainActivity activity, Ui ui, Editors editors, LocalDate today,
                 List<Journal.WorkoutDraft> drafts, PlanFiles planFiles) {
        this.activity = activity;
        this.ui = ui;
        this.editors = editors;
        this.today = today;
        this.drafts = drafts;
        this.planFiles = planFiles;
    }

    static final class Data {
        final boolean flexible;
        final List<Journal.WorkoutDraft> drafts;
        final List<Journal.Plan> templates;
        final List<Journal.Session> checks;
        final Map<Long, LocalDate> last;
        final Journal.Week week;

        Data(Store store, LocalDate today, boolean flexible) {
            this.flexible = flexible;
            drafts = store.drafts();
            templates = flexible ? store.cards() : store.plans();
            if (flexible) {
                checks = store.checkIns(today, today);
                last = store.lastTrained(today);
                week = null;
            } else {
                LocalDate monday = today.with(DayOfWeek.MONDAY);
                LocalDate sunday = monday.plusDays(6);
                checks = store.checkIns(monday, sunday);
                week = new Journal.Week(today, store.schedule(monday, sunday), checks, drafts);
                last = java.util.Collections.emptyMap();
            }
        }
    }

    void show(LinearLayout page, Data data) {
        LinearLayout modes = ui.row();
        for (boolean flexible : new boolean[]{false, true}) {
            boolean selected = flexible == data.flexible;
            Button button = ui.button(flexible ? "弹性计划" : "固定计划", selected ? GREEN : TINT,
                    selected ? WHITE : GREEN, 0, () -> {
                        if (!selected) activity.chooseMode(flexible);
                    });
            button.setSelected(selected);
            ui.weighted(modes, button, 1, flexible ? 8 : 0);
        }
        ui.add(page, modes, 0);
        if (!drafts.isEmpty()) ui.add(page, ui.heading("进行中的训练", 18), 15);
        for (Journal.WorkoutDraft draft : drafts) {
            LinearLayout pending = ui.card();
            ui.add(pending, ui.heading(draft.plan.name, 16), 0);
            String total = draft.plan.temporary ? "" : " / " + draft.plannedSets();
            ui.add(pending, ui.text(FULL_DATE.format(draft.date) + " · 已完成 " + draft.sets.size()
                    + total + " 组", 13, MUTED, false), 3);
            ui.add(pending, ui.secondary("继续训练", () -> resume(draft)), 7);
            ui.add(page, pending, 8);
        }
        if (data.flexible) showCards(page, data);
        else showSchedule(page, data);
        LinearLayout settings = ui.row();
        settings.addView(ui.secondary("桌面悬浮球", () -> DesktopBall.showSettings(activity)));
        ui.spacer(settings);
        if (data.flexible) settings.addView(ui.secondary("临时训练", editors::openTemporaryWorkout));
        else settings.addView(ui.button("重置计划", WHITE, RED, LINE, editors::resetPlans));
        ui.add(page, settings, 9);
    }

    private void resume(Journal.WorkoutDraft draft) {
        activity.openWorkout(draft);
    }

    private Journal.WorkoutDraft pending(long id) {
        for (Journal.WorkoutDraft draft : drafts) {
            if (draft.plan.id == id && draft.date.equals(today)) return draft;
        }
        return null;
    }

    private void showCards(LinearLayout page, Data data) {
        LinearLayout header = ui.row();
        ui.weighted(header, ui.heading("我的训练卡片", 18), 1, 0);
        boolean recent = activity.getSharedPreferences("training", 0).getBoolean("recent", false);
        header.addView(ui.secondary(recent ? "最近训练优先" : "创建顺序", () -> {
            activity.getSharedPreferences("training", 0).edit().putBoolean("recent", !recent).apply();
            activity.refresh();
        }));
        ui.add(page, header, 15);
        if (recent) data.templates.sort(Comparator.comparing((Journal.Plan p) ->
                data.last.getOrDefault(p.id, LocalDate.MIN)).reversed());
        if (data.templates.isEmpty()) ui.add(page, ui.text("新建一张卡片，随时开始训练。", 14, MUTED, false), 8);
        for (Journal.Plan plan : data.templates) {
            LinearLayout card = ui.card();
            LinearLayout title = ui.row();
            ui.weighted(title, ui.heading(plan.name, 16), 1, 0);
            Button edit = ui.secondary("管理", () -> editors.manageCard(plan));
            edit.setContentDescription("管理卡片 " + plan.name);
            title.addView(edit);
            ui.add(card, title, 0);
            int groups = 0;
            for (Journal.Exercise exercise : plan.exercises) groups += exercise.sets;
            String kind = plan.days == 0 ? "独立卡片" : "关联计划";
            ui.add(card, ui.text(kind + " · " + plan.minutes + " 分钟 · " + plan.exercises.size()
                    + " 个动作 · " + groups + " 组", 13, MUTED, false), 4);
            LocalDate last = data.last.get(plan.id);
            int count = 0;
            for (Journal.Session check : data.checks) if (check.plan.id == plan.id) count++;
            String info = count > 0 ? "今日已练 " + count + " 次" : last == null ? "还没有训练记录"
                    : "上次训练 " + ChronoUnit.DAYS.between(last, today) + " 天前";
            ui.add(card, ui.text(info, 13, GREEN, true), 5);
            for (Journal.Exercise exercise : plan.exercises) {
                ui.add(card, ui.text(exercise.name + "  ×  " + exercise.sets + " 组", 14, TEXT, false), 4);
            }
            Journal.WorkoutDraft draft = pending(plan.id);
            if (draft != null) ui.add(card, ui.secondary("继续训练", () -> resume(draft)), 10);
            else addActions(card, Journal.Session.card(today, plan));
            ui.add(page, card, 8);
        }
    }

    private void addActions(LinearLayout card, Journal.Session session) {
        LinearLayout actions = ui.row();
        ui.weighted(actions, ui.primary("开始训练", () -> activity.startWorkout(session)), 1.3f, 0);
        ui.weighted(actions, ui.secondary("快速打卡", () -> editors.quickCheckIn(session)), 1, 8);
        ui.add(card, actions, 10);
    }

    private void showSchedule(LinearLayout page, Data data) {
        List<Journal.Plan> plans = data.templates;
        List<Journal.Session> sessions = data.week.on(today);
        LinearLayout todayRow = ui.row();
        ui.weighted(todayRow, ui.heading("今日训练", 18), 1, 0);
        todayRow.addView(ui.secondary("临时训练", editors::openTemporaryWorkout));
        ui.add(page, todayRow, 15);
        if (!data.week.sessions.isEmpty()) ui.add(page, ui.text("本周计划完成 " + data.week.completed()
                + " / " + data.week.sessions.size() + " 次", 13, GREEN, true), 5);
        if (sessions.isEmpty()) ui.add(page, ui.text("今天没有训练安排。", 14, MUTED, false), 8);
        else if (sessions.stream().allMatch(s -> !s.done && pending(s.plan.id) != null))
            ui.add(page, ui.text("今日安排已开始，可在上方继续训练。", 14, MUTED, false), 8);
        for (Journal.Session session : sessions) {
            if (session.done || pending(session.plan.id) == null) ui.add(page, trainingCard(session), 8);
        }

        ui.add(page, ui.heading("每周计划", 18), 18);
        ui.add(page, ui.text("改动从今天起生效，以往排期保留。计划文件只包含当前每周计划。", 13, MUTED, false), 6);
        LinearLayout files = ui.row();
        ui.weighted(files, ui.secondary("导入计划", planFiles::openImport), 1, 0);
        ui.weighted(files, ui.secondary("导出计划", planFiles::openExport), 1, 8);
        ui.add(page, files, 8);
        LinearLayout rules = ui.card();
        if (plans.isEmpty()) ui.add(rules, ui.text("新建计划后，会按指定星期每周重复。", 14, MUTED, false), 0);
        for (Journal.Plan plan : plans) {
            LinearLayout row = ui.row();
            LinearLayout info = ui.column();
            ui.add(info, ui.text(plan.name, 16, TEXT, true), 0);
            ui.add(info, ui.text(dayLabels(plan.days), 13, MUTED, false), 3);
            ui.weighted(row, info, 1, 0);
            TextView minutes = ui.text(plan.minutes + " 分钟", 13, GREEN, true);
            ui.padding(minutes, 8, 8, 8, 8);
            ui.editNumber(minutes, "编辑训练时长", () -> editors.editPlan(plan, Editors.PLAN_MINUTES));
            row.addView(minutes);
            Button edit = ui.secondary("编辑", () -> editors.editPlan(plan));
            edit.setContentDescription("编辑" + plan.name);
            row.addView(edit);
            if (plan != plans.get(0)) ui.divider(rules, 8);
            ui.add(rules, row, plan == plans.get(0) ? 0 : 8);
        }
        ui.add(page, rules, 8);
    }

    private View trainingCard(Journal.Session session) {
        Journal.Plan plan = session.plan;
        boolean planEditable = !session.done;
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading(plan.name, 16), 1, 0);
        if (session.done) title.addView(ui.pill("已打卡", TINT, GREEN));
        else title.addView(ui.pill("未打卡", BACKGROUND, MUTED));
        ui.add(card, title, 0);
        String length = session.durationSeconds == null ? plan.minutes + " 分钟计划" : Ui.duration(session.durationSeconds);
        LinearLayout summary = ui.row();
        TextView duration = ui.text(length, 13, planEditable ? GREEN : MUTED, false);
        if (planEditable) ui.editNumber(duration, "编辑训练时长", () -> editors.editPlan(plan, Editors.PLAN_MINUTES));
        summary.addView(duration);
        ui.weighted(summary, ui.text("· " + plan.exercises.size() + " 个动作", 13, MUTED, false), 1, 5);
        ui.add(card, summary, 2);
        ui.divider(card, 9);
        for (int i = 0; i < plan.exercises.size(); i++) {
            Journal.Exercise exercise = plan.exercises.get(i);
            LinearLayout row = ui.row();
            ui.weighted(row, ui.text(exercise.name, 15, TEXT, false), 1, 0);
            String sets = exercise.sets + " 组";
            TextView count = ui.text(sets, 14, GREEN, true);
            if (planEditable) {
                int exerciseIndex = i;
                ui.editNumber(count, "编辑" + exercise.name + "的组数", () -> editors.editPlan(plan, exerciseIndex));
            }
            row.addView(count);
            ui.add(card, row, 6);
        }
        if (!session.done) addActions(card, session);
        return card;
    }

    void openShortcut(Data data) {
        if (data.flexible) {
            if (data.templates.isEmpty()) {
                editors.editCard(null);
                return;
            }
            String[] choices = data.templates.stream().map(p -> p.name + (pending(p.id) == null
                    ? " · " + p.minutes + " 分钟" : " · 继续训练")).toArray(String[]::new);
            new AlertDialog.Builder(activity).setTitle("选择训练卡片")
                    .setItems(choices, (dialog, which) -> {
                        Journal.Plan plan = data.templates.get(which);
                        Journal.WorkoutDraft draft = pending(plan.id);
                        if (draft != null) resume(draft);
                        else activity.startWorkout(Journal.Session.card(today, plan));
                    }).setNegativeButton("取消", null).show();
            return;
        }
        List<Journal.Session> scheduled = data.week.on(today);
        for (Journal.Session session : scheduled) {
            Journal.WorkoutDraft draft = pending(session.plan.id);
            if (!session.done && draft != null) {
                resume(draft);
                return;
            }
        }
        List<Journal.Session> available = new ArrayList<>();
        for (Journal.Session session : scheduled) {
            if (!session.done) available.add(session);
        }
        if (available.size() == 1) {
            activity.startWorkout(available.get(0));
        } else if (available.isEmpty()) {
            new AlertDialog.Builder(activity).setTitle("今日训练")
                    .setMessage(scheduled.isEmpty() ? "今天没有训练安排。" : "今天的训练计划已完成。")
                    .setPositiveButton("临时训练", (dialog, which) -> editors.openTemporaryWorkout())
                    .setNegativeButton("关闭", null).show();
        } else {
            String[] choices = available.stream().map(session -> session.plan.name + " · " + session.plan.minutes + " 分钟")
                    .toArray(String[]::new);
            new AlertDialog.Builder(activity).setTitle("选择今日训练")
                    .setItems(choices, (dialog, which) -> activity.startWorkout(available.get(which)))
                    .setNegativeButton("取消", null).show();
        }
    }

    private static String dayLabels(int days) {
        StringBuilder result = new StringBuilder();
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((days & Journal.dayBit(day)) == 0) continue;
            if (result.length() > 0) result.append('、');
            result.append('周').append(DAYS[day.getValue() - 1]);
        }
        return result.toString();
    }
}
