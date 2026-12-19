package com.lianji.fitlog;

import android.app.Activity;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;

import static com.lianji.fitlog.MainActivity.*;
import static com.lianji.fitlog.Ui.*;

final class TodayPage {
    private final MainActivity activity;
    private final Ui ui;
    private final Editors editors;
    private static final String FORECAST_DEADLINE = "forecast_deadline";
    private static final String FORECAST_SELECTION_DAY = "forecast_selection_day";

    private final LocalDate today;
    private final Readings readings;
    private final Journal.Goal goal;
    private final Updates updates;
    private final BackupFiles backupFiles;

    TodayPage(MainActivity activity, Ui ui, Editors editors, Updates updates, BackupFiles backupFiles,
              Readings readings, Journal.Goal goal) {
        this.activity = activity;
        this.ui = ui;
        this.editors = editors;
        this.updates = updates;
        this.backupFiles = backupFiles;
        this.readings = readings;
        this.today = readings.today;
        this.goal = goal;
    }

    void show(LinearLayout page, Journal.Distribution distribution, RecordForecast records) {
        Double todayWeight = readings.todayWeight;
        double weekAverage = readings.weekAverage;
        LinearLayout hero = ui.column();
        hero.setBackground(ui.shape(FOREST, 0, 24));
        ui.padding(hero, 18, 16, 18, 16);
        LinearLayout labelRow = ui.row();
        ui.weighted(labelRow, ui.text("今日体重", 15, PALE, true), 1, 0);
        labelRow.addView(ui.pill(todayWeight == null ? "待记录" : "已确认", 0xff2d5345, LIME));
        ui.add(hero, labelRow, 0);
        ui.add(hero, activity.weightValue(todayWeight == null ? Double.NaN : todayWeight, 42, WHITE, PALE), 2);
        String average = Double.isNaN(weekAverage) ? "暂无" : kg(weekAverage) + " kg";
        ui.add(hero, ui.text("7 天均重  " + average, 14, PALE, false), 2);

        ui.add(hero, ui.text("(建议早晨起床，空腹称重!)", 12, PALE, true), 9);

        LinearLayout actions = ui.row();
        if (todayWeight == null) {
            ui.weighted(actions, ui.button("记录体重", LIME, FOREST, 0, () -> editors.editWeight(LocalDate.now())), 2, 0);
        }
        ui.weighted(actions, ui.button(todayWeight == null ? "补记" : "补记历史体重", 0xff285344, WHITE, 0xff426e5b,
                editors::pickWeightDate), 1, todayWeight == null ? 9 : 0);
        ui.add(hero, actions, 12);
        ui.add(page, hero, 0);

        Journal.Forecast forecast = distribution == null ? null
                : distribution.at(today, preferredForecastDeadline(today, activity.getPreferences(Activity.MODE_PRIVATE)));
        ui.add(page, forecastCard(forecast), 13);
        LinearLayout probability = ui.column();
        ui.add(page, probability, 10);
        showProbability(probability, distribution, forecast);
        if (goal != null && goal.direction != Journal.Direction.UNSET
                && forecast.status != Journal.ForecastStatus.REACHED) {
            ui.add(page, new AnalysisCards(activity, ui).forecast(records), 13);
        }
        LinearLayout backup = ui.card();
        ui.add(backup, ui.heading("数据备份与恢复", 18), 0);
        ui.add(backup, ui.text("换机或卸载前，请将完整备份另存到安全位置。文件含个人记录，未加密。", 13, MUTED, false), 6);
        LinearLayout files = ui.row();
        ui.weighted(files, ui.secondary("导出完整备份", backupFiles::export), 1, 0);
        ui.weighted(files, ui.secondary("恢复备份", backupFiles::restore), 1, 8);
        ui.add(backup, files, 10);
        ui.add(page, backup, 13);
        LinearLayout version = ui.row();
        ui.weighted(version, ui.text("版本 " + updates.currentVersion(), 13, MUTED, false), 1, 0);
        version.addView(ui.secondary("检查更新", updates::check));
        ui.add(page, version, 13);
        LinearLayout project = ui.row();
        Button projectLink = ui.secondary("GitHub 项目主页", updates::openProject);
        ui.padding(projectLink, 8, 8, 8, 8);
        project.addView(projectLink);
        TextView starHint = ui.text("觉得好用，欢迎给项目点个 Star。", 13, MUTED, false);
        starHint.setMaxLines(1);
        starHint.setEllipsize(TextUtils.TruncateAt.END);
        starHint.setGravity(Gravity.CENTER_VERTICAL);
        starHint.setAutoSizeTextTypeUniformWithConfiguration(8, 13, 1, TypedValue.COMPLEX_UNIT_SP);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(0, ui.dp(48), 1);
        hintParams.leftMargin = ui.dp(6);
        project.addView(starHint, hintParams);
        ui.add(page, project, 8);
        TextView privacy = ui.text("卸载会清除应用中的记录", 12, MUTED, false);
        privacy.setGravity(Gravity.CENTER);
        ui.add(page, privacy, 16);
    }

    private View forecastCard(Journal.Forecast forecast) {
        LinearLayout card = ui.card();
        LinearLayout bar = ui.row();
        bar.addView(ui.icon(Icon.TARGET, GREEN, 20));
        ui.weighted(bar, ui.heading(activity.getString(R.string.forecast_title), 18), 1, 8);
        if (forecast == null) bar.addView(ui.secondary(activity.getString(R.string.forecast_set_goal), editors::editGoal));
        ui.add(card, bar, 0);
        if (forecast == null) {
            ui.add(card, ui.text(activity.getString(R.string.forecast_setup_hint), 14, MUTED, false), 8);
            return card;
        }

        LinearLayout target = ui.row();
        boolean needsDirection = forecast.status == Journal.ForecastStatus.NEEDS_DIRECTION;
        int goalLabel = needsDirection ? R.string.forecast_goal_weight
                : goal.direction == Journal.Direction.GAIN ? R.string.forecast_gain : R.string.forecast_loss;
        ui.weighted(target, ui.text(activity.getString(goalLabel), 14, MUTED, false), 1, 0);
        Button goalValue = ui.secondary(kg(goal.kg) + " kg", editors::editGoal);
        goalValue.setContentDescription(activity.getString(R.string.forecast_goal_weight_a11y, activity.getString(goalLabel), kg(goal.kg)));
        target.addView(goalValue);
        ui.add(card, target, 6);
        if (needsDirection) {
            ui.add(card, ui.primary(activity.getString(R.string.forecast_choose_direction), editors::editGoal), 8);
        }
        boolean estimated = forecast.status == Journal.ForecastStatus.ESTIMATED;
        boolean reached = forecast.status == Journal.ForecastStatus.REACHED;
        if (estimated || reached) {
            boolean limited = forecast.date == null;
            LocalDate date = limited ? today.plusDays(forecast.maxDays) : forecast.date;
            int label = reached ? R.string.forecast_recorded_date
                    : limited ? R.string.forecast_latest_date : R.string.forecast_estimated_date;
            ui.add(card, ui.text(activity.getString(label), 13, MUTED, false), 10);
            ui.add(card, ui.text(FULL_DATE.format(date), 22, GREEN, true), 3);
            if (estimated) {
                String detail = activity.getString(limited ? R.string.forecast_below_half : R.string.forecast_first_half);
                String trend = activity.getString(R.string.forecast_weight_trend, forecast.kgPerWeek);
                ui.add(card, ui.text(detail + trend, 13, MUTED, false), 5);
                ui.add(card, ui.text(activity.getString(R.string.forecast_explanation), 13, MUTED, false), 5);
            }
        }
        return card;
    }

    private static LocalDate preferredForecastDeadline(LocalDate asOf, SharedPreferences preferences) {
        long day = asOf.toEpochDay();
        long furthest = day + Journal.MAX_FORECAST_DAYS;
        long saved = preferences.getLong(FORECAST_DEADLINE, furthest);
        if (preferences.getLong(FORECAST_SELECTION_DAY, Long.MIN_VALUE) == day && saved >= day && saved <= furthest) {
            return LocalDate.ofEpochDay(saved);
        }
        return LocalDate.ofEpochDay(furthest);
    }

    private void showProbability(LinearLayout host, Journal.Distribution distribution, Journal.Forecast forecast) {
        host.removeAllViews();
        ui.add(host, probabilityCard(forecast, () -> {
            if (!today.equals(LocalDate.now())) {
                activity.refresh();
                return;
            }
            editors.pickDate(forecast.deadline, today, today.plusDays(forecast.maxDays), deadline -> {
                if (!today.equals(LocalDate.now())) {
                    activity.refresh();
                    return;
                }
                activity.getPreferences(Activity.MODE_PRIVATE).edit()
                        .putLong(FORECAST_DEADLINE, deadline.toEpochDay())
                        .putLong(FORECAST_SELECTION_DAY, today.toEpochDay())
                        .apply();
                if (host.isAttachedToWindow()) showProbability(host, distribution, distribution.at(today, deadline));
                else activity.refresh();
            });
        }), 0);
    }

    private View probabilityCard(Journal.Forecast forecast, Runnable pick) {
        LinearLayout card = ui.row();
        card.setBackground(ui.shape(0xfff1f7f0, 0xffdce9df, 20));
        ui.padding(card, 16, 12, 13, 12);
        LinearLayout detail = ui.column();
        ui.add(detail, ui.heading(activity.getString(R.string.forecast_probability_title), 18), 0);
        if (forecast != null && forecast.status != Journal.ForecastStatus.NEEDS_DIRECTION
                && forecast.status != Journal.ForecastStatus.REACHED) {
            Button selectDate = ui.secondary(activity.getString(R.string.forecast_deadline_button, HEADER_DATE.format(forecast.deadline)),
                    pick);
            selectDate.setContentDescription(activity.getString(R.string.forecast_deadline_a11y, FULL_DATE.format(forecast.deadline)));
            ui.add(detail, selectDate, 5);
            if (forecast.status == Journal.ForecastStatus.ESTIMATED) {
                String range = activity.getString(R.string.forecast_range, Journal.FORECAST_WINDOW_DAYS, forecast.maxDays);
                ui.add(detail, ui.text(range, 12, MUTED, false), 5);
            }
        }
        ui.weighted(card, detail, 1, 0);
        LinearLayout.LayoutParams gaugeSize = new LinearLayout.LayoutParams(ui.dp(102), ui.dp(102));
        gaugeSize.leftMargin = ui.dp(8);
        card.addView(new ProbabilityGauge(activity, forecast), gaugeSize);
        return card;
    }
}
