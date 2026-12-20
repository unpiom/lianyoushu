package com.lianji.fitlog;

import android.app.NotificationManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.SystemClock;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

final class Store extends SQLiteOpenHelper {
    private static final String CHECK_IN_COLUMNS = "day, plan_id, name, days, minutes, exercises, duration_seconds, set_logs, session_id, source_type";
    private static final String DRAFT_COLUMNS = "day, plan_id, name, days, minutes, exercises, started_at, "
            + "rest_seconds, rest_until, set_logs, set_started_at, active_exercise_index, clock_boot, clock_elapsed, clock_time, session_id, source_type";
    // If the system cannot supply a boot count, only trust elapsed time in this process.
    private static final long PROCESS_BOOT = -System.currentTimeMillis();
    private final Context context;
    private final Supplier<LocalDate> today;

    Store(Context context) {
        this(context, LocalDate::now);
    }

    Store(Context context, Supplier<LocalDate> today) {
        super(context, new File(context.getNoBackupFilesDir(), "journal.db").getAbsolutePath(), null, 10);
        this.context = context.getApplicationContext();
        this.today = today;
    }

    // The journal worker and the file workers have separate helpers. Serialize the first open
    // across them so only one SQLiteOpenHelper can create or upgrade this file at a time.
    private static final Object OPEN_LOCK = new Object();

    @Override public SQLiteDatabase getReadableDatabase() {
        synchronized (OPEN_LOCK) {
            return super.getReadableDatabase();
        }
    }

    @Override public SQLiteDatabase getWritableDatabase() {
        synchronized (OPEN_LOCK) {
            return super.getWritableDatabase();
        }
    }

    @Override public void onCreate(SQLiteDatabase db) {
        createSchema(db);
        LocalDate start = today.get();
        for (Journal.Plan plan : defaultPlans()) insertPlan(db, planValues(plan), start);
    }

    static void createSchema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE weights (day TEXT PRIMARY KEY NOT NULL, kg REAL NOT NULL, locked INTEGER NOT NULL DEFAULT 1)");
        db.execSQL("CREATE TABLE plans (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, "
                + "days INTEGER NOT NULL, minutes INTEGER NOT NULL, exercises TEXT NOT NULL)");
        db.execSQL("CREATE TABLE goal (id INTEGER PRIMARY KEY CHECK (id = 1), kg REAL NOT NULL, "
                + "direction TEXT NOT NULL DEFAULT 'UNSET')");
        db.execSQL("CREATE TABLE waist (day TEXT PRIMARY KEY NOT NULL, cm REAL NOT NULL)");
        createTemporaryTables(db);
        addScheduleHistory(db);
        createWorkoutTables(db);
    }

    private List<Journal.Plan> defaultPlans() {
        try (InputStream stream = context.getAssets().open("example-plan.json")) {
            List<Journal.Plan> plans = PlanFiles.decode(stream);
            if (plans.isEmpty()) throw new IllegalStateException("The bundled training plan is empty");
            return plans;
        } catch (IOException | JSONException error) {
            throw new IllegalStateException("Unable to load the bundled training plan", error);
        }
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE weights ADD COLUMN locked INTEGER NOT NULL DEFAULT 1");
            db.execSQL("ALTER TABLE check_ins ADD COLUMN duration_seconds INTEGER");
            db.execSQL("ALTER TABLE check_ins ADD COLUMN set_logs TEXT NOT NULL DEFAULT '[]'");
            db.execSQL("ALTER TABLE check_ins ADD COLUMN finished_at INTEGER NOT NULL DEFAULT 0");
            createActivityTables(db);
        }
        if (oldVersion < 5) removeLegacyStepData(db);
        if (oldVersion < 6) addWorkoutTiming(db);
        if (oldVersion < 7) addDirectionAndClock(db);
        if (oldVersion < 8) {
            addScheduleHistory(db);
            // Older calendars applied the last known rules back to first install.
            db.execSQL("UPDATE plans SET effective_from = ?", new Object[]{legacyStart().toString()});
        }
        if (oldVersion < 10) migrateWorkouts(db);
    }

    // Column order in older SQLite files varies by upgrade path. Copy by name, inside the helper transaction.
    private static void migrateWorkouts(SQLiteDatabase db) {
        db.execSQL("DROP TABLE IF EXISTS exercise_history");
        db.execSQL("ALTER TABLE check_ins RENAME TO old_checks");
        db.execSQL("ALTER TABLE workout_drafts RENAME TO old_drafts");
        createWorkoutTables(db);
        String copy = "SELECT lower(hex(randomblob(16))), CASE WHEN plan_id < 0 THEN 'TEMPORARY' ELSE 'FIXED' END, "
                + "day,plan_id,name,days,minutes,exercises,set_logs,";
        db.execSQL("INSERT INTO check_ins " + copy + "duration_seconds,finished_at FROM old_checks");
        db.execSQL("DROP TABLE old_checks");
        db.execSQL("INSERT INTO workout_drafts " + copy + "started_at,rest_seconds,rest_until,set_started_at,"
                + "active_exercise_index,clock_boot,clock_elapsed,clock_time FROM old_drafts");
        db.execSQL("DROP TABLE old_drafts");
        rebuildExerciseIndex(db);
    }

    private static void createWorkoutTables(SQLiteDatabase db) {
        String common = "(session_id TEXT PRIMARY KEY NOT NULL, source_type TEXT NOT NULL, "
                + "day TEXT NOT NULL, plan_id INTEGER NOT NULL, name TEXT NOT NULL, days INTEGER NOT NULL, "
                + "minutes INTEGER NOT NULL, exercises TEXT NOT NULL, set_logs TEXT NOT NULL DEFAULT '[]', ";
        db.execSQL("CREATE TABLE check_ins " + common + "duration_seconds INTEGER, finished_at INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX checks_day ON check_ins(day,plan_id,finished_at)");
        db.execSQL("CREATE INDEX checks_template ON check_ins(plan_id,day)");
        db.execSQL("CREATE TABLE workout_drafts " + common
                + "started_at INTEGER NOT NULL, rest_seconds INTEGER NOT NULL, rest_until INTEGER NOT NULL, "
                + "set_started_at INTEGER NOT NULL, active_exercise_index INTEGER NOT NULL, "
                + "clock_boot INTEGER NOT NULL DEFAULT 0, clock_elapsed INTEGER NOT NULL DEFAULT 0, "
                + "clock_time INTEGER NOT NULL, UNIQUE(day,plan_id))");
        db.execSQL("CREATE TABLE exercise_history (exercise TEXT NOT NULL, day TEXT NOT NULL, "
                + "finished_at INTEGER NOT NULL, session_id TEXT NOT NULL, "
                + "PRIMARY KEY(exercise, day, finished_at, session_id)) WITHOUT ROWID");
    }

    static void rebuildExerciseIndex(SQLiteDatabase db) {
        db.delete("exercise_history", null, null);
        try (Cursor rows = db.rawQuery("SELECT " + CHECK_IN_COLUMNS + ", finished_at FROM check_ins "
                + "WHERE set_logs != '[]'", null)) {
            while (rows.moveToNext()) {
                Journal.Session session = readCheckIn(rows);
                indexSets(db, session, session.sets, rows.getLong(10));
            }
        }
    }

    private static String exerciseKey(String name) {
        // Match Java's case-insensitive comparison, including non-ASCII names.
        StringBuilder key = new StringBuilder();
        for (int i = 0; i < name.length();) {
            int code = name.codePointAt(i);
            key.appendCodePoint(Character.toLowerCase(Character.toUpperCase(code)));
            i += Character.charCount(code);
        }
        return key.toString();
    }

    private static void indexSets(SQLiteDatabase db, Journal.Session session, List<Journal.SetLog> sets, long finished) {
        Set<String> names = new HashSet<>();
        for (Journal.SetLog set : sets) {
            String key = exerciseKey(session.plan.exercises.get(set.exerciseIndex).name);
            if (names.add(key)) {
                db.execSQL("INSERT INTO exercise_history VALUES (?, ?, ?, ?)",
                        new Object[]{key, session.date.toString(), finished, session.sessionId});
            }
        }
    }

    private LocalDate legacyStart() {
        LocalDate now = today.get();
        try {
            long time = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).firstInstallTime;
            LocalDate installed = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate();
            return time > 0 && installed.isBefore(now) ? installed : now;
        } catch (PackageManager.NameNotFoundException ignored) {
            return now;
        }
    }

    private static void addScheduleHistory(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE plans ADD COLUMN effective_from TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE TABLE plan_versions (plan_id INTEGER NOT NULL, name TEXT NOT NULL, "
                + "days INTEGER NOT NULL, minutes INTEGER NOT NULL, exercises TEXT NOT NULL, "
                + "effective_from TEXT NOT NULL, effective_until TEXT NOT NULL, "
                + "CHECK (effective_from < effective_until), PRIMARY KEY (plan_id, effective_from))");
        db.execSQL("CREATE INDEX plan_versions_until ON plan_versions(effective_until)");
    }

    private static void addDirectionAndClock(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE goal ADD COLUMN direction TEXT NOT NULL DEFAULT 'UNSET'");
        db.execSQL("ALTER TABLE workout_drafts ADD COLUMN clock_boot INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE workout_drafts ADD COLUMN clock_elapsed INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE workout_drafts ADD COLUMN clock_time INTEGER NOT NULL DEFAULT 0");
    }

    private static void addWorkoutTiming(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE workout_drafts ADD COLUMN set_started_at INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE workout_drafts ADD COLUMN active_exercise_index INTEGER NOT NULL DEFAULT 0");
        createTemporaryTables(db);
    }

    private static void createTemporaryTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE temporary_names (name TEXT PRIMARY KEY NOT NULL COLLATE NOCASE, last_used INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE temporary_workout_counter (next_id INTEGER NOT NULL)");
        db.execSQL("INSERT INTO temporary_workout_counter (next_id) VALUES (-1)");
    }

    private void removeLegacyStepData(SQLiteDatabase db) {
        db.execSQL("DROP TABLE IF EXISTS manual_steps");
        db.execSQL("DROP TABLE IF EXISTS wechat_steps");
        db.execSQL("DROP TABLE IF EXISTS device_steps");
        db.execSQL("DROP TABLE IF EXISTS device_step_checkpoint");
        // The old settings table only stored the step goal.
        db.execSQL("DROP TABLE IF EXISTS settings");
        context.deleteSharedPreferences("device_steps");
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        if (notifications != null) {
            notifications.deleteNotificationChannel("device_steps");
            notifications.deleteNotificationChannel("wechat_steps");
        }
    }

    private static void createActivityTables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE waist (day TEXT PRIMARY KEY NOT NULL, cm REAL NOT NULL)");
        db.execSQL("CREATE TABLE workout_drafts (day TEXT NOT NULL, plan_id INTEGER NOT NULL, "
                + "name TEXT NOT NULL, days INTEGER NOT NULL, minutes INTEGER NOT NULL, exercises TEXT NOT NULL, "
                + "started_at INTEGER NOT NULL, rest_seconds INTEGER NOT NULL, rest_until INTEGER NOT NULL, "
                + "set_logs TEXT NOT NULL, PRIMARY KEY (day, plan_id))");
    }

    List<Journal.Weight> weights(LocalDate first, LocalDate last) {
        return readWeights("WHERE day BETWEEN ? AND ? ORDER BY day", new String[]{first.toString(), last.toString()});
    }

    static final int PAGE_SIZE = 12;

    // Fetch one extra row to decide whether to offer the next page.
    List<Journal.Weight> weightPage(LocalDate before) {
        String filter = before == null ? "" : "WHERE day < ? ";
        return readWeights(filter + "ORDER BY day DESC LIMIT " + (PAGE_SIZE + 1),
                before == null ? null : new String[]{before.toString()});
    }

    private List<Journal.Weight> readWeights(String clause, String[] args) {
        List<Journal.Weight> records = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT day, kg, locked FROM weights " + clause, args)) {
            while (cursor.moveToNext()) {
                records.add(new Journal.Weight(LocalDate.parse(cursor.getString(0)), cursor.getDouble(1), cursor.getInt(2) != 0));
            }
        }
        return records;
    }

    Journal.Weight weight(LocalDate date) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT kg, locked FROM weights WHERE day = ?",
                new String[]{date.toString()})) {
            return cursor.moveToFirst() ? new Journal.Weight(date, cursor.getDouble(0), cursor.getInt(1) != 0) : null;
        }
    }

    void saveWeight(LocalDate date, double kg, boolean lock) {
        LocalDate today = LocalDate.now();
        if (date.isAfter(today)) throw new IllegalArgumentException("Future weight date");
        ContentValues values = new ContentValues();
        values.put("day", date.toString());
        values.put("kg", kg);
        values.put("locked", lock || date.equals(today) ? 1 : 0);
        getWritableDatabase().insertOrThrow("weights", null, values);
    }

    void updateWeight(LocalDate date, double kg) {
        if (date.isAfter(LocalDate.now())) throw new IllegalArgumentException("Future weight date");
        ContentValues values = new ContentValues();
        values.put("kg", kg);
        if (getWritableDatabase().update("weights", values, "day = ?", new String[]{date.toString()}) != 1) {
            throw new IllegalStateException("Weight is absent");
        }
    }

    void deleteWeight(LocalDate date) {
        if (!date.isBefore(LocalDate.now()) || getWritableDatabase().delete("weights", "day = ? AND locked = 0",
                new String[]{date.toString()}) != 1) {
            throw new IllegalStateException("Weight is locked or absent");
        }
    }

    List<Journal.Measurement> waistReadings(LocalDate first, LocalDate last) {
        List<Journal.Measurement> readings = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT day, cm FROM waist WHERE day BETWEEN ? AND ? ORDER BY day",
                new String[]{first.toString(), last.toString()})) {
            while (cursor.moveToNext()) readings.add(new Journal.Measurement(LocalDate.parse(cursor.getString(0)), cursor.getDouble(1)));
        }
        return readings;
    }

    Double waist(LocalDate date) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT cm FROM waist WHERE day = ?", new String[]{date.toString()})) {
            return cursor.moveToFirst() ? cursor.getDouble(0) : null;
        }
    }

    void saveWaist(LocalDate date, double cm) {
        ContentValues values = new ContentValues();
        values.put("day", date.toString());
        values.put("cm", cm);
        insertOrReplace("waist", values);
    }

    void deleteWaist(LocalDate date) {
        getWritableDatabase().delete("waist", "day = ?", new String[]{date.toString()});
    }

    Journal.Goal goal() {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT kg, direction FROM goal WHERE id = 1", null)) {
            return cursor.moveToFirst() ? new Journal.Goal(cursor.getDouble(0),
                    Journal.Direction.valueOf(cursor.getString(1))) : null;
        }
    }

    void saveGoal(Journal.Goal goal) {
        if (goal.direction == Journal.Direction.UNSET) throw new IllegalArgumentException("Missing goal direction");
        ContentValues values = new ContentValues();
        values.put("id", 1);
        values.put("kg", goal.kg);
        values.put("direction", goal.direction.name());
        insertOrReplace("goal", values);
    }

    void deleteGoal() {
        getWritableDatabase().delete("goal", "id = 1", null);
    }

    List<Journal.Plan> plans() {
        return readPlans("SELECT id, name, days, minutes, exercises, effective_from, NULL FROM plans WHERE days > 0 ORDER BY id", null);
    }

    List<Journal.Plan> cards() {
        return readPlans("SELECT id, name, days, minutes, exercises, effective_from, NULL FROM plans ORDER BY id", null);
    }

    java.util.Map<Long, LocalDate> lastTrained(LocalDate today) {
        java.util.Map<Long, LocalDate> result = new java.util.HashMap<>();
        try (Cursor rows = getReadableDatabase().rawQuery("SELECT id, (SELECT MAX(day) FROM check_ins "
                + "WHERE plan_id = plans.id AND day <= ?) FROM plans", new String[]{today.toString()})) {
            while (rows.moveToNext()) {
                if (!rows.isNull(1)) result.put(rows.getLong(0), LocalDate.parse(rows.getString(1)));
            }
        }
        return result;
    }

    List<Journal.Plan> schedule(LocalDate first, LocalDate last) {
        return readPlans("SELECT id, name, days, minutes, exercises, effective_from, NULL FROM plans WHERE days > 0 AND effective_from <= ? "
                + "UNION ALL SELECT plan_id, name, days, minutes, exercises, effective_from, effective_until "
                + "FROM plan_versions WHERE days > 0 AND effective_from <= ? AND effective_until > ?",
                new String[]{last.toString(), last.toString(), first.toString()});
    }

    private List<Journal.Plan> readPlans(String sql, String[] args) {
        List<Journal.Plan> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                Journal.Plan plan = readPlan(cursor, 0);
                result.add(new Journal.Plan(plan.id, plan.name, plan.days, plan.minutes, plan.exercises, false,
                        LocalDate.parse(cursor.getString(5)),
                        cursor.isNull(6) ? LocalDate.MAX : LocalDate.parse(cursor.getString(6))));
            }
        }
        return result;
    }

    private static void insertPlan(SQLiteDatabase db, ContentValues values, LocalDate start) {
        ContentValues row = new ContentValues(values);
        row.put("effective_from", start.toString());
        db.insertOrThrow("plans", null, row);
    }

    // The open version lives in plans. Archive only whole days, coalescing edits on the same day.
    private static void archivePlan(SQLiteDatabase db, long id, LocalDate end) {
        db.execSQL("INSERT INTO plan_versions (plan_id, name, days, minutes, exercises, effective_from, effective_until) "
                + "SELECT id, name, days, minutes, exercises, effective_from, ? FROM plans WHERE id = ? AND effective_from < ?",
                new Object[]{end.toString(), id, end.toString()});
    }

    void savePlan(Journal.Plan plan) {
        SQLiteDatabase db = getWritableDatabase();
        LocalDate start = today.get();
        ContentValues values = planValues(plan);
        if (plan.id == 0) {
            insertPlan(db, values, start);
            return;
        }
        db.beginTransaction();
        try {
            archivePlan(db, plan.id, start);
            values.put("effective_from", start.toString());
            if (db.update("plans", values, "id = ? AND effective_from <= ?",
                    new String[]{Long.toString(plan.id), start.toString()}) != 1) {
                throw new IllegalStateException("Plan absent or device date precedes its current version");
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    int importPlans(List<Journal.Plan> imported) {
        SQLiteDatabase db = getWritableDatabase();
        LocalDate start = today.get();
        db.beginTransaction();
        try {
            Set<ContentValues> existing = new HashSet<>();
            for (Journal.Plan plan : plans()) existing.add(planValues(plan));
            int added = 0;
            for (Journal.Plan plan : imported) {
                ContentValues values = planValues(plan);
                if (existing.add(values)) {
                    insertPlan(db, values, start);
                    added++;
                }
            }
            db.setTransactionSuccessful();
            return added;
        } finally {
            db.endTransaction();
        }
    }

    void resetPlans() {
        LocalDate start = today.get();
        List<ContentValues> missing = new ArrayList<>();
        for (Journal.Plan plan : defaultPlans()) missing.add(planValues(plan));

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // Keep unchanged plans linked to their existing check-ins and drafts.
            for (Journal.Plan plan : plans()) {
                if (!missing.remove(planValues(plan))) {
                    removePlan(db, plan.id, start);
                }
            }
            for (ContentValues values : missing) insertPlan(db, values, start);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void removePlan(SQLiteDatabase db, long id, LocalDate end) {
        archivePlan(db, id, end);
        if (db.delete("plans", "id = ? AND effective_from <= ?", new String[]{Long.toString(id), end.toString()}) != 1) {
            throw new IllegalStateException("Plan absent or device date precedes its current version");
        }
    }

    void deletePlan(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            removePlan(db, id, today.get());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    List<Journal.Session> checkIns(LocalDate start, LocalDate end) {
        List<Journal.Session> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT " + CHECK_IN_COLUMNS + " FROM check_ins WHERE day BETWEEN ? AND ? ORDER BY day, plan_id, finished_at, rowid",
                new String[]{start.toString(), end.toString()})) {
            while (cursor.moveToNext()) {
                result.add(readCheckIn(cursor));
            }
        }
        return result;
    }

    void checkIn(Journal.Session session, Long seconds) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (hasDraft(session.date, session.plan.id)) throw new IllegalStateException("Workout already in progress");
            ensureAvailable(db, session);
            insertCheckIn(db, session, seconds, session.sets);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void insertCheckIn(SQLiteDatabase db, Journal.Session session, Long seconds, List<Journal.SetLog> sets) {
        if (session.sessionId == null) {
            session = new Journal.Session(session.date, session.plan, true, seconds, sets, Journal.newSessionId(), session.source);
        }
        ContentValues values = planValues(session.plan);
        values.put("session_id", session.sessionId);
        values.put("source_type", session.source.name());
        values.put("day", session.date.toString());
        values.put("plan_id", session.plan.id);
        values.put("duration_seconds", seconds);
        values.put("set_logs", encodeSets(sets));
        long finished = System.currentTimeMillis();
        values.put("finished_at", finished);
        db.insertOrThrow("check_ins", null, values);
        indexSets(db, session, sets, finished);
    }

    Journal.WorkoutDraft draft(LocalDate date, long planId) {
        return draft(date, planId, null);
    }

    Journal.WorkoutDraft draft(LocalDate date, long planId, String expectedId) {
        Journal.WorkoutDraft saved;
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT " + DRAFT_COLUMNS + " FROM workout_drafts WHERE day = ? AND plan_id = ?", workoutKey(date, planId))) {
            if (!cursor.moveToFirst()) return null;
            saved = readDraft(cursor);
            if (expectedId != null && !expectedId.equals(saved.sessionId)) return null;
        }
        Journal.WorkoutDraft resumed = saved.resume(bootCount(), SystemClock.elapsedRealtime(), System.currentTimeMillis());
        if (resumed != saved) checkpoint(resumed);
        return resumed;
    }

    List<Journal.WorkoutDraft> drafts() {
        return drafts(null, null);
    }

    List<Journal.WorkoutDraft> drafts(LocalDate first, LocalDate last) {
        String filter = first == null ? "" : " WHERE day BETWEEN ? AND ?";
        String[] args = first == null ? null : new String[]{first.toString(), last.toString()};
        List<Journal.WorkoutDraft> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT " + DRAFT_COLUMNS + " FROM workout_drafts" + filter + " ORDER BY started_at DESC", args)) {
            while (cursor.moveToNext()) result.add(readDraft(cursor));
        }
        return result;
    }

    private boolean hasDraft(LocalDate date, long planId) {
        try (Cursor cursor = getReadableDatabase().rawQuery("SELECT 1 FROM workout_drafts WHERE day = ? AND plan_id = ?",
                workoutKey(date, planId))) {
            return cursor.moveToFirst();
        }
    }

    private static void ensureAvailable(SQLiteDatabase db, Journal.Session session) {
        if (session.source != Journal.Source.FIXED) return;
        try (Cursor existing = db.rawQuery("SELECT 1 FROM check_ins WHERE day = ? AND plan_id = ? LIMIT 1",
                workoutKey(session.date, session.plan.id))) {
            if (existing.moveToFirst()) throw new IllegalStateException("Workout completed");
        }
    }

    Journal.WorkoutDraft startWorkout(Journal.Session session) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ensureAvailable(db, session);
            Journal.WorkoutDraft active = draft(session.date, session.plan.id);
            if (active == null) active = insertDraft(db, session);
            db.setTransactionSuccessful();
            return active;
        } finally {
            db.endTransaction();
        }
    }

    long startTemporaryWorkout(LocalDate date, String input) {
        return startTemporaryDraft(date, input).plan.id;
    }

    Journal.WorkoutDraft startTemporaryDraft(LocalDate date, String input) {
        String name = input.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Training name is empty");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            // Weekly plans use positive IDs. Each temporary workout gets its own negative ID.
            long id;
            try (Cursor cursor = db.rawQuery("SELECT next_id FROM temporary_workout_counter", null)) {
                if (!cursor.moveToFirst()) throw new IllegalStateException("Missing temporary workout counter");
                id = cursor.getLong(0);
            }
            db.execSQL("UPDATE temporary_workout_counter SET next_id = next_id - 1");
            Journal.Plan plan = new Journal.Plan(id, name, 0, 0,
                    Collections.singletonList(new Journal.Exercise(name, 1)), true);
            Journal.WorkoutDraft active = insertDraft(db, new Journal.Session(date, plan, false));
            db.setTransactionSuccessful();
            return active;
        } finally {
            db.endTransaction();
        }
    }

    long bootCount() {
        try {
            int count = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            return count >= 0 ? count : PROCESS_BOOT;
        } catch (SecurityException unavailable) {
            return PROCESS_BOOT;
        }
    }

    private Journal.WorkoutDraft insertDraft(SQLiteDatabase db, Journal.Session session) {
        WorkoutClock clock = new WorkoutClock(bootCount(), SystemClock.elapsedRealtime(), System.currentTimeMillis());
        Journal.WorkoutDraft draft = Journal.WorkoutDraft.start(session, clock);
        db.insertOrThrow("workout_drafts", null, draftValues(draft));
        return draft;
    }

    void checkpoint(Journal.WorkoutDraft draft) {
        // On pause the draft may already have been finished or discarded. Never recreate it.
        ContentValues values = new ContentValues();
        putClock(values, draft.clock);
        getWritableDatabase().update("workout_drafts", values, "session_id = ?", new String[]{draft.sessionId});
    }

    private static void putClock(ContentValues values, WorkoutClock clock) {
        WorkoutClock saved = clock.checkpoint(SystemClock.elapsedRealtime());
        values.put("clock_boot", saved.boot);
        values.put("clock_elapsed", saved.elapsed);
        values.put("clock_time", saved.time);
    }

    List<String> temporaryNames() {
        List<String> names = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT name FROM temporary_names ORDER BY last_used DESC, name", null)) {
            while (cursor.moveToNext()) names.add(cursor.getString(0));
        }
        return names;
    }

    void renameTemporaryName(String oldName, String input) {
        String name = input.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Training name is empty");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long lastUsed;
            try (Cursor cursor = db.rawQuery("SELECT MAX(last_used) FROM temporary_names WHERE name IN (?, ?)",
                    new String[]{oldName, name})) {
                cursor.moveToFirst();
                lastUsed = cursor.getLong(0);
            }
            if (db.delete("temporary_names", "name = ?", new String[]{oldName}) == 1) {
                saveTemporaryName(db, name, lastUsed);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void deleteTemporaryName(String name) {
        getWritableDatabase().delete("temporary_names", "name = ?", new String[]{name});
    }

    private void saveTemporaryName(SQLiteDatabase db, String name, long lastUsed) {
        ContentValues values = new ContentValues();
        values.put("name", name);
        values.put("last_used", lastUsed);
        if (db.replaceOrThrow("temporary_names", null, values) == -1) {
            throw new IllegalStateException("Training name could not be saved");
        }
    }

    void saveDraft(Journal.WorkoutDraft draft) {
        int updated = getWritableDatabase().update("workout_drafts", draftValues(draft),
                "session_id = ?", new String[]{draft.sessionId});
        if (updated != 1) throw new IllegalStateException("Workout no longer in progress");
    }

    void discardDraft(Journal.WorkoutDraft draft) {
        if (getWritableDatabase().delete("workout_drafts", "session_id = ?", new String[]{draft.sessionId}) != 1)
            throw new IllegalStateException("Workout no longer in progress");
    }

    void finishWorkout(Journal.WorkoutDraft draft, long seconds) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            discardDraft(draft);
            insertCheckIn(db, new Journal.Session(draft.date, draft.plan, true, seconds, draft.sets,
                    draft.sessionId, draft.source), seconds, draft.sets);
            if (draft.plan.temporary) saveTemporaryName(db, draft.plan.name, System.currentTimeMillis());
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    List<Journal.SetLog> previousSets(String exercise, LocalDate date) {
        List<Journal.SetLog> result = new ArrayList<>();
        String key = exerciseKey(exercise);
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT c." + CHECK_IN_COLUMNS.replace(", ", ", c.") + " FROM exercise_history AS h "
                        + "CROSS JOIN check_ins AS c ON c.session_id = h.session_id "
                        + "WHERE h.exercise = ? AND h.day <= ? "
                        + "ORDER BY h.day DESC, h.finished_at DESC, c.rowid DESC LIMIT 1",
                new String[]{key, date.toString()})) {
            if (cursor.moveToFirst()) {
                Journal.Session session = readCheckIn(cursor);
                for (Journal.SetLog set : session.sets) {
                    if (exerciseKey(session.plan.exercises.get(set.exerciseIndex).name).equals(key)) result.add(set);
                }
            }
        }
        return result;
    }

    private static String[] workoutKey(LocalDate date, long planId) {
        return new String[]{date.toString(), Long.toString(planId)};
    }

    private static Journal.Session readCheckIn(Cursor cursor) {
        return new Journal.Session(LocalDate.parse(cursor.getString(0)), readPlan(cursor, 1), true,
                cursor.isNull(6) ? null : cursor.getLong(6), decodeSets(cursor.getString(7)),
                cursor.getString(8), Journal.Source.valueOf(cursor.getString(9)));
    }

    private static Journal.WorkoutDraft readDraft(Cursor cursor) {
        return new Journal.WorkoutDraft(LocalDate.parse(cursor.getString(0)), readPlan(cursor, 1), cursor.getLong(6),
                cursor.getInt(7), cursor.getLong(8), decodeSets(cursor.getString(9)), cursor.getLong(10), cursor.getInt(11),
                new WorkoutClock(cursor.getLong(12), cursor.getLong(13), cursor.getLong(14)),
                cursor.getString(15), Journal.Source.valueOf(cursor.getString(16)));
    }

    private static ContentValues draftValues(Journal.WorkoutDraft draft) {
        ContentValues values = planValues(draft.plan);
        values.put("session_id", draft.sessionId);
        values.put("source_type", draft.source.name());
        values.put("day", draft.date.toString());
        values.put("plan_id", draft.plan.id);
        values.put("started_at", draft.startedAt);
        values.put("rest_seconds", draft.restSeconds);
        values.put("rest_until", draft.restUntil);
        values.put("set_logs", encodeSets(draft.sets));
        values.put("set_started_at", draft.setStartedAt);
        values.put("active_exercise_index", draft.activeExerciseIndex);
        putClock(values, draft.clock);
        return values;
    }

    private static String encodeSets(List<Journal.SetLog> sets) {
        JSONArray encoded = new JSONArray();
        try {
            for (Journal.SetLog set : sets) {
                encoded.put(new JSONArray().put(set.exerciseIndex).put(set.reps).put(set.loadKg).put(set.durationSeconds));
            }
            return encoded.toString();
        } catch (RuntimeException error) {
            throw new IllegalStateException("Invalid set log", error);
        }
    }

    private static List<Journal.SetLog> decodeSets(String encoded) {
        List<Journal.SetLog> sets = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(encoded);
            for (int i = 0; i < array.length(); i++) {
                JSONArray set = array.getJSONArray(i);
                sets.add(new Journal.SetLog(set.getInt(0), set.isNull(1) ? null : set.getInt(1),
                        set.isNull(2) ? null : set.getDouble(2), set.isNull(3) ? null : set.getLong(3)));
            }
            return sets;
        } catch (JSONException error) {
            throw new IllegalStateException("Invalid set log", error);
        }
    }

    private void insertOrReplace(String table, ContentValues values) {
        long row = getWritableDatabase().insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_REPLACE);
        if (row == -1) throw new IllegalStateException("Journal entry could not be saved");
    }

    private static Journal.Plan readPlan(Cursor cursor, int index) {
        List<Journal.Exercise> exercises = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(cursor.getString(index + 4));
            for (int i = 0; i < array.length(); i++) {
                JSONObject entry = array.getJSONObject(i);
                exercises.add(new Journal.Exercise(entry.getString("name"), entry.getInt("sets")));
            }
        } catch (JSONException error) {
            throw new IllegalStateException("Invalid exercise data in journal", error);
        }
        long id = cursor.getLong(index);
        return new Journal.Plan(id, cursor.getString(index + 1),
                cursor.getInt(index + 2), cursor.getInt(index + 3), exercises, id < 0);
    }

    private static ContentValues planValues(Journal.Plan plan) {
        ContentValues values = new ContentValues();
        values.put("name", plan.name);
        values.put("days", plan.days);
        values.put("minutes", plan.minutes);
        try {
            values.put("exercises", encodeExercises(plan.exercises).toString());
        } catch (JSONException error) {
            throw new IllegalStateException("Invalid exercise", error);
        }
        return values;
    }

    static JSONArray encodeExercises(List<Journal.Exercise> exercises) throws JSONException {
        JSONArray array = new JSONArray();
        for (Journal.Exercise exercise : exercises) {
            array.put(new JSONObject().put("name", exercise.name).put("sets", exercise.sets));
        }
        return array;
    }
}
