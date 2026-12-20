package com.lianji.fitlog;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static com.lianji.fitlog.Ui.*;

final class Editors {
    static final int PLAN_MINUTES = -1;
    private static final int PLAN_OVERVIEW = -2;
    private static final int DECIMAL = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
    private static final int INTEGER = InputType.TYPE_CLASS_NUMBER;
    private final MainActivity activity;
    private final Ui ui;
    private final JournalTasks tasks;

    Editors(MainActivity activity, Ui ui, JournalTasks tasks) {
        this.activity = activity;
        this.ui = ui;
        this.tasks = tasks;
    }

    void pickWeightDate() {
        pickDate(LocalDate.now().minusDays(1), this::editWeight);
    }

    void pickDate(LocalDate latest, Consumer<LocalDate> selected) {
        pickDate(latest, null, latest, selected);
    }

    void pickDate(LocalDate initial, LocalDate earliest, LocalDate latest, Consumer<LocalDate> selected) {
        DatePickerDialog picker = new DatePickerDialog(activity,
                (view, year, month, day) -> selected.accept(LocalDate.of(year, month + 1, day)),
                initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
        ZoneId zone = ZoneId.systemDefault();
        picker.getDatePicker().setFirstDayOfWeek(Calendar.MONDAY);
        if (earliest != null) {
            picker.getDatePicker().setMinDate(earliest.atStartOfDay(zone).toInstant().toEpochMilli());
        }
        picker.getDatePicker().setMaxDate(latest.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli());
        picker.setButton(DialogInterface.BUTTON_POSITIVE, "确定", picker);
        picker.setButton(DialogInterface.BUTTON_NEGATIVE, "取消", picker);
        picker.show();
    }

    void editWeight(LocalDate date) {
        tasks.read(db -> db.weight(date), current -> showWeight(date, current), () -> {});
    }

    private void showWeight(LocalDate date, Journal.Weight current) {
        boolean today = date.equals(LocalDate.now());
        Panel panel = new Panel(current == null ? "记录体重" : "编辑体重");
        LinearLayout dateRow = ui.row();
        dateRow.addView(ui.icon(Icon.CALENDAR, GREEN, 18));
        ui.weighted(dateRow, ui.text(MainActivity.FULL_DATE.format(date) + " · " + MainActivity.weekday(date), 14, MUTED, false), 1, 8);
        ui.add(panel.form, dateRow, 0);
        EditText weight = input(panel, "例如 72.5", current == null ? "" : MainActivity.kg(current.value), DECIMAL, 6);
        field(panel.form, "体重（kg）", weight, 14);
        if (current != null && !today && !current.locked) {
            ui.add(panel.form, ui.button("删除这条记录", WHITE, RED, LINE, () -> confirm("删除体重记录",
                    MainActivity.FULL_DATE.format(date) + "的体重记录将被删除。", "删除", RED,
                    () -> save(panel, store -> store.deleteWeight(date), "体重记录已删除"))), 11);
        }
        panel.actions(current == null && today ? "下一步" : "保存", GREEN, () -> {
            Double kg = decimal(weight, panel, "kg");
            if (kg == null) return;
            LocalDate currentDate = LocalDate.now();
            if (date.isAfter(currentDate)) {
                panel.error("请选择今天或之前的日期。");
                return;
            }
            if (current != null) {
                save(panel, store -> store.updateWeight(date, kg), "体重已修改");
            } else if (today || date.equals(currentDate)) {
                confirm("确认今日体重", MainActivity.FULL_DATE.format(date) + " · " + MainActivity.kg(kg)
                        + " kg\n确认后可立即到「体重」页的「记录历史」中点「修改」。", "确认记录", GREEN,
                        () -> save(panel, store -> store.saveWeight(date, kg, true), "今日体重已确认"));
            } else {
                save(panel, store -> store.saveWeight(date, kg, false), "体重已记录");
            }
        });
        panel.show(current == null ? null : weight);
    }

    void editGoal() {
        tasks.read(Store::goal, this::showGoal, () -> {});
    }

    private void showGoal(Journal.Goal current) {
        Panel panel = new Panel(current == null ? "设置目标体重" : "编辑目标体重");
        EditText weight = input(panel, "例如 68.0", current == null ? "" : MainActivity.kg(current.kg), DECIMAL, 6);
        field(panel.form, "目标体重（kg）", weight, 0);
        RadioGroup directions = new RadioGroup(activity);
        RadioButton loss = goalOption("减重 · 体重不高于目标");
        RadioButton gain = goalOption("增重 · 体重不低于目标");
        directions.addView(loss);
        directions.addView(gain);
        if (current != null && current.direction == Journal.Direction.LOSS) directions.check(loss.getId());
        if (current != null && current.direction == Journal.Direction.GAIN) directions.check(gain.getId());
        ui.add(panel.form, directions, 8);
        if (current != null) {
            ui.add(panel.form, ui.button("移除目标", WHITE, RED, LINE, () -> confirm("移除目标体重",
                    "移除目标后将关闭达标预测。", "移除", RED,
                    () -> save(panel, Store::deleteGoal, "目标已移除"))), 11);
        }
        panel.actions("保存", GREEN, () -> {
            Double kg = decimal(weight, panel, "kg");
            if (kg == null) return;
            if (directions.getCheckedRadioButtonId() == View.NO_ID) {
                panel.error("请选择减重或增重。");
                return;
            }
            Journal.Direction direction = gain.isChecked() ? Journal.Direction.GAIN : Journal.Direction.LOSS;
            save(panel, store -> store.saveGoal(new Journal.Goal(kg, direction)), "目标已保存");
        });
        panel.show(current != null && current.direction == Journal.Direction.UNSET ? null : weight);
    }

    private RadioButton goalOption(String label) {
        RadioButton button = new RadioButton(activity);
        button.setId(View.generateViewId());
        button.setText(label);
        button.setTextSize(15);
        button.setTextColor(TEXT);
        button.setMinHeight(ui.dp(48));
        return button;
    }

    void editWaist(LocalDate date) {
        tasks.read(db -> db.waist(date), current -> showWaist(date, current), () -> {});
    }

    private void showWaist(LocalDate date, Double current) {
        Panel panel = new Panel(current == null ? "记录腰围" : "编辑腰围");
        ui.add(panel.form, ui.text(MainActivity.FULL_DATE.format(date), 14, MUTED, false), 0);
        EditText value = input(panel, "例如 80.5", current == null ? "" : MainActivity.kg(current), DECIMAL, 6);
        field(panel.form, "腰围（cm）", value, 10);
        if (current != null) ui.add(panel.form, ui.button("删除腰围记录", WHITE, RED, LINE, () -> confirm("删除腰围记录",
                MainActivity.FULL_DATE.format(date) + "的腰围记录将被删除。", "删除", RED,
                () -> save(panel, store -> store.deleteWaist(date), "腰围记录已删除"))), 11);
        panel.actions("保存", GREEN, () -> {
            Double cm = decimal(value, panel, "cm");
            if (cm != null && !date.isAfter(LocalDate.now())) save(panel, store -> store.saveWaist(date, cm), "腰围已记录");
        });
        panel.show(current == null ? null : value);
    }

    void quickCheckIn(Journal.Session session) {
        Panel panel = new Panel(session.date.equals(LocalDate.now()) ? "确认训练打卡" : "确认补打卡");
        ui.add(panel.form, ui.text(session.plan.name + " · " + MainActivity.FULL_DATE.format(session.date), 14, MUTED, false), 0);
        EditText minutes = input(panel, "可选填", "", INTEGER, 4);
        field(panel.form, "实际训练时长（分钟）", minutes, 11);
        ui.add(panel.form, ui.text(activity.getString(R.string.check_in_lock_hint), 14, MUTED, false), 10);
        panel.actions(activity.getString(R.string.check_in_undo), activity.getString(R.string.check_in_confirm), GREEN, () -> {
            boolean hasMinutes = !minutes.getText().toString().trim().isEmpty();
            int duration = integer(minutes, 1440);
            if (hasMinutes && duration < 1) {
                panel.error("请输入 1 至 1440 分钟。");
            } else if (session.date.isAfter(LocalDate.now())) {
                panel.error("训练日期尚未到来。");
            } else {
                tasks.write(store -> store.checkIn(session, hasMinutes ? duration * 60L : null), () -> {
                    panel.dialog.dismiss();
                    activity.trainingSaved(session.date, session.source);
                });
            }
        });
        panel.show();
    }

    void editPlan(Journal.Plan plan) {
        editPlan(plan, PLAN_OVERVIEW);
    }

    void editPlan(Journal.Plan plan, int numberField) {
        editTemplate(plan, numberField, false);
    }

    void editCard(Journal.Plan plan) {
        editTemplate(plan, PLAN_OVERVIEW, true);
    }

    void manageCard(Journal.Plan plan) {
        boolean linked = plan.days != 0;
        new AlertDialog.Builder(activity).setTitle(plan.name)
                .setItems(new String[]{linked ? "编辑原计划" : "编辑卡片", "另存为独立卡片"}, (dialog, which) -> {
                    if (which == 1) editCard(new Journal.Plan(0, plan.name, 0, plan.minutes, plan.exercises));
                    else if (linked) editPlan(plan);
                    else editCard(plan);
                }).setNegativeButton("取消", null).show();
    }

    private void editTemplate(Journal.Plan plan, int numberField, boolean card) {
        boolean creating = plan == null || plan.id == 0;
        Panel panel = new Panel((creating ? "新建" : "编辑") + (card ? "训练卡片" : "训练计划"));
        if (plan == null) {
            Button temporary = ui.secondary("临时训练", () -> openTemporaryWorkout(panel));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(WRAP, WRAP);
            size.leftMargin = ui.dp(8);
            panel.header.addView(temporary, size);
        }
        EditText name = input(panel, "例如 全身力量", plan == null ? "" : plan.name, InputType.TYPE_CLASS_TEXT, 40);
        field(panel.form, card ? "卡片名称" : "计划名称", name, 0);
        List<Button> dayButtons = new ArrayList<>();
        if (!card) {
            ui.add(panel.form, ui.text("训练日（每周重复）", 14, TEXT, true), 12);
            LinearLayout days = ui.row();
            int initialDays = plan == null ? Journal.dayBit(LocalDate.now().getDayOfWeek()) : plan.days;
            for (DayOfWeek day : DayOfWeek.values()) {
                int index = day.getValue() - 1;
                Button button = ui.button("周" + MainActivity.DAYS[index], BACKGROUND, MUTED, 0, () -> {});
                button.setTextSize(12);
                ui.padding(button, 0, 6, 0, 6);
                setDay(button, (initialDays & Journal.dayBit(day)) != 0);
                button.setOnClickListener(view -> {
                    setDay(button, !button.isSelected());
                    panel.error("");
                });
                ui.weighted(days, button, 1, index == 0 ? 0 : 3);
                dayButtons.add(button);
            }
            ui.add(panel.form, days, 5);
        }
        EditText minutes = input(panel, "例如 35", plan == null ? "" : Integer.toString(plan.minutes), INTEGER, 4);
        field(panel.form, "训练时长（分钟）", minutes, 12);

        LinearLayout exerciseHeading = ui.row();
        ui.weighted(exerciseHeading, ui.text("动作与组数", 14, TEXT, true), 1, 0);
        LinearLayout exerciseList = ui.column();
        List<ExerciseInput> fields = new ArrayList<>();
        exerciseHeading.addView(ui.secondary("＋ 添加动作", () -> {
            ExerciseInput added = addExercise(panel, exerciseList, fields, null);
            panel.error("");
            added.name.requestFocus();
        }));
        ui.add(panel.form, exerciseHeading, 8);
        ui.add(panel.form, exerciseList, 0);
        if (plan == null) addExercise(panel, exerciseList, fields, null);
        else for (Journal.Exercise exercise : plan.exercises) addExercise(panel, exerciseList, fields, exercise);

        if (!creating) {
            ui.add(panel.form, ui.button(card ? "删除卡片" : "删除计划", WHITE, RED, LINE, () -> {
                AlertDialog.Builder prompt = new AlertDialog.Builder(activity)
                        .setTitle(card ? "删除训练卡片？" : "删除固定计划？")
                        .setMessage(card ? "已有打卡和训练草稿会保留。" : "停止排期并移除关联卡片。以往排期、打卡和草稿会保留。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", (dialog, which) ->
                                save(panel, store -> store.deletePlan(plan.id), card ? "卡片已删除" : "计划已删除"));
                if (!card) prompt.setNeutralButton("仅取消排期，保留卡片", (dialog, which) ->
                        save(panel, store -> store.savePlan(new Journal.Plan(plan.id, plan.name, 0,
                                plan.minutes, plan.exercises)), "已保留为独立卡片"));
                prompt.show();
            }), 11);
        }
        panel.actions(card ? "保存卡片" : "保存计划", GREEN, () -> {
            panel.error("");
            String title = name.getText().toString().trim();
            if (title.isEmpty()) {
                panel.error(card ? "请输入卡片名称。" : "请输入计划名称。");
                name.requestFocus();
                return;
            }
            int mask = 0;
            for (int i = 0; i < dayButtons.size(); i++) {
                if (dayButtons.get(i).isSelected()) mask |= Journal.dayBit(DayOfWeek.of(i + 1));
            }
            if (!card && mask == 0) {
                panel.error("请选择至少一个训练日。");
                return;
            }
            int duration = integer(minutes, 1440);
            if (duration < 1) {
                panel.error("请输入 1–1440 分钟的训练时长。");
                minutes.requestFocus();
                return;
            }
            if (fields.isEmpty()) {
                panel.error("请添加至少一个训练动作。");
                return;
            }
            List<Journal.Exercise> exercises = new ArrayList<>();
            for (ExerciseInput entry : fields) {
                String exercise = entry.name.getText().toString().trim();
                if (exercise.isEmpty()) {
                    panel.error("请填写动作名称。");
                    entry.name.requestFocus();
                    return;
                }
                int sets = integer(entry.sets, 999);
                if (sets < 1) {
                    panel.error("请输入 1–999 组。");
                    entry.sets.requestFocus();
                    return;
                }
                exercises.add(new Journal.Exercise(exercise, sets));
            }
            Journal.Plan updated = new Journal.Plan(plan == null ? 0 : plan.id, title, mask, duration, exercises);
            save(panel, store -> store.savePlan(updated), card ? "训练卡片已保存" : "训练计划已保存");
        });
        EditText focus = numberField == PLAN_MINUTES ? minutes : null;
        if (numberField >= 0) focus = fields.get(numberField).sets;
        panel.show(focus);
    }

    void resetPlans() {
        confirm("重置训练计划",
                "从今天起用内置计划替换当前每周计划，独立卡片不受影响。\n以往排期、打卡和训练草稿会保留。",
                "确认重置", RED, () -> tasks.write(Store::resetPlans, () -> {
                    activity.refresh();
                    Toast.makeText(activity, "已恢复内置训练计划", Toast.LENGTH_SHORT).show();
                }));
    }

    void openTemporaryWorkout() {
        openTemporaryWorkout(null);
    }

    private void openTemporaryWorkout(Panel planEditor) {
        tasks.read(Store::temporaryNames, names -> {
            if (planEditor == null || planEditor.dialog.isShowing()) showTemporaryWorkout(planEditor, names);
        }, () -> {});
    }

    private void showTemporaryWorkout(Panel planEditor, List<String> names) {
        Panel panel = new Panel("临时训练");
        EditText name = input(panel, "例如 俯卧撑", "", InputType.TYPE_CLASS_TEXT, 40);
        field(panel.form, "训练名称", name, 0);
        LinearLayout history = ui.column();
        showTemporaryNames(history, name, names);
        ui.add(panel.form, history, 0);
        Runnable start = () -> {
            if (!panel.dialog.isShowing()) return;
            String title = requiredName(panel, name);
            if (title == null) return;
            activity.startTemporaryWorkout(title, () -> {
                panel.dialog.dismiss();
                if (planEditor != null) planEditor.dialog.dismiss();
            });
        };
        name.setImeOptions(EditorInfo.IME_ACTION_GO);
        name.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_GO) return false;
            start.run();
            return true;
        });
        panel.actions("开始训练", GREEN, start);
        panel.show(names.isEmpty() ? name : null);
    }

    private void showTemporaryNames(LinearLayout history, EditText field, List<String> names) {
        history.removeAllViews();
        if (names.isEmpty()) return;
        ui.add(history, ui.heading("最近使用", 14), 13);
        for (String name : names) {
            LinearLayout row = ui.row();
            Button fill = ui.secondary(name, () -> {
                field.setText(name);
                field.setSelection(field.length());
            });
            fill.setMaxLines(2);
            fill.setEllipsize(TextUtils.TruncateAt.END);
            ui.weighted(row, fill, 1, 0);
            Button edit = ui.button("编辑", BACKGROUND, MUTED, LINE, () -> editTemporaryName(name, updated -> {
                if (field.getText().toString().trim().equals(name)) field.setText(updated);
                tasks.read(Store::temporaryNames, updatedNames -> showTemporaryNames(history, field, updatedNames), () -> {});
            }));
            edit.setContentDescription("编辑常用训练名称 " + name);
            LinearLayout.LayoutParams editSize = new LinearLayout.LayoutParams(WRAP, WRAP);
            editSize.leftMargin = ui.dp(6);
            row.addView(edit, editSize);
            ui.add(history, row, 6);
        }
    }

    private void editTemporaryName(String original, Consumer<String> onChange) {
        Panel panel = new Panel("编辑常用训练名称");
        EditText name = input(panel, "例如 俯卧撑", original, InputType.TYPE_CLASS_TEXT, 40);
        field(panel.form, "训练名称", name, 0);
        ui.add(panel.form, ui.button("移除名称", WHITE, RED, LINE, () -> {
            tasks.write(store -> store.deleteTemporaryName(original), () -> {
                panel.dialog.dismiss();
                onChange.accept("");
            });
        }), 9);
        panel.actions("保存", GREEN, () -> {
            String title = requiredName(panel, name);
            if (title == null) return;
            tasks.write(store -> store.renameTemporaryName(original, title), () -> {
                panel.dialog.dismiss();
                onChange.accept(title);
            });
        });
        panel.show(name);
    }

    private String requiredName(Panel panel, EditText field) {
        String name = field.getText().toString().trim();
        if (!name.isEmpty()) return name;
        panel.error("请输入训练名称。");
        field.requestFocus();
        return null;
    }

    private ExerciseInput addExercise(Panel panel, LinearLayout list, List<ExerciseInput> fields, Journal.Exercise exercise) {
        LinearLayout row = ui.row();
        EditText name = input(panel, "动作名称", exercise == null ? "" : exercise.name, InputType.TYPE_CLASS_TEXT, 40);
        EditText sets = input(panel, "组数", exercise == null ? "" : Integer.toString(exercise.sets), INTEGER, 3);
        ExerciseInput fieldsForRow = new ExerciseInput(name, sets);
        fields.add(fieldsForRow);
        ui.weighted(row, name, 1, 0);
        LinearLayout.LayoutParams setsSize = new LinearLayout.LayoutParams(ui.dp(62), WRAP);
        setsSize.leftMargin = ui.dp(7);
        row.addView(sets, setsSize);
        Button remove = ui.button("×", BACKGROUND, MUTED, 0, () -> {
            list.removeView(row);
            fields.remove(fieldsForRow);
            panel.error("");
        });
        remove.setTextSize(19);
        remove.setContentDescription("移除这个动作");
        LinearLayout.LayoutParams removeSize = new LinearLayout.LayoutParams(ui.dp(48), WRAP);
        removeSize.leftMargin = ui.dp(6);
        row.addView(remove, removeSize);
        ui.add(list, row, 7);
        return fieldsForRow;
    }

    private static final class ExerciseInput {
        final EditText name;
        final EditText sets;

        ExerciseInput(EditText name, EditText sets) {
            this.name = name;
            this.sets = sets;
        }
    }

    private void setDay(Button button, boolean active) {
        button.setSelected(active);
        button.setBackground(ui.ripple(active ? FOREST : BACKGROUND, 0, 9));
        button.setTextColor(active ? WHITE : MUTED);
    }

    void showCompleted(LocalDate date, Journal.Week week, Journal.Source source) {
        Panel panel = new Panel("恭喜打卡成功！");
        LinearLayout summary = ui.row();
        FrameLayout badge = new FrameLayout(activity);
        badge.setBackground(ui.shape(LIME, 0, 15));
        badge.addView(ui.icon(Icon.CHECK, FOREST, 26), new FrameLayout.LayoutParams(ui.dp(26), ui.dp(26), Gravity.CENTER));
        summary.addView(badge, new LinearLayout.LayoutParams(ui.dp(50), ui.dp(50)));
        boolean currentWeek = source == Journal.Source.FIXED && !date.isBefore(week.start);
        int count = week.completed();
        int total = week.sessions.size();
        String encouragement = "又完成了一次训练！";
        if (source == Journal.Source.TEMPORARY) encouragement = "临时训练已完成！";
        else if (currentWeek && total > 0 && count == total) encouragement = "本周训练全部完成！";
        ui.weighted(summary, ui.heading(encouragement, 17), 1, 13);
        ui.add(panel.form, summary, 4);
        if (currentWeek) {
            ui.add(panel.form, ui.text("本周完成 " + count + " / " + total + " 次", 15, GREEN, true), 12);
            ui.progress(panel.form, count, total, 7);
        } else {
            ui.add(panel.form, ui.text(MainActivity.FULL_DATE.format(date) + "的训练已记录，可在复盘查看。", 14, MUTED, false), 12);
        }
        ui.add(panel.actions, ui.primary("完成", panel.dialog::dismiss), 0);
        panel.show();
    }

    private void confirm(String title, String detail, String action, int color, BooleanSupplier change) {
        Panel dialog = new Panel(title);
        ui.add(dialog.form, ui.text(detail, 15, MUTED, false), 0);
        dialog.actions(action, color, () -> {
            if (change.getAsBoolean()) dialog.dialog.dismiss();
        });
        dialog.show();
    }

    private boolean save(Panel panel, Consumer<Store> write, String status) {
        return tasks.write(write, () -> {
            panel.dialog.dismiss();
            activity.refresh();
            Toast.makeText(activity, status, Toast.LENGTH_SHORT).show();
        });
    }

    private Double decimal(EditText value, Panel panel, String unit) {
        String text = value.getText().toString().trim().replace(',', '.');
        if (text.matches("[0-9]{1,3}(\\.[0-9]{0,2})?")) {
            double kg = Double.parseDouble(text);
            if (kg > 0) return kg;
        }
        panel.error("请输入 0.01–999.99 " + unit + "，最多保留两位小数。");
        value.requestFocus();
        return null;
    }

    static int integer(EditText field, int max) {
        try {
            int number = Integer.parseInt(field.getText().toString().trim());
            return number <= max ? number : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private EditText input(Panel panel, String hint, String value, int inputType, int maxLength) {
        EditText edit = new EditText(activity);
        edit.setId(View.generateViewId());
        edit.setTextColor(TEXT);
        edit.setHintTextColor(MUTED);
        edit.setTextSize(16);
        edit.setSingleLine();
        edit.setInputType(inputType);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLength)});
        edit.setHint(hint);
        edit.setText(value);
        edit.setSelectAllOnFocus(true);
        edit.setMinHeight(ui.dp(48));
        edit.setBackground(ui.shape(BACKGROUND, LINE, 11));
        edit.setOnFocusChangeListener((view, focused) -> edit.setBackground(ui.shape(BACKGROUND, focused ? GREEN : LINE, 11)));
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) {
                if (panel.error.getVisibility() == View.VISIBLE) panel.error("");
            }
        });
        ui.padding(edit, 11, 8, 11, 8);
        return edit;
    }

    private void field(LinearLayout form, String heading, EditText field, int margin) {
        TextView label = ui.text(heading, 14, TEXT, true);
        label.setLabelFor(field.getId());
        ui.add(form, label, margin);
        ui.add(form, field, 5);
    }

    private final class Panel {
        final Dialog dialog = new Dialog(activity);
        final LinearLayout root = ui.column();
        final LinearLayout header = ui.row();
        final LinearLayout form = ui.column();
        final TextView error = ui.text("", 13, RED, false);
        final LinearLayout actions = ui.column();

        Panel(String title) {
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            root.setBackground(ui.shape(WHITE, 0, 23));
            root.setFocusableInTouchMode(true);
            ui.padding(root, 18, 17, 18, 16);
            ui.weighted(header, ui.heading(title, 22), 1, 0);
            ui.add(root, header, 0);
            ScrollView scroll = new ScrollView(activity);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.addView(form, new ScrollView.LayoutParams(MATCH, WRAP));
            LinearLayout.LayoutParams scrollSpace = new LinearLayout.LayoutParams(MATCH, 0, 1);
            scrollSpace.topMargin = ui.dp(12);
            root.addView(scroll, scrollSpace);
            error.setVisibility(View.GONE);
            error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            ui.add(root, error, 6);
            ui.add(root, actions, 13);
            dialog.setContentView(root);
            dialog.setCanceledOnTouchOutside(true);
        }

        void error(String message) {
            error.setText(message);
            error.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        }

        void actions(String label, int color, Runnable onSave) {
            actions("取消", label, color, onSave);
        }

        void actions(String cancelLabel, String label, int color, Runnable onSave) {
            LinearLayout bar = ui.row();
            ui.weighted(bar, ui.secondary(cancelLabel, dialog::dismiss), 1, 0);
            ui.weighted(bar, ui.button(label, color, WHITE, 0, onSave), 1.35f, 8);
            ui.add(actions, bar, 0);
        }

        void show() {
            show(null);
        }

        void show(EditText field) {
            Window window = dialog.getWindow();
            if (window == null) return;
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setDimAmount(0.42f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | (field == null ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                    : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE));
            if (field == null) root.requestFocus();
            else {
                field.requestFocus();
                field.selectAll();
            }
            dialog.show();
            int width = activity.getResources().getDisplayMetrics().widthPixels - ui.dp(40);
            window.setLayout(Math.min(width, ui.dp(508)), WRAP);
        }
    }
}
