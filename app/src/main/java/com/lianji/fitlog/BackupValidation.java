package com.lianji.fitlog;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.util.JsonReader;
import android.util.JsonToken;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** Treat even a correctly checksummed document as untrusted input. */
final class BackupValidation {
    private static final long MAX_TIME = 253402300799999L;
    private static final long MAX_ID = Long.MAX_VALUE / 2;

    private BackupValidation() { }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Invalid journal data");
    }

    static void checkSnapshot(SQLiteDatabase db, long createdAt, long sequence, int version) throws IOException {
        require(createdAt > 0 && createdAt <= MAX_TIME && sequence >= 0 && sequence <= MAX_ID);
        require(DatabaseUtils.queryNumEntries(db, "temporary_workout_counter") == 1);
        long next = DatabaseUtils.longForQuery(db, "SELECT next_id FROM temporary_workout_counter", null);
        require(next < 0 && next >= -MAX_ID);
        try (Cursor versions = db.rawQuery("SELECT plan_id, effective_from, effective_until FROM plan_versions "
                + "UNION ALL SELECT id, effective_from, NULL FROM plans ORDER BY 1, 2", null)) {
            long previous = 0;
            String end = null;
            while (versions.moveToNext()) {
                long id = versions.getLong(0);
                require(id > 0 && id <= sequence);
                if (id == previous) require(versions.getString(1).equals(end));
                previous = id;
                end = versions.getString(2);
            }
        }
        // Deleted plans may survive only in a snapshot. IDs must still never be reused.
        try (Cursor ids = db.rawQuery("SELECT plan_id FROM check_ins UNION ALL SELECT plan_id FROM workout_drafts", null)) {
            while (ids.moveToNext()) {
                long id = ids.getLong(0);
                require(id != 0 && id > next && id <= sequence);
            }
        }
        require(DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM check_ins JOIN workout_drafts USING(session_id)", null) == 0);
        // A completed workout and another flexible draft for the same card can coexist in v2.
        require(DatabaseUtils.longForQuery(db, "SELECT COUNT(*) FROM check_ins JOIN workout_drafts AS d USING(day,plan_id)"
                + (version == 1 ? "" : " WHERE d.source_type = 'FIXED'"), null) == 0);
        try (Cursor fixed = db.rawQuery("SELECT 1 FROM check_ins WHERE source_type = 'FIXED' "
                + "GROUP BY day,plan_id HAVING COUNT(*) > 1 LIMIT 1", null)) {
            require(!fixed.moveToFirst());
        }
        try (Cursor ids = db.rawQuery("SELECT plan_id FROM (SELECT plan_id FROM check_ins WHERE plan_id < 0 "
                + "UNION ALL SELECT plan_id FROM workout_drafts WHERE plan_id < 0) GROUP BY plan_id HAVING COUNT(*) > 1", null)) {
            require(!ids.moveToFirst());
        }
    }

    static void checkRow(String table, ContentValues row, int version) throws IOException {
        try {
            if (row.containsKey("day")) date(row.getAsString("day"));
            if (row.containsKey("name")) name(row.get("name"));
            if (row.containsKey("kg")) measurement(row.getAsDouble("kg"));
            if (row.containsKey("effective_from")) date(row.getAsString("effective_from"));
            switch (table) {
                case "weights":
                    range(row, "locked", 0, 1);
                    break;
                case "waist":
                    measurement(row.getAsDouble("cm"));
                    break;
                case "goal":
                    range(row, "id", 1, 1);
                    Journal.Direction.valueOf(row.getAsString("direction"));
                    break;
                case "temporary_names":
                    range(row, "last_used", 0, MAX_TIME);
                    break;
                case "plan_versions":
                    require(date(row.getAsString("effective_from")).isBefore(date(row.getAsString("effective_until"))));
                    checkPlan(row, false, version >= 2);
                    break;
                case "plans":
                    checkPlan(row, false, version >= 2);
                    break;
                case "check_ins":
                    checkWorkout(row);
                    if (row.get("duration_seconds") != null) range(row, "duration_seconds", 0, MAX_TIME / 1000);
                    range(row, "finished_at", 0, MAX_TIME);
                    break;
                case "workout_drafts":
                    int count = checkWorkout(row);
                    range(row, "active_exercise_index", 0, Math.max(0, count - 1));
                    range(row, "started_at", 1, MAX_TIME);
                    range(row, "clock_time", row.getAsLong("started_at"), MAX_TIME);
                    range(row, "rest_seconds", 0, 86400);
                    range(row, "rest_until", 0, row.getAsLong("clock_time") + row.getAsLong("rest_seconds") * 1000L);
                    long start = row.getAsLong("set_started_at");
                    if (start != 0) {
                        require(count > 0 && row.getAsLong("rest_until") == 0);
                        range(row, "set_started_at", row.getAsLong("started_at"), row.getAsLong("clock_time"));
                    }
                    break;
                case "temporary_workout_counter":
                    range(row, "next_id", -MAX_ID, -1);
                    break;
                default: throw new IOException("Unexpected table");
            }
        } catch (JSONException | DateTimeParseException | IllegalArgumentException error) {
            throw new IOException("Invalid journal record", error);
        }
    }

    private static LocalDate date(String value) throws IOException {
        require(value.length() == 10);
        LocalDate day = LocalDate.parse(value);
        require(day.getYear() >= 1 && day.toString().equals(value));
        return day;
    }

    private static void measurement(double value) throws IOException {
        require(value >= 0.01 && value <= 999.99);
    }

    private static void name(Object value) throws IOException {
        require(value instanceof String && !((String) value).trim().isEmpty() && ((String) value).length() <= 40);
    }

    private static void range(ContentValues row, String key, long min, long max) throws IOException {
        integer(row.get(key), min, max);
    }

    private static long integer(Object value, long min, long max) throws IOException {
        require(value instanceof Long || value instanceof Integer);
        long n = ((Number) value).longValue();
        require(n >= min && n <= max);
        return n;
    }

    private static JSONArray array(String json) throws JSONException, IOException {
        try (JsonReader reader = new JsonReader(new StringReader(json))) {
            require(reader.peek() == JsonToken.BEGIN_ARRAY);
            PlanFiles.validateJson(reader, 0);
            require(reader.peek() == JsonToken.END_DOCUMENT);
        }
        return new JSONArray(json);
    }

    private static int checkWorkout(ContentValues row) throws JSONException, IOException {
        require(row.getAsString("session_id").matches("[0-9a-f]{32}"));
        Journal.Source source = Journal.Source.valueOf(row.getAsString("source_type"));
        boolean temporary = source == Journal.Source.TEMPORARY;
        require(temporary == (row.getAsLong("plan_id") < 0));
        return checkPlan(row, temporary, source == Journal.Source.FLEXIBLE);
    }

    private static int checkPlan(ContentValues row, boolean temporary, boolean allowCard) throws JSONException, IOException {
        range(row, "days", temporary || allowCard ? 0 : 1, temporary ? 0 : 127);
        range(row, "minutes", temporary ? 0 : 1, temporary ? 0 : 1440);
        JSONArray exercises = array(row.getAsString("exercises"));
        int count = exercises.length();
        if (temporary) require(count == 1);
        for (int i = 0; i < count; i++) {
            JSONObject exercise = exercises.getJSONObject(i);
            name(exercise.get("name"));
            integer(exercise.get("sets"), 1, 999);
        }
        if (row.containsKey("set_logs")) {
            JSONArray logs = array(row.getAsString("set_logs"));
            for (int i = 0; i < logs.length(); i++) {
                JSONArray set = logs.getJSONArray(i);
                // Versions before 1.5.0 did not have per-set durations.
                require(set.length() == 3 || set.length() == 4);
                integer(set.get(0), 0, count - 1);
                if (!set.isNull(1)) integer(set.get(1), 1, 9999);
                if (!set.isNull(2)) {
                    require(set.get(2) instanceof Number);
                    double load = set.getDouble(2);
                    require(load >= 0 && load <= 9999.99);
                }
                if (!set.isNull(3)) integer(set.get(3), 0, MAX_TIME / 1000);
            }
        }
        return count;
    }
}
