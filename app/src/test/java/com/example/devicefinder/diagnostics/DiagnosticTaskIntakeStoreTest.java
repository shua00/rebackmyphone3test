package com.example.devicefinder.diagnostics;

import android.content.Context;
import android.content.SharedPreferences;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticTaskIntakeStoreTest {
    private static final long NOW = 1800000000100L;
    private static final long EXPIRY = 1800000600000L;
    private static final String FP = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    private DiagnosticTaskEnvelope task(String id, String nonce) {
        return new DiagnosticTaskEnvelope(id, FP, Arrays.asList("phone-a"),
                Arrays.asList("android.runtime"), 1800000000000L, EXPIRY, nonce);
    }

    private Context context() {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_task_intake.db");
        context.getSharedPreferences("rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE)
                .edit().clear().commit();
        context.getSharedPreferences("rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE)
                .edit().clear().commit();
        return context;
    }

    private DiagnosticTaskIntakeStore failing(Context context, int point) {
        return new DiagnosticTaskIntakeStore(context,
                () -> NOW,
                new DiagnosticTaskIntakeStore.FailureInjector() {
                    @Override public void afterTaskReplayInsert() {
                        if (point == 1) throw new IllegalStateException("injected task replay failure");
                    }
                    @Override public void afterNonceReplayInsert() {
                        if (point == 2) throw new IllegalStateException("injected nonce replay failure");
                    }
                    @Override public void beforeConsentInsert() {
                        if (point == 3) throw new IllegalStateException("injected consent failure");
                    }
                });
    }

    @Test public void everyInjectedFailureRollsBackReplayAndConsentTogether() {
        for (int point = 1; point <= 3; point++) {
            Context context = context();
            DiagnosticTaskIntakeStore store = failing(context, point);
            try {
                store.acceptOnceAndRegisterPending(task("rollback-" + point,
                        "AAAAAAAAAAAAAAAAAAAAA" + point), NOW);
                fail("expected injected failure at point " + point);
            } catch (IllegalStateException expected) { }
            assertEquals("no replay rows may survive rollback", 0, store.replayEntryCount());
            assertEquals("no consent row may survive rollback", 0, store.consentEntryCount());
            store.close();
        }
    }

    @Test public void capacityRejectionDoesNotConsumeReplayAndRetryCanSucceed() {
        Context context = context();
        SharedPreferences legacy = context.getSharedPreferences(
                "rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = legacy.edit();
        for (int i = 0; i < 64; i++)
            editor.putString("task." + FP + ".occupied-" + i, "PENDING:" + EXPIRY);
        assertTrue(editor.commit());

        DiagnosticTaskIntakeStore store = new DiagnosticTaskIntakeStore(context);
        DiagnosticTaskEnvelope incoming = task("capacity-retry", "BBBBBBBBBBBBBBBBBBBBBB");
        assertFalse(store.acceptOnceAndRegisterPending(incoming, NOW));
        assertEquals(0, store.replayEntryCount());
        assertNull(store.getState(FP, incoming.taskId, NOW));

        assertTrue(store.reject(FP, "occupied-0", NOW));
        assertTrue("same signed task must be retryable after capacity is released",
                store.acceptOnceAndRegisterPending(incoming, NOW));
        assertEquals(2, store.replayEntryCount());
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                store.getState(FP, incoming.taskId, NOW));
    }

    @Test public void concurrentStoreInstancesAdmitAtMostOneDuplicateTask() throws Exception {
        Context context = context();
        DiagnosticTaskIntakeStore first = new DiagnosticTaskIntakeStore(context);
        DiagnosticTaskIntakeStore second = new DiagnosticTaskIntakeStore(context);
        DiagnosticTaskEnvelope incoming = task("same-task", "CCCCCCCCCCCCCCCCCCCCCC");
        CountDownLatch ready = new CountDownLatch(2), start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Boolean> a = pool.submit(() -> {
                ready.countDown(); start.await();
                return first.acceptOnceAndRegisterPending(incoming, NOW);
            });
            java.util.concurrent.Future<Boolean> b = pool.submit(() -> {
                ready.countDown(); start.await();
                return second.acceptOnceAndRegisterPending(incoming, NOW);
            });
            assertTrue(ready.await(3, TimeUnit.SECONDS));
            start.countDown();
            assertTrue(a.get(5, TimeUnit.SECONDS) != b.get(5, TimeUnit.SECONDS));
            assertEquals(2, first.replayEntryCount());
            assertEquals(1, first.consentEntryCount());
        } finally {
            start.countDown(); pool.shutdownNow(); first.close(); second.close();
        }
    }

    @Test public void legacyReplayAndConsentPreferencesMigrateIdempotently() {
        Context context = context();
        context.getSharedPreferences("rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE)
                .edit().putLong("task.legacy", EXPIRY).putLong("nonce.legacy", EXPIRY).commit();
        context.getSharedPreferences("rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE)
                .edit().putString("task." + FP + ".legacy-task", "APPROVED:" + EXPIRY).commit();

        DiagnosticTaskIntakeStore first = new DiagnosticTaskIntakeStore(context);
        assertEquals(2, first.replayEntryCount());
        assertEquals(DiagnosticTaskConsentStore.State.APPROVED,
                first.getState(FP, "legacy-task", NOW));
        first.close();

        DiagnosticTaskIntakeStore reopened = new DiagnosticTaskIntakeStore(context);
        assertEquals(2, reopened.replayEntryCount());
        assertEquals(1, reopened.consentEntryCount());
        assertEquals("legacy SharedPreferences must remain available as migration backup",
                EXPIRY, context.getSharedPreferences("rescue2_diagnostic_task_replay_v1",
                        Context.MODE_PRIVATE).getLong("task.legacy", 0));
        reopened.close();
    }

    @Test public void noTimestampIntakeUsesInjectedClock() {
        Context context = context();
        DiagnosticTaskIntakeStore store = new DiagnosticTaskIntakeStore(context,
                () -> NOW,
                new DiagnosticTaskIntakeStore.FailureInjector() {
                    @Override public void afterTaskReplayInsert() {}
                    @Override public void afterNonceReplayInsert() {}
                    @Override public void beforeConsentInsert() {}
                });
        DiagnosticTaskEnvelope incoming = task("injected-clock", "DDDDDDDDDDDDDDDDDDDDDD");
        assertTrue(store.acceptOnceAndRegisterPending(incoming));
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                store.getState(FP, incoming.taskId, NOW));
        store.close();
    }


    @Test public void distinctTaskIdsCannotReuseTheSameNonce() {
        Context context = context();
        DiagnosticTaskIntakeStore store = new DiagnosticTaskIntakeStore(context);
        DiagnosticTaskEnvelope first = task("nonce-owner", "EEEEEEEEEEEEEEEEEEEEEE");
        DiagnosticTaskEnvelope second = task("nonce-reuse", "EEEEEEEEEEEEEEEEEEEEEE");
        assertTrue(store.acceptOnceAndRegisterPending(first, NOW));
        assertFalse("a different taskId must not reuse an already consumed nonce",
                store.acceptOnceAndRegisterPending(second, NOW));
        assertEquals(2, store.replayEntryCount());
        assertEquals(1, store.consentEntryCount());
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                store.getState(FP, first.taskId, NOW));
        assertNull(store.getState(FP, second.taskId, NOW));
        store.close();
    }

    @Test public void malformedLegacyMigrationRollsBackAndCanRetryAfterRepair() {
        Context context = context();
        context.getSharedPreferences("rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE)
                .edit().putLong("task.legacy-retry", EXPIRY).putLong("nonce.legacy-retry", EXPIRY).commit();
        SharedPreferences consent = context.getSharedPreferences(
                "rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE);
        consent.edit().putString("task." + FP + ".legacy-retry", "NOT_A_VALID_STATE:" + EXPIRY).commit();

        try {
            new DiagnosticTaskIntakeStore(context);
            fail("malformed legacy state must fail migration closed");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("Malformed legacy consent state"));
        }

        // Repair the source preferences. A successful second attempt proves the failed
        // migration did not commit replay rows or the migration-complete marker.
        consent.edit().putString("task." + FP + ".legacy-retry",
                "APPROVED:" + EXPIRY).commit();
        DiagnosticTaskIntakeStore recovered = new DiagnosticTaskIntakeStore(context);
        assertEquals(2, recovered.replayEntryCount());
        assertEquals(1, recovered.consentEntryCount());
        assertEquals(DiagnosticTaskConsentStore.State.APPROVED,
                recovered.getState(FP, "legacy-retry", NOW));
        recovered.close();
    }

    @Test public void migratesRealLegacyReplayStoreKeysAndBlocksTheSameTask() {
        Context context = context();
        DiagnosticTaskEnvelope legacyTask = task("legacy-real-format", "FFFFFFFFFFFFFFFFFFFFFF");
        DiagnosticTaskReplayStore legacyReplay = new DiagnosticTaskReplayStore(context);
        assertTrue("legacy ReplayStore must first persist its historical key format",
                legacyReplay.acceptOnce(legacyTask, NOW));
        context.getSharedPreferences("rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE)
                .edit().putString("task." + FP + "." + legacyTask.taskId,
                        "APPROVED:" + EXPIRY).commit();

        DiagnosticTaskIntakeStore migrated = new DiagnosticTaskIntakeStore(context);
        assertEquals("legacy task and nonce digests must both be imported",
                2, migrated.replayEntryCount());
        assertEquals(DiagnosticTaskConsentStore.State.APPROVED,
                migrated.getState(FP, legacyTask.taskId, NOW));
        assertFalse("a task accepted by the old store must remain replay-protected after migration",
                migrated.acceptOnceAndRegisterPending(legacyTask, NOW));
        assertEquals(2, migrated.replayEntryCount());
        assertEquals(1, migrated.consentEntryCount());
        migrated.close();
    }
}
