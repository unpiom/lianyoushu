package com.lianji.fitlog;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** A versioned logical snapshot. No database pages, SQL, table names or device clock IDs come from the file. */
final class JournalBackup implements AutoCloseable {
    private static final int MAGIC = 0x4c595342; // LYSB
    private static final int VERSION = 2;
    private static final int MAX_BYTES = 128 * 1024 * 1024;
    private static final int MAX_TEXT = 768 * 1024;

    // Frozen v1 wire order, independent of SQLite column order and application version.
    private static final Table[] V1 = {
            new Table("weights", "day,kg,locked"),
            new Table("waist", "day,cm"),
            new Table("goal", "id,kg,direction"),
            new Table("plans", "id,name,days,minutes,exercises,effective_from"),
            new Table("plan_versions", "plan_id,name,days,minutes,exercises,effective_from,effective_until"),
            new Table("check_ins", "day,plan_id,name,days,minutes,exercises,duration_seconds,set_logs,finished_at"),
            new Table("workout_drafts", "day,plan_id,name,days,minutes,exercises,started_at,rest_seconds,rest_until,"
                    + "set_logs,set_started_at,active_exercise_index,clock_time"),
            new Table("temporary_names", "name,last_used"),
            new Table("temporary_workout_counter", "next_id")
    };

    // All other tables retain their original wire layout.
    private static final Table[] TABLES = versionTwo();

    private static Table[] versionTwo() {
        Table[] tables = V1.clone();
        for (int i = 0; i < tables.length; i++) {
            Table table = tables[i];
            if (table.workout()) {
                tables[i] = new Table(table.name, String.join(",", table.columns) + ",session_id,source_type");
            }
        }
        return tables;
    }

    private static final class Table {
        final String name;
        final String[] columns;
        final String[] projection;

        Table(String name, String columns) {
            this.name = name;
            this.columns = columns.split(",");
            projection = name.equals("workout_drafts") ? (columns + ",clock_boot,clock_elapsed").split(",") : this.columns;
        }

        boolean workout() {
            return name.equals("check_ins") || name.equals("workout_drafts");
        }

        Cursor rows(SQLiteDatabase db) {
            return db.query(name, projection, null, null, null, null, name.equals("check_ins") ? "rowid" : null);
        }
    }

    private final File file;
    private final SQLiteDatabase staged;
    final long createdAt;
    private final long sequence;

    private JournalBackup(File file, SQLiteDatabase staged, long createdAt, long sequence) {
        this.file = file;
        this.staged = staged;
        this.createdAt = createdAt;
        this.sequence = sequence;
    }

    static void copy(InputStream in, OutputStream out) throws IOException {
        if (in == null || out == null) throw new IOException("Document unavailable");
        byte[] buffer = new byte[32768];
        int total = 0;
        int count;
        while ((count = in.read(buffer)) != -1) {
            total += count;
            if (total > MAX_BYTES) throw new IOException("Backup exceeds size limit");
            out.write(buffer, 0, count);
        }
    }

    static void write(Store store, OutputStream target) throws IOException {
        MessageDigest hash = sha256();
        DigestOutputStream digest = new DigestOutputStream(new BufferedOutputStream(target), hash);
        DataOutputStream out = new DataOutputStream(digest);
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            long now = System.currentTimeMillis();
            long elapsed = SystemClock.elapsedRealtime();
            long boot = store.bootCount();
            long sequence = DatabaseUtils.longForQuery(db,
                    "SELECT COALESCE(MAX(seq), 0) FROM sqlite_sequence WHERE name = 'plans'", null);
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeLong(now);
            out.writeLong(sequence);
            for (Table table : TABLES) {
                try (Cursor cursor = table.rows(db)) {
                    out.writeInt(cursor.getCount());
                    while (cursor.moveToNext()) {
                        ContentValues row = values(cursor, table);
                        if (table.name.equals("workout_drafts")) {
                            // Advance to the snapshot instant on the source device only.
                            WorkoutClock saved = new WorkoutClock(cursor.getLong(cursor.getColumnIndexOrThrow("clock_boot")),
                                    cursor.getLong(cursor.getColumnIndexOrThrow("clock_elapsed")), row.getAsLong("clock_time"));
                            long lastEvent = Math.max(row.getAsLong("started_at"), Math.max(row.getAsLong("set_started_at"),
                                    row.getAsLong("rest_until") - row.getAsLong("rest_seconds") * 1000));
                            row.put("clock_time", saved.resume(boot, elapsed, now, lastEvent).timeAt(elapsed));
                        }
                        for (String column : table.columns) writeValue(out, column, row);
                        if (out.size() > MAX_BYTES - 32) throw new IOException("Backup exceeds size limit");
                    }
                }
            }
            digest.on(false);
            out.write(hash.digest());
            out.flush();
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // Call with a private, immutable copy of the selected document. Only this staged database is
    // kept while the user checks the preview; a changed document cannot replace the previewed data.
    static JournalBackup read(Context context, File source) throws IOException {
        if (source.length() > MAX_BYTES) throw new IOException("Backup exceeds size limit");
        MessageDigest hash = sha256();
        try (DigestInputStream digest = new DigestInputStream(new BufferedInputStream(new FileInputStream(source)), hash);
             DataInputStream in = new DataInputStream(digest)) {
            if (in.readInt() != MAGIC) throw new IOException("Wrong backup format");
            int version = in.readInt();
            if (version != 1 && version != VERSION) throw new UnsupportedVersion();
            long createdAt = in.readLong();
            long sequence = in.readLong();
            File path = File.createTempFile("restore-", ".db", context.getCacheDir());
            SQLiteDatabase db = null;
            boolean valid = false;
            try {
                db = SQLiteDatabase.openOrCreateDatabase(path, null);
                db.beginTransaction();
                try {
                    Store.createSchema(db);
                    db.delete("temporary_workout_counter", null, null);
                    for (Table table : version == 1 ? V1 : TABLES) {
                        int count = in.readInt();
                        if (count < 0 || count > MAX_BYTES / 8) throw new IOException("Invalid row count");
                        for (int i = 0; i < count; i++) {
                            ContentValues row = new ContentValues();
                            for (String column : table.columns) readValue(in, column, row);
                            if (version == 1 && table.workout()) {
                                row.put("session_id", Journal.newSessionId());
                                row.put("source_type", row.getAsLong("plan_id") < 0 ? "TEMPORARY" : "FIXED");
                            }
                            BackupValidation.checkRow(table.name, row, version);
                            try {
                                db.insertOrThrow(table.name, null, row);
                            } catch (android.database.sqlite.SQLiteConstraintException duplicate) {
                                throw new IOException("Invalid or duplicate record", duplicate);
                            }
                        }
                    }
                    digest.on(false);
                    byte[] expected = new byte[32];
                    in.readFully(expected);
                    if (!MessageDigest.isEqual(expected, hash.digest()) || in.read() != -1) {
                        throw new IOException("Invalid backup checksum or trailing data");
                    }
                    BackupValidation.checkSnapshot(db, createdAt, sequence, version);
                    db.setTransactionSuccessful();
                } finally {
                    db.endTransaction();
                }
                valid = true;
                return new JournalBackup(path, db, createdAt, sequence);
            } finally {
                if (!valid) {
                    if (db != null) db.close();
                    SQLiteDatabase.deleteDatabase(path);
                }
            }
        }
    }

    long count(String table) {
        return DatabaseUtils.queryNumEntries(staged, table);
    }

    long independentCards() {
        return DatabaseUtils.queryNumEntries(staged, "plans", "days = 0");
    }

    void restore(Store store) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.beginTransaction();
        try {
            for (Table table : TABLES) {
                db.delete(table.name, null, null);
                try (Cursor cursor = table.rows(staged)) {
                    while (cursor.moveToNext()) {
                        ContentValues row = values(cursor, table);
                        // Resume on first opening the draft, even if two phones share a boot count.
                        if (table.name.equals("workout_drafts")) row.put("clock_boot", Long.MIN_VALUE);
                        db.insertOrThrow(table.name, null, row);
                    }
                }
            }
            Store.rebuildExerciseIndex(db);
            db.execSQL("DELETE FROM sqlite_sequence WHERE name = 'plans'");
            db.execSQL("INSERT INTO sqlite_sequence(name, seq) VALUES ('plans', ?)", new Object[]{sequence});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static ContentValues values(Cursor cursor, Table table) {
        ContentValues row = new ContentValues();
        for (int i = 0; i < table.columns.length; i++) {
            String name = table.columns[i];
            switch (cursor.getType(i)) {
                case Cursor.FIELD_TYPE_INTEGER: row.put(name, cursor.getLong(i)); break;
                case Cursor.FIELD_TYPE_FLOAT: row.put(name, cursor.getDouble(i)); break;
                case Cursor.FIELD_TYPE_STRING: row.put(name, cursor.getString(i)); break;
                case Cursor.FIELD_TYPE_NULL: row.putNull(name); break;
                default: throw new IllegalStateException("Unexpected column type");
            }
        }
        return row;
    }

    private static boolean isText(String name) {
        switch (name) {
            case "day": case "name": case "direction": case "exercises": case "set_logs":
            case "effective_from": case "effective_until": case "session_id": case "source_type": return true;
            default: return false;
        }
    }

    private static void writeValue(DataOutputStream out, String name, ContentValues row) throws IOException {
        if (isText(name)) {
            byte[] data = row.getAsString(name).getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_TEXT) throw new IOException("Field too large");
            out.writeInt(data.length);
            out.write(data);
        } else if (name.equals("kg") || name.equals("cm")) {
            out.writeDouble(row.getAsDouble(name));
        } else {
            out.writeLong(row.get(name) == null ? -1 : row.getAsLong(name));
        }
    }

    private static void readValue(DataInputStream in, String name, ContentValues row) throws IOException {
        if (isText(name)) {
            int size = in.readInt();
            if (size < 0 || size > MAX_TEXT) throw new IOException("Invalid field size");
            byte[] data = new byte[size];
            in.readFully(data);
            row.put(name, StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString());
        } else if (name.equals("kg") || name.equals("cm")) {
            row.put(name, in.readDouble());
        } else {
            long n = in.readLong();
            if (name.equals("duration_seconds") && n == -1) row.putNull(name);
            else row.put(name, n);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    @Override public void close() {
        staged.close();
        SQLiteDatabase.deleteDatabase(file);
    }

    static final class UnsupportedVersion extends IOException { }
}
