package com.lianji.fitlog;

import android.app.AlertDialog;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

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

    void show(LinearLayout page, List<Journal.Plan> plans, List<Journal.Session> checkIns) {
        List<Journal.Session> sessions = Journal.sessionsOn(today, plans, checkIns, drafts);
        sessions.sort(Comparator.comparing(session -> session.plan.temporary));
        ui.add(page, ui.heading("今日训练", 18), 0);
        if (sessions.isEmpty()) {
            LinearLayout empty = ui.card();
            ui.add(empty, ui.text("今天没有训练安排。", 14, MUTED, false), 0);
            ui.add(page, empty, 8);
        }
        for (Journal.Session session : sessions) ui.add(page, trainingCard(session), 8);

        boolean draftHeadingShown = false;
        for (Journal.WorkoutDraft draft : drafts) {
            if (draft.date.equals(today)) continue;
            if (!draftHeadingShown) {
                ui.add(page, ui.heading("训练草稿", 18), 18);
                draftHeadingShown = true;
            }
            LinearLayout pending = ui.card();
            ui.add(pending, ui.heading(draft.plan.name, 16), 0);
            if (draft.plan.temporary) ui.add(pending, ui.text("临时训练", 13, MUTED, false), 3);
            ui.add(pending, ui.secondary("继续训练", () -> activity.openWorkout(draft.date, draft.plan.id)), 7);
            ui.add(page, pending, 8);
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
        LinearLayout settings = ui.row();
        settings.addView(ui.secondary("桌面悬浮球", () -> DesktopBall.showSettings(activity)));
        ui.spacer(settings);
        settings.addView(ui.button("重置计划", WHITE, RED, LINE, editors::resetPlans));
        ui.add(page, settings, 9);
    }

    View trainingCard(Journal.Session session) {
        Journal.WorkoutDraft draft = null;
        if (!session.done) {
            for (Journal.WorkoutDraft candidate : drafts) {
                if (candidate.date.equals(session.date) && candidate.plan.id == session.plan.id) {
                    draft = candidate;
                    break;
                }
            }
        }
        Journal.Plan plan = draft == null ? session.plan : draft.plan;
        if (plan.temporary) return temporaryTrainingCard(session, draft);
        boolean planEditable = session.date.equals(today) && !session.done && draft == null;
        boolean future = session.date.isAfter(today);
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading(plan.name, 16), 1, 0);
        if (session.done) title.addView(ui.pill("已打卡", TINT, GREEN));
        else title.addView(ui.pill(draft != null ? "训练草稿" : future ? "待训练" : "未打卡", BACKGROUND, MUTED));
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
            String sets = draft == null ? exercise.sets + " 组" : draft.completedSets(i) + " / " + exercise.sets + " 组";
            TextView count = ui.text(sets, 14, GREEN, true);
            if (planEditable) {
                int exerciseIndex = i;
                ui.editNumber(count, "编辑" + exercise.name + "的组数", () -> editors.editPlan(plan, exerciseIndex));
            }
            row.addView(count);
            ui.add(card, row, 6);
        }
        if (session.done || future) return card;
        if (draft != null) {
            ui.add(card, ui.primary("继续训练", () -> activity.openWorkout(session.date, plan.id)), 10);
        } else if (session.date.equals(today)) {
            LinearLayout actions = ui.row();
            ui.weighted(actions, ui.primary("开始训练", () -> activity.startWorkout(session)), 1.3f, 0);
            ui.weighted(actions, ui.secondary("快速打卡", () -> editors.quickCheckIn(session)), 1, 8);
            ui.add(card, actions, 10);
        } else {
            ui.add(card, ui.primary("补打卡", () -> editors.quickCheckIn(session)), 10);
        }
        return card;
    }

    private View temporaryTrainingCard(Journal.Session session, Journal.WorkoutDraft draft) {
        LinearLayout card = ui.card();
        LinearLayout title = ui.row();
        ui.weighted(title, ui.heading(session.plan.name, 16), 1, 0);
        title.addView(ui.pill("临时训练", TINT, GREEN));
        ui.add(card, title, 0);
        int count = draft == null ? session.sets.size() : draft.sets.size();
        String summary = "已完成 " + count + " 组";
        if (session.durationSeconds != null) summary += " · " + Ui.duration(session.durationSeconds);
        ui.add(card, ui.text(summary, 13, MUTED, false), 4);
        if (draft != null) {
            ui.add(card, ui.primary("继续训练", () -> activity.openWorkout(draft.date, draft.plan.id)), 10);
        }
        return card;
    }

    void openTodayWorkout(List<Journal.Session> scheduled) {
        for (Journal.WorkoutDraft draft : drafts) {
            if (draft.date.equals(today) && !draft.plan.temporary) {
                activity.openWorkout(draft.date, draft.plan.id);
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
