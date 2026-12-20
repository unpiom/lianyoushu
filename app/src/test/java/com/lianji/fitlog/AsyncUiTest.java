package com.lianji.fitlog;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.widget.EditText;
import android.view.ViewGroup;
import org.robolectric.shadows.ShadowDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 28, 35})
public class AsyncUiTest {
    static View find(Activity activity, String label) {
        ArrayList<View> matches = new ArrayList<>();
        activity.getWindow().getDecorView().findViewsWithText(matches, label, View.FIND_VIEWS_WITH_TEXT);
        for (View view : matches) {
            if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) return view;
        }
        return null;
    }

    private static void await(String message, BooleanSupplier ready) throws InterruptedException {
        long end = System.nanoTime() + 10_000_000_000L;
        while (!ready.getAsBoolean() && System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue(message, ready.getAsBoolean());
    }

    static View awaitText(Activity activity, String label) throws InterruptedException {
        await(label, () -> find(activity, label) != null);
        return find(activity, label);
    }

    private static void tab(Activity activity, String name) {
        assertTrue(find(activity, name).getParent() instanceof View);
        ((View) find(activity, name).getParent()).performClick();
    }

    @Test public void fastNavigationAndRoundTripPage() throws Exception {
        LocalDate day = LocalDate.now();
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            for (int i = 0; i < 13; i++) store.saveWeight(day.minusDays(i), 70, true);
        }
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            MainActivity activity = controller.get();
            awaitText(activity, "今日体重");
            tab(activity, "训练");
            tab(activity, "复盘");
            tab(activity, "体重");
            View chart = awaitText(activity, "近 30 天体重");
            assertNull(find(activity, "每周计划"));
            assertNull(find(activity, "本周复盘"));
            String oldest = MainActivity.FULL_DATE.format(day.minusDays(12));
            assertNull(find(activity, oldest));
            awaitText(activity, "查看更早记录").performClick();
            awaitText(activity, oldest);
            assertSame(chart, find(activity, "近 30 天体重"));
            assertNull(find(activity, "查看更早记录"));
            awaitText(activity, "查看较新记录").performClick();
            awaitText(activity, "查看更早记录");
            assertNull(find(activity, oldest));
            tab(activity, "复盘");
            awaitText(activity, "本周复盘");
            tab(activity, "训练");
            awaitText(activity, "每周计划");
        }
    }

    @Test public void switchingModesKeepsDraftAndReviewShowsEachWorkout() throws Exception {
        LocalDate day = LocalDate.now();
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            Journal.Plan plan = store.cards().get(3);
            Journal.Session card = Journal.Session.card(day, plan);
            store.checkIn(card, null);
            store.checkIn(card, 120L);
            store.startWorkout(card);
            try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
                MainActivity activity = controller.get();
                tab(activity, "训练");
                awaitText(activity, "每周计划");
                awaitText(activity, "弹性计划").performClick();
                awaitText(activity, "今日已练 2 次");
                awaitText(activity, "＋ 新建卡片");
                assertTrue(MainActivity.flexible(activity));
                awaitText(activity, "固定计划").performClick();
                awaitText(activity, "每周计划");
                awaitText(activity, "继续训练");
                awaitText(activity, "弹性计划").performClick();
                awaitText(activity, "我的训练卡片");
                assertEquals(4, store.cards().size());
                tab(activity, "复盘");
                awaitText(activity, "2 次");
                awaitText(activity, "暂无时长记录");
                assertNull(find(activity, "其中临时"));
                assertNull(find(activity, "继续训练"));
                assertEquals(2, new Review.Data(store, day, day).byDay.get(day).size());
            }
            try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
                tab(controller.get(), "训练");
                awaitText(controller.get(), "今日已练 2 次");
                assertEquals(1, store.drafts().size());
            }
        }
    }

    private static void collectInputs(View view, ArrayList<EditText> inputs) {
        if (view instanceof EditText) inputs.add((EditText) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectInputs(group.getChildAt(i), inputs);
        }
    }

    private static void clickDialog(String label) {
        ArrayList<View> views = new ArrayList<>();
        ShadowDialog.getLatestDialog().getWindow().getDecorView()
                .findViewsWithText(views, label, View.FIND_VIEWS_WITH_TEXT);
        for (View view : views) {
            if (view instanceof TextView && label.contentEquals(((TextView) view).getText()) && view.performClick()) return;
        }
        fail("Missing action " + label);
    }

    @Test public void createCardAndQuickCheckWithoutFixedPlan() throws Exception {
        try (Store store = new Store(RuntimeEnvironment.getApplication())) {
            for (Journal.Plan plan : store.plans()) store.deletePlan(plan.id);
            try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
                MainActivity activity = controller.get();
                tab(activity, "训练");
                awaitText(activity, "弹性计划").performClick();
                awaitText(activity, "我的训练卡片");
                awaitText(activity, "＋ 新建卡片").performClick();
                Dialog panel = ShadowDialog.getLatestDialog();
                ArrayList<EditText> inputs = new ArrayList<>();
                collectInputs(panel.getWindow().getDecorView(), inputs);
                assertEquals(4, inputs.size());
                String[] values = {"腿部训练", "35", "深蹲", "3"};
                for (int i = 0; i < values.length; i++) inputs.get(i).setText(values[i]);
                clickDialog("保存卡片");
                awaitText(activity, "腿部训练");
                assertEquals(1, store.cards().size());
                assertTrue(store.plans().isEmpty());
                awaitText(activity, "快速打卡").performClick();
                clickDialog("确认打卡");
                awaitText(activity, "今日已练 1 次");
                LocalDate today = LocalDate.now();
                Journal.Session saved = store.checkIns(today, today).get(0);
                assertEquals(Journal.Source.FLEXIBLE, saved.source);
                assertNull(saved.durationSeconds);
                assertTrue(saved.sets.isEmpty());
            }
        }
    }

    @Test public void backgroundWriteSurvivesCloseButCallbackDoesNot() throws Exception {
        AtomicBoolean delivered = new AtomicBoolean();
        AtomicBoolean worker = new AtomicBoolean();
        LocalDate day = LocalDate.now();
        try (ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class).setup()) {
            JournalTasks tasks = new JournalTasks(controller.get());
            assertTrue(tasks.write(store -> {
                worker.set(Looper.myLooper() != Looper.getMainLooper());
                store.saveWeight(day, 71, true);
            }, () -> delivered.set(true)));
            assertFalse(tasks.write(store -> store.updateWeight(day, 80), () -> fail("duplicate")));
            tasks.close();
            JournalTasks reader = new JournalTasks(controller.get());
            AtomicBoolean done = new AtomicBoolean();
            reader.read(store -> store.weight(day), weight -> {
                assertSame(Looper.getMainLooper(), Looper.myLooper());
                assertEquals(71, weight.value, 0);
                done.set(true);
            }, () -> fail("read failed"));
            await("queued write", done::get);
            reader.close();
            assertTrue(worker.get());
            assertFalse(delivered.get());
        }
    }

    @Test public void recreatedCardActivityCannotResumeReplacementDraft() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        LocalDate day = LocalDate.now();
        try (Store store = new Store(context)) {
            Journal.Session card = Journal.Session.card(day, store.cards().get(0));
            Journal.WorkoutDraft first = store.startWorkout(card);
            Intent intent = new Intent(context, WorkoutActivity.class).putExtra(WorkoutActivity.DATE, day.toString())
                    .putExtra(WorkoutActivity.PLAN, card.plan.id).putExtra(WorkoutActivity.SESSION, first.sessionId);
            try (ActivityController<WorkoutActivity> controller = Robolectric.buildActivity(WorkoutActivity.class, intent).setup()) {
                awaitText(controller.get(), "完成本组");
                controller.recreate();
                awaitText(controller.get(), "完成本组");
                assertEquals(first.sessionId, store.draft(day, card.plan.id).sessionId);
            }
            store.finishWorkout(first, 90);
            Journal.WorkoutDraft replacement = store.startWorkout(card);
            try (ActivityController<WorkoutActivity> stale = Robolectric.buildActivity(WorkoutActivity.class, intent).setup()) {
                await("old activity closed", stale.get()::isFinishing);
                assertEquals(replacement.sessionId, store.draft(day, card.plan.id).sessionId);
            }
        }
    }

    @Test public void workoutSetPauseResumeAndFinish() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        LocalDate day = LocalDate.now();
        try (Store store = new Store(context)) {
            long id = store.startTemporaryWorkout(day, "深蹲");
            Intent intent = new Intent(context, WorkoutActivity.class)
                    .putExtra(WorkoutActivity.DATE, day.toString()).putExtra(WorkoutActivity.PLAN, id);
            try (ActivityController<WorkoutActivity> controller = Robolectric.buildActivity(WorkoutActivity.class, intent).setup()) {
                WorkoutActivity activity = controller.get();
                awaitText(activity, "完成本组").performClick();
                controller.pause().resume();
                awaitText(activity, "开始下一组");
                assertEquals(1, store.draft(day, id).sets.size());
                awaitText(activity, "结束并保存").performClick();
                AlertDialog confirm = ShadowAlertDialog.getLatestAlertDialog();
                confirm.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                await("saved workout", activity::isFinishing);
                assertNull(store.draft(day, id));
                assertEquals(1, store.previousSets("深蹲", day).size());
            }
        }
    }
}
