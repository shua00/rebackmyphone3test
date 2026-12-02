package com.example.devicefinder.diagnostics;

import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.util.Arrays;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticTaskReplayStoreTest {
    private DiagnosticTaskEnvelope task(String taskId, String nonce, long created, long expiry) {
        char[] chars = new char[64];
        Arrays.fill(chars, 'a');
        return new DiagnosticTaskEnvelope(taskId, new String(chars),
                Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                created, expiry, nonce);
    }

    @Test public void persistsTaskAndNonceReplayProtectionAndPrunesExpiredEntries() {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        DiagnosticTaskReplayStore first = new DiagnosticTaskReplayStore(context);
        DiagnosticTaskEnvelope original = task("task-01", "AAAAAAAAAAAAAAAAAAAAAA",
                1800000000000L, 1800000600000L);
        assertTrue(first.acceptOnce(original, 1800000000100L));
        assertFalse(first.acceptOnce(original, 1800000000101L));

        DiagnosticTaskReplayStore afterRestart = new DiagnosticTaskReplayStore(context);
        DiagnosticTaskEnvelope reusedNonce = task("task-02", "AAAAAAAAAAAAAAAAAAAAAA",
                1800000000000L, 1800000600000L);
        assertFalse(afterRestart.acceptOnce(reusedNonce, 1800000000200L));
        DiagnosticTaskEnvelope reusedTaskId = task("task-01", "BBBBBBBBBBBBBBBBBBBBBB",
                1800000000000L, 1800000600000L);
        assertFalse(afterRestart.acceptOnce(reusedTaskId, 1800000000200L));

        // The same task ID and nonce may be reused only after the previous task's expiry.
        DiagnosticTaskEnvelope reusedAfterExpiry = task("task-01", "AAAAAAAAAAAAAAAAAAAAAA",
                1800003600000L, 1800004200000L);
        assertTrue(afterRestart.acceptOnce(reusedAfterExpiry, 1800003600100L));
    }
    @Test public void concurrentStoreInstancesOnlyOneConsumesSameTask() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        android.content.SharedPreferences backing = context.getSharedPreferences(
                "rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE);
        backing.edit().clear().commit();
        BarrierSharedPreferences barrier = new BarrierSharedPreferences(backing);
        DiagnosticTaskReplayStore first = new DiagnosticTaskReplayStore(barrier);
        DiagnosticTaskReplayStore second = new DiagnosticTaskReplayStore(barrier);
        DiagnosticTaskEnvelope incoming = task("cross-instance", "FFFFFFFFFFFFFFFFFFFFFF",
                1800000000000L, 1800000600000L);
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Boolean> a = pool.submit(() -> {
                ready.countDown(); start.await(); return first.acceptOnce(incoming, 1800000000100L);
            });
            java.util.concurrent.Future<Boolean> b = pool.submit(() -> {
                ready.countDown(); start.await(); return second.acceptOnce(incoming, 1800000000100L);
            });
            assertTrue(ready.await(3, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            boolean acceptedA = a.get(3, java.util.concurrent.TimeUnit.SECONDS);
            boolean acceptedB = b.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue("exactly one Store instance may consume a task and nonce", acceptedA != acceptedB);
            assertEquals(2, backing.getAll().size());
        } finally {
            start.countDown(); pool.shutdownNow(); backing.edit().clear().commit();
        }
    }


    @Test public void capacityCountsBothTaskAndNonceEntriesWithoutOverflow() {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        DiagnosticTaskReplayStore store = new DiagnosticTaskReplayStore(context);
        long expiry = 1800000600000L;
        android.content.SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i < 1022; i++) editor.putLong("task.capacity-" + i, expiry);
        assertTrue(editor.commit());
        assertTrue("1022 existing entries plus task+nonce must fit exactly",
                store.acceptOnce(task("capacity-fit", "CCCCCCCCCCCCCCCCCCCCCC",
                        1800000000000L, expiry), 1800000000100L));
        assertEquals(1024, prefs.getAll().size());
        prefs.edit().clear().commit();
        editor = prefs.edit();
        for (int i = 0; i < 1023; i++) editor.putLong("task.capacity-" + i, expiry);
        assertTrue(editor.commit());
        assertFalse("1023 existing entries plus two new entries must fail closed",
                store.acceptOnce(task("capacity-over", "DDDDDDDDDDDDDDDDDDDDDD",
                        1800000000000L, expiry), 1800000000100L));
        assertEquals("failed admission must not exceed the configured ledger bound",
                1023, prefs.getAll().size());
        prefs.edit().clear().commit();
    }
}
