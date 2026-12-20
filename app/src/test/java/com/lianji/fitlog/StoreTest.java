package com.lianji.fitlog;

import android.content.Context;
import android.database.DatabaseUtils;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.SystemClock;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 28, 35})
public class StoreTest {
    private Context context;
    private Store store;
    private File journal;
    private LocalDate day = LocalDate.of(2024, 1, 6); // Saturday

    @Before public void open() {
        context = RuntimeEnvironment.getApplication();
        journal = new File(context.getNoBackupFilesDir(), "journal.db");
        store = new Store(context, () -> day);
    }

    @After public void close() {
        store.close();
        SQLiteDatabase.deleteDatabase(journal);
    }

    @Test public void boundedMeasurementsAndKeysetPages() {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < 1095; i++) {
                Object[] values = {day.minusDays(i).toString()};
                db.execSQL("INSERT INTO weights(day,kg) VALUES(?,72)", values);
                db.execSQL("INSERT INTO waist(day,cm) VALUES(?,80)", values);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        assertEquals(30, new Readings(store, day).recent.size());
        assertEquals(30, store.waistReadings(day.minusDays(29), day).size());
        assertEquals(14, new Review.Data(store, day, day.minusMonths(2)).weights.size());
        LocalDate cursor = null;
        int count = 0;
        do {
            List<Journal.Weight> rows = store.weightPage(cursor);
            assertTrue(rows.size() <= Store.PAGE_SIZE + 1);
            for (int i = 0; i < Math.min(Store.PAGE_SIZE, rows.size()); i++) {
                assertEquals(day.minusDays(count++), rows.get(i).date);
            }
            if (rows.size() <= Store.PAGE_SIZE) break;
            cursor = rows.get(Store.PAGE_SIZE - 1).date;
        } while (true);
        assertEquals(1095, count);
    }

    @Test public void indexedSetsRespectDateCaseAndRestore() throws Exception {
        long id = store.startTemporaryWorkout(day, "Row划船");
        Journal.WorkoutDraft draft = store.draft(day, id);
        store.finishWorkout(draft.completeSet(7, 30.0, SystemClock.elapsedRealtime()), 50);
        File file = export();
        assertTrue(store.previousSets("row划船", day.minusDays(1)).isEmpty());
        assertEquals(7, store.previousSets("ROW划船", day).get(0).reps.intValue());
        LocalDate next = day.plusDays(1);
        long newer = store.startTemporaryWorkout(next, "row划船");
        store.finishWorkout(store.draft(next, newer).completeSet(9, null, SystemClock.elapsedRealtime()), 60);
        assertEquals(9, store.previousSets("Row划船", next).get(0).reps.intValue());
        try (JournalBackup backup = JournalBackup.read(context, file)) {
            backup.restore(store);
        }
        assertEquals(7, store.previousSets("Row划船", next).get(0).reps.intValue());
        assertEquals(1, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "exercise_history"));
    }

    @Test public void missingExerciseSkipsUnrelatedLogs() {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 1; i <= 1000; i++) {
                Journal.Plan plan = new Journal.Plan(i, "训练", 127, 30,
                        Collections.singletonList(new Journal.Exercise("跑步", 1)));
                store.checkIn(new Journal.Session(day, plan, true, 30L,
                        Collections.singletonList(new Journal.SetLog(0, 1, null))), 30L);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        assertEquals(1000, DatabaseUtils.queryNumEntries(db, "exercise_history"));
        // A scan that decodes even one unrelated log will throw.
        db.execSQL("UPDATE check_ins SET set_logs = 'invalid'");
        assertTrue(store.previousSets("卧推", day).isEmpty());
    }

    @Test public void newInstallLoadsBundledPlans() {
        assertEquals(4, store.plans().size());
        assertEquals(2, week(day).sessions.size());
        assertTrue(week(day.minusWeeks(1)).sessions.isEmpty());
    }

    private Journal.Week week(LocalDate date) {
        LocalDate monday = date.minusDays(date.getDayOfWeek().getValue() - 1);
        return new Journal.Week(date, store.schedule(monday, monday.plusDays(6)),
                store.checkIns(monday, monday.plusDays(6)), store.drafts());
    }

    private static Journal.Plan plan(long id, String title, int mask) {
        return new Journal.Plan(id, title, mask, 30,
                Collections.singletonList(new Journal.Exercise("深蹲", 3)));
    }

    @Test public void editsImportsDeletesAndResetKeepPastWeeksAndSnapshots() {
        for (Journal.Plan p : store.plans()) store.deletePlan(p.id);
        day = day.plusDays(2);
        LocalDate monday = day;
        store.savePlan(plan(0, "胸", 1));
        long id = store.plans().get(0).id;
        store.checkIn(week(day).on(day).get(0), null);
        day = day.plusWeeks(1);
        store.importPlans(Arrays.asList(plan(0, "跑步", 1), plan(0, "跑步", 1)));
        assertEquals(1, week(monday).sessions.size());
        assertEquals(1, week(monday).completed());
        store.savePlan(plan(id, "背", 2));
        store.savePlan(plan(id, "腿", 4));
        assertEquals(1, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "plan_versions"));
        LocalDate wed = day.plusDays(2);
        day = day.plusWeeks(1);
        store.deletePlan(id);
        store.resetPlans();
        assertEquals(1, week(monday).sessions.size());
        assertEquals("胸", week(monday).on(monday).get(0).plan.name);
        assertEquals(2, week(wed).sessions.size());
        assertEquals(0, week(wed).completed());
        assertEquals("腿", week(wed).on(wed).get(0).plan.name);
        store.checkIn(week(wed).on(wed).get(0), 360L);
        assertEquals(1, week(wed).completed());
        assertEquals(4, store.plans().size());
    }

    @Test public void deletedPlanKeepsItsDraftAndCannotBeReused() {
        Journal.Session session = week(day).on(day).get(0);
        store.startWorkout(session);
        store.deletePlan(session.plan.id);
        assertNotNull(store.draft(day, session.plan.id));
        assertEquals(1, week(day).sessions.size());
        store.finishWorkout(store.draft(day, session.plan.id), 100);
        assertEquals(1, week(day).completed());
    }

    @Test public void flexibleRepeatAndStaleDraftAreIsolated() {
        Journal.Session fixed = week(day).on(day).get(0);
        Journal.Session card = Journal.Session.card(day, fixed.plan);
        store.startWorkout(card);
        Journal.WorkoutDraft first = store.draft(day, card.plan.id);
        store.startWorkout(fixed);
        assertEquals(first.sessionId, store.draft(day, card.plan.id).sessionId);
        store.finishWorkout(first.completeSet(8, 20.0, SystemClock.elapsedRealtime()), 100);
        assertThrows(IllegalStateException.class, () -> store.checkIn(fixed, null));
        store.startWorkout(card);
        assertThrows(IllegalStateException.class, () -> store.saveDraft(first));
        assertThrows(IllegalStateException.class, () -> store.finishWorkout(first, 100));
        store.checkpoint(first);
        Journal.WorkoutDraft second = store.draft(day, card.plan.id);
        assertNotEquals(first.sessionId, second.sessionId);
        assertNull(store.draft(day, card.plan.id, first.sessionId));
        assertEquals(second.sessionId, store.draft(day, card.plan.id, second.sessionId).sessionId);
        store.finishWorkout(second.completeSet(9, 25.0, SystemClock.elapsedRealtime()), 120);
        assertEquals(9, store.previousSets(card.plan.exercises.get(0).name, day).get(0).reps.intValue());
        store.checkIn(card, null);
        List<Journal.Session> checks = store.checkIns(day, day);
        assertEquals(3, checks.size());
        assertEquals(first.sessionId, checks.get(0).sessionId);
        assertEquals(Journal.Source.FLEXIBLE, checks.get(0).source);
        assertEquals(1, week(day).completed());
        assertEquals(1, week(day).on(day).size());
        assertFalse(week(day).on(day.plusDays(1)).get(0).done);
        TrainingStats.Period totals = new TrainingStats(day, checks).recent;
        assertEquals(1, totals.days.size());
        assertEquals(3, totals.sessions);
        assertEquals(220, totals.seconds);
        assertEquals(2, totals.total.sets);
    }

    @Test public void independentCardSurvivesResetWithoutCreatingSchedule() {
        Journal.Plan fixed = store.plans().get(3);
        store.savePlan(plan(0, fixed.name, 0));
        Journal.Plan free = store.cards().get(4);
        store.checkIn(Journal.Session.card(day, free), null);
        assertEquals(0, week(day).completed());
        store.resetPlans();
        assertEquals(4, store.plans().size());
        assertEquals(5, store.cards().size());
        store.savePlan(plan(free.id, "改名", 0));
        assertEquals(day, store.lastTrained(day).get(free.id));
        assertEquals(fixed.name, store.checkIns(day, day).get(0).plan.name);
        store.startWorkout(Journal.Session.card(day, free));
        store.deletePlan(free.id);
        LocalDate start = day;
        day = day.plusDays(1);
        store.finishWorkout(store.draft(start, free.id), 60);
        assertEquals(2, store.checkIns(start, start).size());
        assertTrue(store.checkIns(day, day).isEmpty());
        assertEquals(0, week(day).completed());
    }

    @Test public void detachPreservesHistoryButDoesNotShareIndependentCards() throws Exception {
        Journal.Plan linked = store.plans().get(3);
        LocalDate before = day;
        day = day.plusDays(1);
        store.savePlan(new Journal.Plan(linked.id, linked.name, 0, linked.minutes, linked.exercises));
        assertEquals(3, store.plans().size());
        assertEquals(4, store.cards().size());
        assertEquals(3, PlanFiles.decode(new java.io.ByteArrayInputStream(PlanFiles.encode(store.plans()))).size());
        assertEquals(1, week(before).on(before).size());
        assertTrue(week(day).on(day).isEmpty());
        store.checkIn(Journal.Session.card(day, store.cards().get(3)), null);
        assertEquals(0, week(day).completed());
        store.savePlan(plan(linked.id, "改名后的卡片", 0));
        store.resetPlans();
        assertEquals(5, store.cards().size());
        assertEquals(4, store.plans().size());
        try (JournalBackup backup = JournalBackup.read(context, export())) {
            backup.restore(store);
        }
        assertEquals(1, week(before).on(before).size());
        assertEquals(day, store.lastTrained(day).get(linked.id));
    }

    private File export() throws IOException {
        File file = File.createTempFile("test", ".lysb", context.getCacheDir());
        try (FileOutputStream out = new FileOutputStream(file)) {
            JournalBackup.write(store, out);
        }
        return file;
    }

    @Test public void completeBackupRoundTripWithHistorySetsClocksAndBothIdCounters() throws Exception {
        LocalDate first = day;
        store.saveWeight(day, 61.25, true);
        store.saveWaist(day, 78.4);
        store.saveGoal(new Journal.Goal(65, Journal.Direction.GAIN));
        Journal.Plan scheduled = week(day).on(day).get(0).plan;
        store.checkIn(week(day).on(day).get(0), null);
        long temp = store.startTemporaryWorkout(day, "深蹲");
        Journal.WorkoutDraft finished = store.draft(day, temp).completeSet(12, 25.5, SystemClock.elapsedRealtime());
        store.finishWorkout(finished, 90);
        long pending = store.startTemporaryWorkout(day, "划船");
        Journal.WorkoutDraft active = store.draft(day, pending);
        store.saveDraft(active.completeSet(null, null, SystemClock.elapsedRealtime()));
        day = day.plusDays(1);
        store.startWorkout(week(day).on(day).get(0));
        store.savePlan(plan(scheduled.id, "新安排", 1));
        store.savePlan(plan(0, "删除", 1));
        long removed = store.plans().get(4).id;
        store.deletePlan(removed);
        File file = export();
        store.resetPlans();
        store.deleteGoal();
        store.updateWeight(first, 80);
        store.deleteWaist(first);
        store.deleteTemporaryName("深蹲");
        store.discardDraft(active);
        try (JournalBackup backup = JournalBackup.read(context, file)) {
            assertEquals(2, backup.count("check_ins"));
            assertEquals(2, backup.count("workout_drafts"));
            assertEquals(80, store.weight(first).value, 0);
            backup.restore(store);
        }
        store.close();
        assertEquals(61.25, store.weight(first).value, 0);
        assertTrue(store.weight(first).locked);
        assertEquals(78.4, store.waist(first), 0);
        assertEquals(65, store.goal().kg, 0);
        assertEquals(Journal.Direction.GAIN, store.goal().direction);
        assertEquals(Collections.singletonList("深蹲"), store.temporaryNames());
        assertEquals("新安排", store.plans().get(3).name);
        assertEquals(1, store.schedule(first, first).stream()
                .filter(p -> p.id == scheduled.id && p.repeatsOn(first)).count());
        List<Journal.Session> checks = store.checkIns(first, day);
        assertNull(checks.get(1).durationSeconds);
        assertEquals(Long.valueOf(90), checks.get(0).durationSeconds);
        Journal.SetLog set = checks.get(0).sets.get(0);
        assertEquals(Integer.valueOf(12), set.reps);
        assertEquals(25.5, set.loadKg, 0);
        assertNotNull(set.durationSeconds);
        assertTrue(store.draft(day, scheduled.id).setRunning());
        Journal.WorkoutDraft resumed = store.draft(first, pending);
        assertEquals(1, resumed.sets.size());
        assertTrue(resumed.restRemainingSeconds(SystemClock.elapsedRealtime()) > 0);
        assertEquals(store.bootCount(), resumed.clock.boot);
        assertEquals(pending - 1, store.startTemporaryWorkout(day, "下一次"));
        store.savePlan(plan(0, "新计划", 1));
        assertEquals(removed + 1, store.plans().get(4).id);
    }

    @Test public void rejectsDamageTruncationTrailingBytesAndUnknownVersionBeforeRestore() throws Exception {
        store.saveWeight(day, 66, true);
        File source = export();
        byte[] original = Files.readAllBytes(source.toPath());
        for (int length : new int[]{original.length - 1, original.length + 1, 0}) {
            Files.write(source.toPath(), Arrays.copyOf(original, length));
            assertThrows(IOException.class, () -> JournalBackup.read(context, source));
        }
        original[original.length - 1] ^= 1;
        Files.write(source.toPath(), original);
        assertThrows(IOException.class, () -> JournalBackup.read(context, source));
        original[7] = 3;
        Files.write(source.toPath(), original);
        assertThrows(JournalBackup.UnsupportedVersion.class, () -> JournalBackup.read(context, source));
        assertEquals(66, store.weight(day).value, 0);
    }

    @Test public void rejectsInvalidDomainDataWithCorrectChecksum() throws Exception {
        store.saveGoal(new Journal.Goal(70, Journal.Direction.LOSS));
        File source = export();
        byte[] bytes = Files.readAllBytes(source.toPath());
        int end = bytes.length - 32;
        // First record after the header and two empty tables is the goal.
        bytes[24 + 3 * 4 + 2 * 8 + 4] = 'X';
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(bytes, end));
        System.arraycopy(digest, 0, bytes, end, digest.length);
        Files.write(source.toPath(), bytes);
        assertThrows(IOException.class, () -> JournalBackup.read(context, source));
        assertEquals(Journal.Direction.LOSS, store.goal().direction);
    }

    @Test public void failedRestoreRollsBackAllTables() throws Exception {
        store.saveWeight(day, 70, true);
        File source = export();
        store.updateWeight(day, 81);
        store.saveWaist(day, 88);
        store.saveGoal(new Journal.Goal(72, Journal.Direction.LOSS));
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER injected_failure BEFORE INSERT ON temporary_workout_counter "
                + "BEGIN SELECT RAISE(ABORT,'test'); END");
        try (JournalBackup backup = JournalBackup.read(context, source)) {
            assertThrows(SQLiteException.class, () -> backup.restore(store));
        }
        assertEquals(81, store.weight(day).value, 0);
        assertEquals(88, store.waist(day), 0);
        assertEquals(72, store.goal().kg, 0);
        assertEquals(4, store.plans().size());
        assertEquals(1, DatabaseUtils.queryNumEntries(db, "temporary_workout_counter"));
    }

    @Test public void failedV9MigrationLeavesOriginalTablesAndCanRetry() {
        store.getWritableDatabase();
        store.close();
        SQLiteDatabase.deleteDatabase(journal);
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(journal, null)) {
            legacySchema(db, 9);
            db.setVersion(9);
            // Force the migration to fail after both renames and dropping the old index.
            db.execSQL("CREATE INDEX checks_day ON weights(day)");
        }
        assertThrows(SQLiteException.class, () -> store.getWritableDatabase());
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(journal, null)) {
            assertEquals(9, db.getVersion());
            assertEquals(1, DatabaseUtils.queryNumEntries(db, "check_ins"));
            assertEquals(1, DatabaseUtils.queryNumEntries(db, "exercise_history"));
            assertEquals(1, DatabaseUtils.queryNumEntries(db, "workout_drafts"));
            db.execSQL("DROP INDEX checks_day");
        }
        assertEquals(10, store.getWritableDatabase().getVersion());
        assertEquals(12, store.previousSets("划船", day).get(0).reps.intValue());
        assertTrue(store.drafts().get(0).setRunning());
    }

    @Test public void migrateFrom180() throws Exception { checkUpgrade(9); }
    @Test public void migrateFirstSchema() throws Exception { checkUpgrade(1); }
    @Test public void migrateStepTrackingSchema() throws Exception { checkUpgrade(2); }
    @Test public void migrateBeforeTemporaryWorkouts() throws Exception { checkUpgrade(5); }
    @Test public void migrateBeforeClockAndDirection() throws Exception { checkUpgrade(6); }
    @Test public void migrateFrom160() throws Exception { checkUpgrade(8); }
    @Test public void migrateFrom152() throws Exception { checkUpgrade(7); }

    private void checkUpgrade(int version) throws Exception {
        Map<String, String> expected = schema(store.getWritableDatabase());
        store.close();
        SQLiteDatabase.deleteDatabase(journal);
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(journal, null)) {
            legacySchema(db, version);
            db.setVersion(version);
        }
        // Exercise the production SQLiteOpenHelper upgrade path and reopen the migrated file.
        SQLiteDatabase db = store.getWritableDatabase();
        assertEquals(10, db.getVersion());
        assertEquals(expected, schema(db));
        assertEquals("ok", DatabaseUtils.stringForQuery(db, "PRAGMA integrity_check", null));
        store.close();
        assertTrue(store.weight(day).locked);
        assertEquals(69.4, store.weight(day).value, 0);
        assertEquals(65, store.goal().kg, 0);
        assertEquals(version < 7 ? Journal.Direction.UNSET : Journal.Direction.LOSS, store.goal().direction);
        assertEquals(17, store.plans().get(0).id);
        assertTrue(store.schedule(day, day).get(0).repeatsOn(day));
        Journal.Session session = store.checkIns(day, day).get(0);
        assertEquals("旧计划", session.plan.name);
        if (version == 1) {
            assertNull(session.durationSeconds);
            assertTrue(store.drafts().isEmpty());
        } else {
            assertEquals(76.25, store.waist(day), 0);
            assertEquals(12, store.previousSets("划船", day).get(0).reps.intValue());
            assertEquals(12, session.sets.get(0).reps.intValue());
            assertEquals(25.0, session.sets.get(0).loadKg, 0);
            assertNull(session.sets.get(0).durationSeconds);
            Journal.WorkoutDraft draft = store.drafts().get(0);
            assertEquals(version >= 6 ? -1 : 17, draft.plan.id);
            assertEquals(10000, draft.startedAt);
            assertEquals(version >= 6 ? 12000 : 0, draft.setStartedAt);
            assertEquals(version >= 7 ? 18000 : 0, draft.clock.time);
        }
        File file = export();
        try (JournalBackup backup = JournalBackup.read(context, file)) {
            backup.restore(store);
        }
        assertEquals(1, store.checkIns(day, day).size());
        assertEquals(version >= 6 ? -2 : -1, store.startTemporaryWorkout(day, "跳绳"));
        assertEquals(version >= 6 ? 1 : 0, store.temporaryNames().size());
        LocalDate past = day;
        day = day.plusWeeks(1);
        store.deletePlan(17);
        assertEquals("旧计划", store.schedule(past, past).get(0).name);
        assertTrue(store.schedule(day, day).isEmpty());
    }

    private static Map<String, String> schema(SQLiteDatabase db) {
        Map<String, String> tables = new TreeMap<>();
        try (Cursor rows = db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'", null)) {
            while (rows.moveToNext()) {
                String table = rows.getString(0);
                try (Cursor fields = db.rawQuery("PRAGMA table_info(" + table + ")", null)) {
                    StringBuilder description = new StringBuilder();
                    while (fields.moveToNext()) {
                        for (int i = 1; i < fields.getColumnCount(); i++) description.append(fields.getString(i)).append('|');
                    }
                    tables.put(table, description.toString());
                }
            }
        }
        return tables;
    }

    // Independent fixtures keep migration tests runnable without Git history or a connected device.
    private void legacySchema(SQLiteDatabase db, int version) {
        String plan = "name TEXT NOT NULL, days INTEGER NOT NULL, minutes INTEGER NOT NULL, exercises TEXT NOT NULL";
        String data = "'旧计划',127,30,'[{\"name\":\"划船\",\"sets\":3}]'";
        String key = "day TEXT NOT NULL, plan_id INTEGER NOT NULL, " + plan;
        String primary = ", PRIMARY KEY(day,plan_id))";
        db.execSQL("CREATE TABLE weights(day TEXT PRIMARY KEY NOT NULL, kg REAL NOT NULL"
                + (version == 1 ? "" : ", locked INTEGER NOT NULL DEFAULT 1") + ")");
        db.execSQL("CREATE TABLE plans(id INTEGER PRIMARY KEY AUTOINCREMENT, " + plan + ")");
        db.execSQL("CREATE TABLE goal(id INTEGER PRIMARY KEY CHECK(id=1), kg REAL NOT NULL"
                + (version >= 7 ? ", direction TEXT NOT NULL DEFAULT 'UNSET'" : "") + ")");
        db.execSQL("CREATE TABLE check_ins(" + key + (version == 1 ? "" : ", duration_seconds INTEGER, "
                + "set_logs TEXT NOT NULL DEFAULT '[]', finished_at INTEGER NOT NULL DEFAULT 0") + primary);
        db.execSQL("INSERT INTO weights(day,kg) VALUES (?,69.4)", new Object[]{day.toString()});
        db.execSQL("INSERT INTO plans VALUES (17," + data + ")");
        db.execSQL("INSERT INTO goal VALUES (1,65" + (version >= 7 ? ",'LOSS'" : "") + ")");
        db.execSQL("INSERT INTO check_ins VALUES (?,17," + data + (version == 1 ? "" : ",82,'[[0,12,25.0]]',5000")
                + ")", new Object[]{day.toString()});
        if (version >= 8) {
            db.execSQL("ALTER TABLE plans ADD COLUMN effective_from TEXT NOT NULL DEFAULT ''");
            db.execSQL("UPDATE plans SET effective_from = '2024-01-01'");
            db.execSQL("CREATE TABLE plan_versions(plan_id INTEGER NOT NULL, " + plan
                    + ", effective_from TEXT NOT NULL, effective_until TEXT NOT NULL,"
                    + " CHECK(effective_from < effective_until), PRIMARY KEY(plan_id, effective_from))");
            db.execSQL("CREATE INDEX plan_versions_until ON plan_versions(effective_until)");
        }
        if (version == 9) {
            db.execSQL("CREATE TABLE exercise_history(exercise TEXT, day TEXT, finished_at INTEGER, plan_id INTEGER,"
                    + "PRIMARY KEY(exercise,day,finished_at,plan_id)) WITHOUT ROWID");
            db.execSQL("INSERT INTO exercise_history VALUES ('划船',?,5000,17)", new Object[]{day.toString()});
        }
        if (version == 1) return;
        if (version < 5) {
            db.execSQL("CREATE TABLE manual_steps(day TEXT PRIMARY KEY NOT NULL, count INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE settings(name TEXT PRIMARY KEY NOT NULL, number INTEGER NOT NULL)");
        }
        db.execSQL("CREATE TABLE waist(day TEXT PRIMARY KEY NOT NULL, cm REAL NOT NULL)");
        db.execSQL("INSERT INTO waist VALUES (?,76.25)", new Object[]{day.toString()});
        db.execSQL("CREATE TABLE workout_drafts(" + key + ", started_at INTEGER NOT NULL, rest_seconds INTEGER NOT NULL,"
                + "rest_until INTEGER NOT NULL, set_logs TEXT NOT NULL"
                + (version >= 6 ? ", set_started_at INTEGER NOT NULL DEFAULT 0, active_exercise_index INTEGER NOT NULL DEFAULT 0" : "")
                + (version >= 7 ? ", clock_boot INTEGER NOT NULL DEFAULT 0, clock_elapsed INTEGER NOT NULL DEFAULT 0,"
                        + "clock_time INTEGER NOT NULL DEFAULT 0" : "") + primary);
        String temporary = "-1,'临时',0,0,'[{\"name\":\"临时\",\"sets\":1}]'";
        db.execSQL("INSERT INTO workout_drafts VALUES (?," + (version >= 6 ? temporary : "17," + data)
                + ",10000,60,0,'[]'" + (version >= 6 ? ",12000,0" : "") + (version >= 7 ? ",42,1050,18000" : "")
                + ")", new Object[]{day.minusDays(1).toString()});
        if (version >= 6) {
            db.execSQL("CREATE TABLE temporary_names(name TEXT PRIMARY KEY NOT NULL COLLATE NOCASE, last_used INTEGER NOT NULL)");
            db.execSQL("CREATE TABLE temporary_workout_counter(next_id INTEGER NOT NULL)");
            db.execSQL("INSERT INTO temporary_workout_counter VALUES(-2)");
            db.execSQL("INSERT INTO temporary_names VALUES('旧名称',3000)");
        }
    }

    @Test public void legacyBackupImportsCompletedAndRunningWorkouts() throws Exception {
        // Independent v1 stream containing plan 8, a timed set and a running draft.
        byte[] bytes = Base64.getDecoder().decode("TFlTQgAAAAEAAAGFaqDIAAAAAAAAAAAIAAAAAAAAAAAAAAAAAAAAAQAAAAAAAAAIAAAABUJlbmNoAAAAAAAAAH8AAAAAAA"
                + "AAKAAAABtbeyJuYW1lIjoiYmVuY2giLCJzZXRzIjoyfV0AAAAKMjAyMy0wMS0wMQAAAAAAAAABAAAACjIwMjQtMDEtMDUA"
                + "AAAAAAAACAAAAAVCZW5jaAAAAAAAAAB/AAAAAAAAACgAAAAbW3sibmFtZSI6ImJlbmNoIiwic2V0cyI6Mn1dAAAAAAAAAH"
                + "gAAAANW1swLDgsMjUsNjBdXQAAAAAAADqYAAAAAQAAAAoyMDI0LTAxLTA2AAAAAAAAAAgAAAAFQmVuY2gAAAAAAAAAfwAA"
                + "AAAAAAAoAAAAG1t7Im5hbWUiOiJiZW5jaCIsInNldHMiOjJ9XQAAAAAAACcQAAAAAAAAADwAAAAAAAAAAAAAAAJbXQAAAA"
                + "AAACcQAAAAAAAAAAAAAAAAAABOIAAAAAAAAAAB///////////O5WP2lA0zZDf6uWS1lc8Rtc59g6Wc23Lapd6IexV80Q==");
        File file = File.createTempFile("legacy", ".lysb", context.getCacheDir());
        Files.write(file.toPath(), bytes);
        try (JournalBackup backup = JournalBackup.read(context, file)) {
            backup.restore(store);
        }
        Journal.Session old = store.checkIns(day.minusDays(1), day).get(0);
        assertEquals(Journal.Source.FIXED, old.source);
        assertEquals(8, store.previousSets("bench", day).get(0).reps.intValue());
        Journal.WorkoutDraft active = store.draft(day, 8);
        assertNotEquals(old.sessionId, active.sessionId);
        assertTrue(active.setRunning());
        assertEquals(10000, active.clock.time - active.startedAt);
    }

    @Test public void versionTwoPreservesRepeatAndPendingCardAndRejectsDuplicateId() throws Exception {
        store.savePlan(plan(0, "独立", 0));
        Journal.Plan card = store.cards().get(4);
        store.checkIn(Journal.Session.card(day, card), null);
        store.checkIn(Journal.Session.card(day, card), 123L);
        store.startWorkout(Journal.Session.card(day, card));
        String active = store.draft(day, card.id).sessionId;
        File file = export();
        assertEquals(2, Files.readAllBytes(file.toPath())[7]);
        store.deletePlan(card.id);
        try (JournalBackup backup = JournalBackup.read(context, file)) {
            assertEquals(1, backup.independentCards());
            backup.restore(store);
        }
        assertEquals(5, store.cards().size());
        assertEquals(active, store.draft(day, card.id).sessionId);
        assertEquals(2, store.checkIns(day, day).size());
        assertEquals(Journal.Source.FLEXIBLE, store.draft(day, card.id).source);
        store.getWritableDatabase().execSQL("UPDATE workout_drafts SET session_id=(SELECT session_id FROM check_ins LIMIT 1)");
        File corrupt = export();
        assertThrows(IOException.class, () -> JournalBackup.read(context, corrupt));
    }

    @Test public void fixedFormatOneFixtureSurvivesReaderAndSchemaChanges() throws Exception {
        // Independent v1 fixture: a locked weight, no current plans, previously used IDs.
        byte[] data = Base64.getDecoder().decode("TFlTQgAAAAEAAAGFaqDIAAAAAAAAAAAXAAAAAQAAAAoyMDIzLTAxLTAxQFBIAAAAAAAAAA"
                + "AAAAAAAQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAB//////////zOfJvfoWY+"
                + "mN0KiN2bOPMky8sjQlYPCnop6yTxy7FZIg==");
        File file = File.createTempFile("fixture", ".lysb", context.getCacheDir());
        Files.write(file.toPath(), data);
        try (JournalBackup backup = JournalBackup.read(context, file)) {
            assertEquals(1672531200000L, backup.createdAt);
            backup.restore(store);
        }
        assertTrue(store.plans().isEmpty());
        Journal.Weight weight = store.weight(LocalDate.of(2023, 1, 1));
        assertTrue(weight.locked);
        assertEquals(65.125, weight.value, 0);
        store.savePlan(plan(0, "下一计划", 1));
        assertEquals(24, store.plans().get(0).id);
        assertEquals(-4, store.startTemporaryWorkout(day, "下一训练"));
    }

    @Test public void validChecksumCannotHideOverlappingHistoryOrInvalidExerciseReference() throws Exception {
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("INSERT INTO plan_versions SELECT id,name,days,minutes,exercises,effective_from,? FROM plans",
                new Object[]{day.plusDays(1).toString()});
        File overlapping = export();
        assertThrows(IOException.class, () -> JournalBackup.read(context, overlapping));
        db.delete("plan_versions", null, null);
        store.checkIn(week(day).on(day).get(0), 120L);
        db.execSQL("UPDATE check_ins SET set_logs='[[9,12,25,60]]'");
        File invalid = export();
        assertThrows(IOException.class, () -> JournalBackup.read(context, invalid));
    }

    @Test public void editingWithClockRolledBackCannotOverlapOrEraseArchives() {
        long id = store.plans().get(0).id;
        LocalDate original = day;
        day = day.plusWeeks(1);
        store.savePlan(plan(id, "新计划", 1));
        day = original;
        assertThrows(IllegalStateException.class, () -> store.savePlan(plan(id, "错误", 2)));
        assertThrows(IllegalStateException.class, () -> store.deletePlan(id));
        assertEquals("新计划", store.plans().get(0).name);
        assertEquals(1, DatabaseUtils.queryNumEntries(store.getReadableDatabase(), "plan_versions"));
    }
}
