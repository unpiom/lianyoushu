package com.lianji.fitlog;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static com.lianji.fitlog.Ui.*;

public final class MainActivity extends Activity {
    static final String[] DAYS = {"一", "二", "三", "四", "五", "六", "日"};
    static final DateTimeFormatter FULL_DATE = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.SIMPLIFIED_CHINESE);
    static final DateTimeFormatter HEADER_DATE = DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE);
    private static final DecimalFormat KG = new DecimalFormat("0.0#", DecimalFormatSymbols.getInstance(Locale.US));
    private static final int TODAY = 0;
    private static final int WEIGHT = 1;
    private static final int TRAINING = 2;
    private static final int REVIEW = 3;
    private static final int WORKOUT_REQUEST = 42;
    private final ForecastCache forecasts = new ForecastCache();
    private final ArrayList<String> cursors = new ArrayList<>();
    private FrameLayout headerFrame, navFrame;
    private LinearLayout page;
    private volatile int generation;
    private int displayedTab = -1;
    private LocalDate displayedDate;

    private final BroadcastReceiver dateChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!LocalDate.now().equals(today)) refresh();
        }
    };

    private Ui ui;
    private JournalTasks tasks;
    private Editors editors;
    private Review review;
    private PlanFiles planFiles;
    private BackupFiles backupFiles;
    private Updates updates;
    private ScrollView scroll;
    private LocalDate today;
    private int tab = TODAY;
    private boolean returning;
    private String pendingDesktopAction;

    @Override protected void attachBaseContext(Context base) {
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocales(new LocaleList(Locale.SIMPLIFIED_CHINESE));
        super.attachBaseContext(base.createConfigurationContext(config));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        tasks = new JournalTasks(this);
        editors = new Editors(this, ui, tasks);
        updates = new Updates(this, state);
        review = new Review(this, ui, editors, state);
        planFiles = new PlanFiles(this);
        backupFiles = new BackupFiles(this);
        int previousScroll = 0;
        if (state != null) {
            tab = state.getInt("tab", TODAY);
            ArrayList<String> saved = state.getStringArrayList("history");
            if (saved != null) cursors.addAll(saved);
            previousScroll = state.getInt("scroll", 0);
        }
        Ui.configureWindow(getWindow());
        pendingDesktopAction = DesktopBall.consumeAction(getIntent());
        today = LocalDate.now();
        if (pendingDesktopAction != null) tab = TRAINING;
        createLayout();
        render(previousScroll);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String action = DesktopBall.consumeAction(intent);
        if (action != null) pendingDesktopAction = action;
    }

    @Override protected void onStart() {
        super.onStart();
        IntentFilter dates = new IntentFilter(Intent.ACTION_DATE_CHANGED);
        dates.addAction(Intent.ACTION_TIME_CHANGED);
        dates.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(dateChanges, dates, RECEIVER_NOT_EXPORTED);
        else registerReceiver(dateChanges, dates);
    }

    @Override protected void onResume() {
        super.onResume();
        DesktopBallService.hideForApp();
        if (returning || !LocalDate.now().equals(today)) refresh();
        returning = false;
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        if (pendingDesktopAction == null) {
            updates.showNewVersionAnnouncement();
            return;
        }
        if (tab != TRAINING) switchTab(TRAINING);
    }

    @Override protected void onPause() {
        returning = true;
        super.onPause();
    }

    @Override protected void onStop() {
        unregisterReceiver(dateChanges);
        super.onStop();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("tab", tab);
        state.putStringArrayList("history", new ArrayList<>(cursors));
        state.putInt("scroll", scroll.getScrollY());
        review.save(state);
        updates.save(state);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        backupFiles.close();
        updates.close();
        tasks.close();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (DesktopBall.onSettingsResult(this, requestCode)) return;
        if (requestCode == WORKOUT_REQUEST && resultCode == RESULT_OK && data != null) {
            trainingSaved(LocalDate.parse(data.getStringExtra(WorkoutActivity.DATE)),
                    Journal.Source.valueOf(data.getStringExtra(WorkoutActivity.SOURCE)));
        }
        if (requestCode == Updates.REQUEST_INSTALL_PERMISSION) updates.onInstallPermissionResult();
        planFiles.onActivityResult(requestCode, resultCode, data);
        backupFiles.onActivityResult(requestCode, resultCode, data);
    }

    static boolean flexible(Context context) {
        return context.getSharedPreferences("training", MODE_PRIVATE).getBoolean("flexible", false);
    }

    void chooseMode(boolean flexible) {
        getSharedPreferences("training", MODE_PRIVATE).edit().putBoolean("flexible", flexible).apply();
        replaceCentered(headerFrame, header());
        render(0);
    }

    void refresh() {
        render(scroll.getScrollY());
    }

    private void createLayout() {
        LinearLayout root = ui.column();
        root.setBackgroundColor(BACKGROUND);
        Ui.fitInsets(root, false);
        headerFrame = addCentered(root, header(), WRAP, 0);
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        FrameLayout pageFrame = new FrameLayout(this);
        page = ui.constrainedColumn();
        ui.padding(page, 20, 5, 20, 22);
        pageFrame.addView(page, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        scroll.addView(pageFrame, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        ui.divider(root, 0);
        navFrame = addCentered(root, navigation(), WRAP, 0);
        navFrame.setBackgroundColor(WHITE);
        displayedTab = tab;
        displayedDate = today;
        setContentView(root);
        root.requestApplyInsets();
    }

    private void replaceCentered(FrameLayout frame, View content) {
        frame.removeAllViews();
        frame.addView(content, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER_HORIZONTAL));
    }

    private void render(int previousScroll) {
        LocalDate day = LocalDate.now();
        today = day;
        int request = ++generation;
        int target = tab;
        if (displayedTab != tab || !today.equals(displayedDate)) {
            replaceCentered(headerFrame, header());
            if (displayedTab != tab) replaceCentered(navFrame, navigation());
            displayedTab = tab;
            displayedDate = today;
            page.removeAllViews();
        }
        if (page.getChildCount() == 0) ui.add(page, ui.text("正在读取记录…", 14, MUTED, false), 12);

        LocalDate selection = target == REVIEW ? review.selection(day) : null;
        LocalDate before = cursors.isEmpty() ? null : LocalDate.parse(cursors.get(cursors.size() - 1));
        tasks.read(store -> request == generation ? load(store, target, day, selection, before) : null, display -> {
            if (request != generation || display == null) return;
            page.removeAllViews();
            display.run();
            scroll.post(() -> {
                if (request == generation) scroll.scrollTo(0, previousScroll);
            });
        }, () -> {
            if (request != generation) return;
            page.removeAllViews();
            ui.add(page, ui.primary("重新加载", this::refresh), 12);
        });
    }

    // Only the returned action touches views. Inputs are snapshots of the navigation state.
    private Runnable load(Store store, int target, LocalDate day, LocalDate selection, LocalDate before) {
        if (target == TODAY) {
            Readings readings = new Readings(store, day);
            Journal.Goal goal = store.goal();
            Journal.Distribution distribution = forecasts.get(day, goal, readings.recent);
            RecordForecast records = goal == null || goal.direction == Journal.Direction.UNSET ? null
                    : RecordForecast.estimate(store.weights(day.minusDays(RecordForecast.DAYS - 1), day), day, goal);
            return () -> new TodayPage(this, ui, editors, updates, backupFiles, readings, goal)
                    .show(page, distribution, records);
        }
        if (target == WEIGHT) {
            Readings readings = new Readings(store, day);
            List<Journal.Weight> rows = store.weightPage(before);
            boolean reset = before != null && rows.isEmpty();
            List<Journal.Weight> history = reset ? store.weightPage(null) : rows;
            return () -> {
                if (reset) cursors.clear();
                new WeightPage(this, ui, editors, day, tasks, cursors).show(page, readings, history);
            };
        }
        if (target == TRAINING) {
            boolean flexible = flexible(this);
            TrainingPage.Data data = new TrainingPage.Data(store, day, flexible);
            return () -> {
                TrainingPage training = new TrainingPage(this, ui, editors, day, data.drafts, planFiles);
                training.show(page, data);
                if (returning) return;
                String action = pendingDesktopAction;
                pendingDesktopAction = null;
                if (DesktopBall.TODAY_ACTION.equals(action)) training.openShortcut(data);
                else if (DesktopBall.TEMPORARY_ACTION.equals(action)) editors.openTemporaryWorkout();
            };
        }
        Review.Data data = new Review.Data(store, day, selection);
        return () -> review.show(page, day, data);
    }

    void scrollToHistory(View history) {
        scroll.post(() -> {
            if (history.isAttachedToWindow()) scroll.scrollTo(0, history.getTop() - ui.dp(42));
        });
    }

    private FrameLayout addCentered(LinearLayout parent, View child, int height, int marginTop) {
        FrameLayout frame = new FrameLayout(this);
        frame.addView(child, new FrameLayout.LayoutParams(MATCH, height, Gravity.CENTER_HORIZONTAL));
        ui.add(parent, frame, marginTop);
        return frame;
    }

    private View header() {
        LinearLayout holder = ui.constrainedColumn();
        ui.padding(holder, 20, 9, 20, 8);
        LinearLayout header = ui.row();
        header.setMinimumHeight(ui.dp(49));
        ui.add(holder, header, 0);
        if (tab == TODAY) {
            ImageView mark = new ImageView(this);
            mark.setImageResource(getApplicationInfo().icon);
            mark.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            header.addView(mark, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
            String name = getApplicationInfo().loadLabel(getPackageManager()).toString();
            ui.weighted(header, ui.heading(name, 25), 1, 9);
            header.addView(ui.pill(HEADER_DATE.format(today) + " · " + weekday(today), TINT, GREEN));
        } else if (tab == WEIGHT) {
            ui.weighted(header, ui.heading("体重", 26), 1, 0);
            header.addView(ui.button("补记", TINT, GREEN, 0, editors::pickWeightDate));
        } else if (tab == TRAINING) {
            ui.weighted(header, ui.heading("训练", 26), 1, 0);
            header.addView(flexible(this) ? ui.primary("＋ 新建卡片", () -> editors.editCard(null))
                    : ui.primary("＋ 新建计划", () -> editors.editPlan(null)));
        } else {
            ui.weighted(header, ui.heading("复盘", 26), 1, 0);
            header.addView(ui.secondary("记录腰围", () -> editors.pickDate(LocalDate.now(), editors::editWaist)));
        }
        return holder;
    }

    private LinearLayout navigation() {
        LinearLayout holder = ui.constrainedColumn();
        LinearLayout row = ui.row();
        ui.padding(row, 14, 5, 14, 4);
        ui.add(holder, row, 0);
        String[] destinations = {"今天", "体重", "训练", "复盘"};
        Icon[] icons = {Icon.HOME, Icon.SCALE, Icon.TRAINING, Icon.CALENDAR};
        for (int i = 0; i < destinations.length; i++) {
            final int destination = i;
            boolean active = tab == i;
            LinearLayout item = ui.column();
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(ui.dp(54));
            item.setBackground(ui.ripple(WHITE, 0, 14));
            item.setSelected(active);
            item.setFocusable(true);
            item.setContentDescription(destinations[i]);
            item.setOnClickListener(view -> switchTab(destination));
            FrameLayout symbol = new FrameLayout(this);
            symbol.setBackground(ui.shape(active ? TINT : WHITE, 0, 12));
            symbol.addView(ui.icon(icons[i], active ? GREEN : MUTED, 21),
                    new FrameLayout.LayoutParams(ui.dp(21), ui.dp(21), Gravity.CENTER));
            item.addView(symbol, new LinearLayout.LayoutParams(ui.dp(51), ui.dp(29)));
            TextView label = ui.text(destinations[i], 12, active ? GREEN : MUTED, active);
            label.setGravity(Gravity.CENTER);
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ui.add(item, label, 0);
            ui.weighted(row, item, 1, 0);
        }
        return holder;
    }

    private void switchTab(int next) {
        if (tab != next) {
            if (next != TRAINING) pendingDesktopAction = null;
            tab = next;
            render(0);
        }
    }

    View weightValue(double value, int size, int color, int unitColor) {
        LinearLayout row = ui.row();
        row.setBaselineAligned(true);
        row.setGravity(Gravity.BOTTOM);
        TextView number = ui.text(Double.isNaN(value) ? "—" : kg(value), size, color, true);
        number.setIncludeFontPadding(false);
        row.addView(number);
        TextView unit = ui.text("kg", 14, unitColor, true);
        unit.setIncludeFontPadding(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP, WRAP);
        params.leftMargin = ui.dp(6);
        row.addView(unit, params);
        return row;
    }

    void startWorkout(Journal.Session session) {
        if (!session.date.equals(LocalDate.now())) return;
        tasks.change(store -> store.startWorkout(session), this::openWorkout);
    }

    void startTemporaryWorkout(String name, Runnable started) {
        LocalDate date = LocalDate.now();
        tasks.change(store -> store.startTemporaryDraft(date, name), draft -> {
            started.run();
            openWorkout(draft);
        });
    }

    void openWorkout(Journal.WorkoutDraft draft) {
        if (returning) return;
        Intent intent = new Intent(this, WorkoutActivity.class).putExtra(WorkoutActivity.DATE, draft.date.toString())
                .putExtra(WorkoutActivity.PLAN, draft.plan.id).putExtra(WorkoutActivity.SESSION, draft.sessionId);
        startActivityForResult(intent, WORKOUT_REQUEST);
    }

    void trainingSaved(LocalDate date, Journal.Source source) {
        refresh();
        LocalDate day = LocalDate.now();
        LocalDate monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate sunday = monday.plusDays(6);
        tasks.read(store -> new Journal.Week(day, store.schedule(monday, sunday),
                store.checkIns(monday, sunday), store.drafts(monday, sunday)),
                week -> editors.showCompleted(date, week, source), () -> {});
    }

    static String kg(double value) {
        return KG.format(value);
    }

    static String weekday(LocalDate date) {
        return "周" + DAYS[date.getDayOfWeek().getValue() - 1];
    }
}
