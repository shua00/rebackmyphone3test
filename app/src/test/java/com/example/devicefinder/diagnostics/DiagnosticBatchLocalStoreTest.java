package com.example.devicefinder.diagnostics;

import android.content.Context;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticBatchLocalStoreTest {
    private Context context;
    private DiagnosticBatchLocalStore store;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_batch_spool.db");
        store = new DiagnosticBatchLocalStore(context);
    }

    @After public void tearDown() {
        if (store != null) store.close();
        context.deleteDatabase("diagnostic_batch_spool.db");
    }

    private DiagnosticBatchEnvelope event(long createdAt) {
        return DiagnosticBatchEnvelope.create("batch-store", "run-store", "participant-store",
                System.nanoTime(), createdAt, "{\"featureId\":\"diagnostics\",\"cases\":[]}");
    }

    @Test public void pendingOutboundIsNeverEvictedAndFullQueueFailsExplicitly() {
        long now = System.currentTimeMillis();
        for (int i = 0; i < DiagnosticBatchLocalStore.MAX_PENDING_OUTBOUND; i++) {
            store.enqueue(event(now - DiagnosticBatchLocalStore.RETENTION_MS * 2));
        }
        try {
            store.enqueue(event(now));
            fail("full pending queue must reject a new report");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("queue is full"));
        }
        assertEquals(DiagnosticBatchLocalStore.MAX_PENDING_OUTBOUND,
                store.pending(DiagnosticBatchLocalStore.MAX_PENDING_OUTBOUND).size());
    }

    @Test public void inboxIsBoundedAndDuplicateEventsRemainIdempotent() {
        long now = System.currentTimeMillis();
        DiagnosticBatchEnvelope first = event(now);
        assertTrue(store.acceptIncoming(first));
        assertFalse(store.acceptIncoming(first));
        for (int i = 1; i < DiagnosticBatchLocalStore.MAX_INBOX_EVENTS + 1; i++) {
            store.acceptIncoming(event(now + i));
        }
        try (android.database.Cursor cursor = store.getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM diagnostic_events WHERE direction='in'", null)) {
            assertTrue(cursor.moveToFirst());
            assertEquals(DiagnosticBatchLocalStore.MAX_INBOX_EVENTS, cursor.getInt(0));
        }
    }


    @Test public void inboxInsertFailureRollsBackAndRetryIsDeduplicated() {
        DiagnosticBatchEnvelope incoming = event(System.currentTimeMillis());
        store.getWritableDatabase().execSQL(
                "CREATE TRIGGER fail_inbox_insert BEFORE INSERT ON diagnostic_events "
                + "WHEN NEW.direction='in' BEGIN SELECT RAISE(ABORT, 'injected inbox write failure'); END");
        try {
            store.acceptIncoming(incoming);
            fail("injected inbox persistence failure must escape receive store");
        } catch (android.database.SQLException expected) {
            assertTrue(expected.getMessage().contains("injected inbox write failure"));
        }
        assertTrue("failed transaction must not expose or retain an inbox row",
                store.received("batch-store", 10).isEmpty());

        store.getWritableDatabase().execSQL("DROP TRIGGER fail_inbox_insert");
        assertTrue(store.acceptIncoming(incoming));
        assertFalse("redelivery after durable insert must be deduplicated",
                store.acceptIncoming(incoming));
        assertEquals(1, store.received("batch-store", 10).size());
    }

    @Test public void retentionDeletesOnlyInboxAndDeliveredOutbound() {
        long old = System.currentTimeMillis() - DiagnosticBatchLocalStore.RETENTION_MS - 1000;
        DiagnosticBatchEnvelope pending = event(old);
        DiagnosticBatchEnvelope delivered = event(old);
        DiagnosticBatchEnvelope inbox = event(old);
        store.enqueue(pending);
        store.enqueue(delivered);
        store.markDelivered(delivered.eventId);
        assertEquals(1, store.pruneExpiredReports());
        assertTrue(store.acceptIncoming(inbox));
        assertEquals(1, store.pruneExpiredReports());
        assertEquals(1, store.pending(10).size());
        assertEquals(0, store.received("batch-store", 10).size());
    }
    @Test public void inboxCapacityEvictsExactlyTheOldestInboxEvent() {
        long now = System.currentTimeMillis();
        DiagnosticBatchEnvelope oldest = event(now);
        assertTrue(store.acceptIncoming(oldest));
        for (int i = 1; i <= DiagnosticBatchLocalStore.MAX_INBOX_EVENTS; i++)
            assertTrue(store.acceptIncoming(event(now + i)));
        try (android.database.Cursor cursor = store.getReadableDatabase().rawQuery(
                "SELECT COUNT(*), MIN(created_at_ms) FROM diagnostic_events WHERE direction='in'", null)) {
            assertTrue(cursor.moveToFirst());
            assertEquals(DiagnosticBatchLocalStore.MAX_INBOX_EVENTS, cursor.getInt(0));
            assertEquals("oldest row is evicted; next-oldest becomes the minimum",
                    now + 1, cursor.getLong(1));
        }
        assertFalse("the oldest event must no longer be present",
                store.received("batch-store", 256).stream()
                        .anyMatch(item -> item.eventId.equals(oldest.eventId)));
    }
    @Test public void retentionUsesInjectedClockAndStrictlyKeepsExactCutoff() {
        store.close();
        final long retention = DiagnosticBatchLocalStore.RETENTION_MS;
        final long now = retention + 5000L;
        store = new DiagnosticBatchLocalStore(context, new DiagnosticBatchLocalStore.TimeSource() {
            @Override public long now() { return now; }
        });
        DiagnosticBatchEnvelope expiredInbox = event(4999L);
        DiagnosticBatchEnvelope exactInbox = event(5000L);
        DiagnosticBatchEnvelope freshInbox = event(5001L);
        assertTrue(store.acceptIncoming(exactInbox));
        assertTrue(store.acceptIncoming(freshInbox));
        DiagnosticBatchEnvelope expiredDelivered = event(4999L);
        DiagnosticBatchEnvelope exactDelivered = event(5000L);
        DiagnosticBatchEnvelope expiredPending = event(4999L);
        store.enqueue(expiredDelivered);
        store.markDelivered(expiredDelivered.eventId);
        store.enqueue(exactDelivered);
        store.markDelivered(exactDelivered.eventId);
        store.enqueue(expiredPending);
        assertTrue(store.acceptIncoming(expiredInbox));
        assertEquals(1, store.pruneExpiredReports());
        assertEquals(2, store.received("batch-store", 10).size());
        assertEquals(1, store.pending(10).size());
        assertFalse(store.pending(10).stream().anyMatch(item -> item.eventId.equals(expiredDelivered.eventId)));
        assertTrue(store.pending(10).stream().anyMatch(item -> item.eventId.equals(expiredPending.eventId)));
    }

    @Test public void inboxEventIdRemainsDeduplicatedAfterStoreRecreation() {
        DiagnosticBatchEnvelope incoming = event(System.currentTimeMillis());
        assertTrue(store.acceptIncoming(incoming));
        assertEquals(1, store.received("batch-store", 10).size());
        store.close();
        store = new DiagnosticBatchLocalStore(context);
        assertFalse("durably stored event must remain a duplicate after store recreation",
                store.acceptIncoming(incoming));
        assertEquals(1, store.received("batch-store", 10).size());
    }
}
