package com.example.devicefinder.diagnostics;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Transactional intake ledger for a signed diagnostic task.
 *
 * Replay task key, replay nonce key, and initial PENDING consent are committed in one
 * SQLite transaction. This class is deliberately separate from any remote transport.
 */
public final class DiagnosticTaskIntakeStore extends SQLiteOpenHelper {
    private static final String DB_NAME = "diagnostic_task_intake.db";
    private static final int DB_VERSION = 1;
    private static final String REPLAY = "task_replay";
    private static final String CONSENT = "task_consent";
    private static final String META = "store_meta";
    private static final int MAX_REPLAY_ENTRIES = 1024;
    private static final int MAX_ACTIVE_TASKS = 64;
    private static final int MAX_RETAINED_TASKS = 256;

    interface TimeSource { long now(); }
    interface FailureInjector {
        void afterTaskReplayInsert();
        void afterNonceReplayInsert();
        void beforeConsentInsert();
    }

    private final Context appContext;
    private final TimeSource timeSource;
    private final FailureInjector failureInjector;

    public DiagnosticTaskIntakeStore(Context context) {
        this(context, new TimeSource() {
            @Override public long now() { return System.currentTimeMillis(); }
        }, NO_FAILURES);
    }

    DiagnosticTaskIntakeStore(Context context, TimeSource timeSource,
            FailureInjector failureInjector) {
        super(requireContext(context), DB_NAME, null, DB_VERSION);
        if (timeSource == null || failureInjector == null)
            throw new IllegalArgumentException("Clock and failure injector are required");
        this.appContext = requireContext(context);
        this.timeSource = timeSource;
        this.failureInjector = failureInjector;
        setWriteAheadLoggingEnabled(true);
        migrateLegacyPreferences();
    }

    private static final FailureInjector NO_FAILURES = new FailureInjector() {
        @Override public void afterTaskReplayInsert() {}
        @Override public void afterNonceReplayInsert() {}
        @Override public void beforeConsentInsert() {}
    };

    private static Context requireContext(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required");
        return context.getApplicationContext();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + REPLAY + " ("
                + "replay_key TEXT PRIMARY KEY NOT NULL,"
                + "expires_at_ms INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE " + CONSENT + " ("
                + "admin_fingerprint TEXT NOT NULL,"
                + "task_id TEXT NOT NULL,"
                + "state TEXT NOT NULL,"
                + "expires_at_ms INTEGER NOT NULL,"
                + "PRIMARY KEY(admin_fingerprint, task_id))");
        db.execSQL("CREATE INDEX idx_task_consent_state ON " + CONSENT
                + "(state, expires_at_ms)");
        db.execSQL("CREATE TABLE " + META + " (meta_key TEXT PRIMARY KEY NOT NULL, meta_value TEXT NOT NULL)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Schema changes must be additive and preserve replay and consent state.
    }

    /**
     * Atomically consumes both replay identities and creates the device's initial PENDING row.
     * A false result is a policy rejection (replay or capacity); SQL/fault-injection failures
     * throw and roll back every write in this transaction.
     */
    /** Uses the injected clock for callers that do not own an explicit event timestamp. */
    public synchronized boolean acceptOnceAndRegisterPending(DiagnosticTaskEnvelope envelope) {
        return acceptOnceAndRegisterPending(envelope, timeSource.now());
    }

    public synchronized boolean acceptOnceAndRegisterPending(DiagnosticTaskEnvelope envelope,
            long nowEpochMs) {
        if (envelope == null || !envelope.isValidAt(nowEpochMs)
                || envelope.expiresAtEpochMs <= nowEpochMs) return false;
        String taskKey = taskReplayKey(envelope);
        String nonceKey = nonceReplayKey(envelope);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            pruneExpired(db, nowEpochMs);
            if (existsReplay(db, taskKey) || existsReplay(db, nonceKey)) {
                db.setTransactionSuccessful();
                return false;
            }
            if (count(db, "SELECT COUNT(*) FROM " + REPLAY + " WHERE expires_at_ms>?",
                    new String[]{String.valueOf(nowEpochMs)}) + 2 > MAX_REPLAY_ENTRIES) {
                db.setTransactionSuccessful();
                return false;
            }
            if (existsConsent(db, envelope.adminKeyFingerprint, envelope.taskId)) {
                db.setTransactionSuccessful();
                return false;
            }
            long active = count(db, "SELECT COUNT(*) FROM " + CONSENT
                    + " WHERE expires_at_ms>? AND state IN ('PENDING','APPROVED','RUNNING')",
                    new String[]{String.valueOf(nowEpochMs)});
            long retained = count(db, "SELECT COUNT(*) FROM " + CONSENT,
                    null);
            if (active >= MAX_ACTIVE_TASKS || retained >= MAX_RETAINED_TASKS) {
                db.setTransactionSuccessful();
                return false;
            }

            insertReplay(db, taskKey, envelope.expiresAtEpochMs);
            failureInjector.afterTaskReplayInsert();
            insertReplay(db, nonceKey, envelope.expiresAtEpochMs);
            failureInjector.afterNonceReplayInsert();
            failureInjector.beforeConsentInsert();
            android.content.ContentValues consent = new android.content.ContentValues();
            consent.put("admin_fingerprint", envelope.adminKeyFingerprint);
            consent.put("task_id", envelope.taskId);
            consent.put("state", "PENDING");
            consent.put("expires_at_ms", envelope.expiresAtEpochMs);
            db.insertOrThrow(CONSENT, null, consent);
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    public synchronized DiagnosticTaskConsentStore.State getState(
            String fingerprint, String taskId, long nowEpochMs) {
        if (!validFingerprint(fingerprint) || !validTaskId(taskId)) return null;
        try (Cursor cursor = getReadableDatabase().query(CONSENT,
                new String[]{"state", "expires_at_ms"},
                "admin_fingerprint=? AND task_id=?",
                new String[]{fingerprint, taskId}, null, null, null, "1")) {
            if (!cursor.moveToFirst()) return null;
            DiagnosticTaskConsentStore.State state =
                    DiagnosticTaskConsentStore.State.valueOf(cursor.getString(0));
            long expiry = cursor.getLong(1);
            if ((state == DiagnosticTaskConsentStore.State.PENDING
                    || state == DiagnosticTaskConsentStore.State.APPROVED
                    || state == DiagnosticTaskConsentStore.State.RUNNING)
                    && expiry <= nowEpochMs) return DiagnosticTaskConsentStore.State.EXPIRED;
            return state;
        }
    }

    public synchronized boolean approve(String fingerprint, String taskId, long now) {
        return transition(fingerprint, taskId, now, "PENDING", "APPROVED");
    }
    public synchronized boolean reject(String fingerprint, String taskId, long now) {
        return transition(fingerprint, taskId, now, "PENDING", "REJECTED");
    }
    public synchronized boolean cancel(String fingerprint, String taskId, long now) {
        DiagnosticTaskConsentStore.State state = getState(fingerprint, taskId, now);
        if (state != DiagnosticTaskConsentStore.State.PENDING
                && state != DiagnosticTaskConsentStore.State.APPROVED
                && state != DiagnosticTaskConsentStore.State.RUNNING) return false;
        return transition(fingerprint, taskId, now, state.name(), "CANCELLED");
    }
    public synchronized boolean claimApproved(String fingerprint, String taskId, long now) {
        return transition(fingerprint, taskId, now, "APPROVED", "RUNNING");
    }
    public synchronized boolean markCompleted(String fingerprint, String taskId, long now) {
        return transition(fingerprint, taskId, now, "RUNNING", "COMPLETED");
    }
    public synchronized boolean markFailed(String fingerprint, String taskId, long now) {
        return transition(fingerprint, taskId, now, "RUNNING", "FAILED");
    }
    public synchronized boolean isApproved(String fingerprint, String taskId, long now) {
        return getState(fingerprint, taskId, now) == DiagnosticTaskConsentStore.State.APPROVED;
    }

    public synchronized List<String> pendingTaskIds(String fingerprint, long now) {
        if (!validFingerprint(fingerprint)) return Collections.emptyList();
        ArrayList<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(CONSENT, new String[]{"task_id"},
                "admin_fingerprint=? AND state='PENDING' AND expires_at_ms>?",
                new String[]{fingerprint, String.valueOf(now)}, null, null, "task_id ASC")) {
            while (cursor.moveToNext()) result.add(cursor.getString(0));
        }
        return Collections.unmodifiableList(result);
    }

    synchronized int replayEntryCount() {
        return (int) count(getReadableDatabase(), "SELECT COUNT(*) FROM " + REPLAY, null);
    }
    synchronized int consentEntryCount() {
        return (int) count(getReadableDatabase(), "SELECT COUNT(*) FROM " + CONSENT, null);
    }

    private boolean transition(String fingerprint, String taskId, long now,
            String expected, String next) {
        if (!validFingerprint(fingerprint) || !validTaskId(taskId)) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            android.content.ContentValues values = new android.content.ContentValues();
            values.put("state", next);
            int changed = db.update(CONSENT, values,
                    "admin_fingerprint=? AND task_id=? AND state=? AND expires_at_ms>?",
                    new String[]{fingerprint, taskId, expected, String.valueOf(now)});
            db.setTransactionSuccessful();
            return changed == 1;
        } finally {
            db.endTransaction();
        }
    }

    private void migrateLegacyPreferences() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if (hasMigrationMarker(db)) {
                db.setTransactionSuccessful();
                return;
            }
            SharedPreferences replayPrefs = appContext.getSharedPreferences(
                    "rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE);
            for (Map.Entry<String, ?> entry : replayPrefs.getAll().entrySet()) {
                String key = entry.getKey();
                if (!(key.startsWith("task.") || key.startsWith("nonce."))) continue;
                if (!(entry.getValue() instanceof Long) || ((Long) entry.getValue()) <= 0)
                    throw new IllegalStateException("Malformed legacy replay entry: " + key);
                insertReplay(db, key, (Long) entry.getValue());
            }

            SharedPreferences consentPrefs = appContext.getSharedPreferences(
                    "rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE);
            for (Map.Entry<String, ?> entry : consentPrefs.getAll().entrySet()) {
                String key = entry.getKey();
                if (!key.startsWith("task.")) continue;
                if (!(entry.getValue() instanceof String))
                    throw new IllegalStateException("Malformed legacy consent entry: " + key);
                String[] parts = ((String) entry.getValue()).split(":", -1);
                String suffix = key.substring("task.".length());
                int split = suffix.indexOf('.');
                if (split != 64 || parts.length != 2 || !validFingerprint(suffix.substring(0, split))
                        || !validTaskId(suffix.substring(split + 1)))
                    throw new IllegalStateException("Malformed legacy consent key/value: " + key);
                long expiry;
                try { expiry = Long.parseLong(parts[1]); }
                catch (NumberFormatException malformed) {
                    throw new IllegalStateException("Malformed legacy consent expiry: " + key, malformed);
                }
                if (expiry <= 0 || !isKnownState(parts[0]))
                    throw new IllegalStateException("Malformed legacy consent state: " + key);
                android.content.ContentValues values = new android.content.ContentValues();
                values.put("admin_fingerprint", suffix.substring(0, split));
                values.put("task_id", suffix.substring(split + 1));
                values.put("state", parts[0]);
                values.put("expires_at_ms", expiry);
                db.insertWithOnConflict(CONSENT, null, values, SQLiteDatabase.CONFLICT_IGNORE);
            }
            android.content.ContentValues marker = new android.content.ContentValues();
            marker.put("meta_key", "legacy_shared_preferences_migrated_v1");
            marker.put("meta_value", "true");
            db.insertOrThrow(META, null, marker);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static boolean isKnownState(String state) {
        try { DiagnosticTaskConsentStore.State.valueOf(state); return true; }
        catch (RuntimeException invalid) { return false; }
    }
    private boolean hasMigrationMarker(SQLiteDatabase db) {
        try (Cursor cursor = db.query(META, new String[]{"meta_value"},
                "meta_key=?", new String[]{"legacy_shared_preferences_migrated_v1"},
                null, null, null, "1")) {
            return cursor.moveToFirst() && "true".equals(cursor.getString(0));
        }
    }
    private static void insertReplay(SQLiteDatabase db, String key, long expiry) {
        android.content.ContentValues values = new android.content.ContentValues();
        values.put("replay_key", key);
        values.put("expires_at_ms", expiry);
        db.insertOrThrow(REPLAY, null, values);
    }
    private static boolean existsReplay(SQLiteDatabase db, String key) {
        try (Cursor cursor = db.query(REPLAY, new String[]{"replay_key"},
                "replay_key=?", new String[]{key}, null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }
    private static boolean existsConsent(SQLiteDatabase db, String fingerprint, String taskId) {
        try (Cursor cursor = db.query(CONSENT, new String[]{"task_id"},
                "admin_fingerprint=? AND task_id=?", new String[]{fingerprint, taskId},
                null, null, null, "1")) {
            return cursor.moveToFirst();
        }
    }
    private static long count(SQLiteDatabase db, String sql, String[] args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }
    private static int pruneExpired(SQLiteDatabase db, long now) {
        int replay = db.delete(REPLAY, "expires_at_ms<=?", new String[]{String.valueOf(now)});
        int consent = db.delete(CONSENT, "expires_at_ms<=?", new String[]{String.valueOf(now)});
        return replay + consent;
    }
    private static String taskReplayKey(DiagnosticTaskEnvelope envelope) {
        return "task." + digest(envelope.adminKeyFingerprint + "\0" + envelope.taskId);
    }
    private static String nonceReplayKey(DiagnosticTaskEnvelope envelope) {
        return "nonce." + digest(envelope.adminKeyFingerprint + "\0" + envelope.nonce);
    }
    private static String digest(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(64);
            for (byte b : bytes) out.append(String.format(Locale.US, "%02x", b & 0xff));
            return out.toString();
        } catch (Exception impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
    private static boolean validFingerprint(String value) {
        return value != null && value.matches("[0-9a-f]{64}");
    }
    private static boolean validTaskId(String value) {
        return value != null && value.matches("[A-Za-z0-9_.-]{1,80}");
    }
}