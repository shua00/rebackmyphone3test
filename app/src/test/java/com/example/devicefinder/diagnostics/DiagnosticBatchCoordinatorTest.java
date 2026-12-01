package com.example.devicefinder.diagnostics;

import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticBatchCoordinatorTest {
    private static final class MemoryStore implements DiagnosticBatchCoordinator.Store {
        final List<DiagnosticBatchEnvelope> out = new ArrayList<>();
        final List<DiagnosticBatchEnvelope> in = new ArrayList<>();
        final Set<String> delivered = new HashSet<>();
        boolean failNextMarkDelivered;
        @Override public void enqueue(DiagnosticBatchEnvelope e) { out.add(e); }
        @Override public List<DiagnosticBatchEnvelope> pending(int n) {
            List<DiagnosticBatchEnvelope> result = new ArrayList<>();
            for (DiagnosticBatchEnvelope e : out) if (!delivered.contains(e.eventId) && result.size() < n) result.add(e);
            return result;
        }
        @Override public void markDelivered(String id) {
            if (failNextMarkDelivered) {
                failNextMarkDelivered = false;
                throw new IllegalStateException("simulated crash before delivery checkpoint");
            }
            delivered.add(id);
        }
        @Override public boolean acceptIncoming(DiagnosticBatchEnvelope e) {
            for (DiagnosticBatchEnvelope old : in) if (old.eventId.equals(e.eventId)) return false;
            in.add(e); return true;
        }
        @Override public List<DiagnosticBatchEnvelope> received(String batch, int n) {
            List<DiagnosticBatchEnvelope> result = new ArrayList<>();
            for (DiagnosticBatchEnvelope e : in) if (batch.equals(e.batchId) && result.size() < n) result.add(e);
            return result;
        }
    }

    private DiagnosticBatchEnvelope envelope(String participant) {
        return DiagnosticBatchEnvelope.create("batch-1", "run-1", participant, 1, 1000,
                "{\"featureId\":\"lan\",\"cases\":[]}");
    }

    @Test public void reportIsPersistedBeforeUnavailableTransportAndCanBeRetried() {
        MemoryStore store = new MemoryStore();
        final boolean[] online = {false};
        DiagnosticBatchCoordinator.Transport transport = e -> {
            if (!online[0]) throw new java.io.IOException("offline");
        };
        DiagnosticBatchCoordinator coordinator = new DiagnosticBatchCoordinator(
                "batch-1", store, transport, (b, p) -> true, () -> 2000);
        DiagnosticBatchEnvelope event = envelope("participant-a");
        coordinator.submit(event);
        assertEquals(1, store.pending(10).size());
        online[0] = true;
        assertEquals(1, coordinator.flush(10));
        assertTrue(store.pending(10).isEmpty());
    }

    @Test public void receiveRejectsUnexpectedParticipantAndWrongBatch() {
        MemoryStore store = new MemoryStore();
        DiagnosticBatchCoordinator coordinator = new DiagnosticBatchCoordinator(
                "batch-1", store, null, (b, p) -> "participant-a".equals(p), () -> 2000);
        assertEquals(DiagnosticBatchCoordinator.ReceiveResult.Status.UNEXPECTED_PARTICIPANT,
                coordinator.receive(envelope("participant-b")).status);
        DiagnosticBatchEnvelope wrong = DiagnosticBatchEnvelope.create(
                "batch-2", "run-1", "participant-a", 1, 1000, "{}");
        assertEquals(DiagnosticBatchCoordinator.ReceiveResult.Status.WRONG_BATCH,
                coordinator.receive(wrong).status);
        assertTrue(store.in.isEmpty());
    }

    @Test public void incomingEventsAreIdempotentAndReportsRemainBatchScoped() {
        MemoryStore store = new MemoryStore();
        DiagnosticBatchCoordinator coordinator = new DiagnosticBatchCoordinator(
                "batch-1", store, null, (b, p) -> true, () -> 2000);
        DiagnosticBatchEnvelope event = envelope("participant-a");
        assertEquals(DiagnosticBatchCoordinator.ReceiveResult.Status.ACCEPTED,
                coordinator.receive(event).status);
        assertEquals(DiagnosticBatchCoordinator.ReceiveResult.Status.DUPLICATE,
                coordinator.receive(event).status);
        assertEquals(1, coordinator.getReceivedReports(10).size());
    }


    @Test public void receiverDeduplicatesWhenSenderRetriesAfterDeliveryCheckpointFailure() {
        final MemoryStore senderStore = new MemoryStore();
        final MemoryStore receiverStore = new MemoryStore();
        final DiagnosticBatchEnvelope event = envelope("participant-a");
        final DiagnosticBatchCoordinator receiver = new DiagnosticBatchCoordinator(
                "batch-1", receiverStore, null, (b, p) -> true, () -> 2000);
        final int[] sends = {0};
        DiagnosticBatchCoordinator firstProcess = new DiagnosticBatchCoordinator(
                "batch-1", senderStore, e -> {
                    sends[0]++;
                    assertEquals(DiagnosticBatchCoordinator.ReceiveResult.Status.ACCEPTED,
                            receiver.receive(e).status);
                }, (b, p) -> true, () -> 2000);
        senderStore.failNextMarkDelivered = true;
        firstProcess.submit(event);
        assertEquals("failed local checkpoint leaves event queued", 1,
                senderStore.pending(10).size());
        assertEquals("receiver committed the event before sender checkpoint failed", 1,
                receiver.getReceivedReports(10).size());

        // Recreate the sender coordinator over the same durable-store state after restart.
        DiagnosticBatchCoordinator restartedProcess = new DiagnosticBatchCoordinator(
                "batch-1", senderStore, e -> {
                    sends[0]++;
                    assertEquals("retry must retain the original eventId", event.eventId, e.eventId);
                    DiagnosticBatchCoordinator.ReceiveResult retryResult = receiver.receive(e);
                    assertEquals("receiver should deduplicate the already persisted eventId",
                            DiagnosticBatchCoordinator.ReceiveResult.Status.DUPLICATE, retryResult.status);
                }, (b, p) -> true, () -> 2000);
        assertEquals(1, restartedProcess.flush(10));
        assertEquals(2, sends[0]);
        assertTrue(senderStore.pending(10).isEmpty());
        assertEquals("receiver exposes one report despite at-least-once delivery", 1,
                receiver.getReceivedReports(10).size());
    }


    @Test public void sqliteSenderOutboxSurvivesReopenAndRetriesSameEventId() {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_batch_spool.db");
        final DiagnosticBatchLocalStore senderDb = new DiagnosticBatchLocalStore(context);
        final MemoryStore receiverStore = new MemoryStore();
        final DiagnosticBatchCoordinator receiver = new DiagnosticBatchCoordinator(
                "batch-1", receiverStore, null, (b, p) -> true, () -> 2000);
        final boolean[] failCheckpoint = {true};
        DiagnosticBatchCoordinator.Store failingSender = new DiagnosticBatchCoordinator.Store() {
            @Override public void enqueue(DiagnosticBatchEnvelope e) { senderDb.enqueue(e); }
            @Override public List<DiagnosticBatchEnvelope> pending(int n) { return senderDb.pending(n); }
            @Override public void markDelivered(String id) {
                if (failCheckpoint[0]) {
                    failCheckpoint[0] = false;
                    throw new IllegalStateException("simulated process loss before SQLite delivery checkpoint");
                }
                senderDb.markDelivered(id);
            }
            @Override public boolean acceptIncoming(DiagnosticBatchEnvelope e) {
                return senderDb.acceptIncoming(e);
            }
            @Override public List<DiagnosticBatchEnvelope> received(String b, int n) {
                return senderDb.received(b, n);
            }
        };
        final int[] sends = {0};
        DiagnosticBatchEnvelope event = envelope("participant-sqlite");
        DiagnosticBatchCoordinator firstProcess = new DiagnosticBatchCoordinator(
                "batch-1", failingSender, e -> {
                    sends[0]++;
                    assertEquals(DiagnosticBatchCoordinator.ReceiveResult.Status.ACCEPTED,
                            receiver.receive(e).status);
                }, (b, p) -> true, () -> 2000);
        firstProcess.submit(event);
        assertEquals(1, senderDb.pending(10).size());
        assertEquals(event.eventId, senderDb.pending(10).get(0).eventId);
        assertEquals(1, receiver.getReceivedReports(10).size());
        assertEquals(event.eventId, receiver.getReceivedReports(10).get(0).eventId);

        // Close/reopen the actual SQLite outbox, preserving only its committed database state.
        senderDb.close();
        final DiagnosticBatchLocalStore reopenedSenderDb = new DiagnosticBatchLocalStore(context);
        assertEquals("the already accepted receiver event remains unchanged while sender Outbox reopens",
                1, receiver.getReceivedReports(10).size());
        DiagnosticBatchCoordinator restartedProcess = new DiagnosticBatchCoordinator(
                "batch-1", reopenedSenderDb, e -> {
                    sends[0]++;
                    assertEquals("retried envelope must retain eventId", event.eventId, e.eventId);
                    assertEquals("retried envelope must retain batchId", event.batchId, e.batchId);
                    DiagnosticBatchCoordinator.ReceiveResult result = receiver.receive(e);
                    assertEquals("retry status=" + result.status + ", eventId=" + e.eventId
                                    + ", inbox=" + receiver.getReceivedReports(10).size(),
                            DiagnosticBatchCoordinator.ReceiveResult.Status.DUPLICATE, result.status);
                }, (b, p) -> true, () -> 2000);
        assertEquals(1, restartedProcess.flush(10));
        assertEquals(2, sends[0]);
        assertTrue(reopenedSenderDb.pending(10).isEmpty());
        assertEquals(1, receiver.getReceivedReports(10).size());
        reopenedSenderDb.close();
        context.deleteDatabase("diagnostic_batch_spool.db");
    }

    @Test public void envelopeRoundTripsAndRejectsOversizedPayload() throws Exception {
        DiagnosticBatchEnvelope original = envelope("participant-a");
        DiagnosticBatchEnvelope decoded = DiagnosticBatchEnvelope.fromJson(original.toJson());
        assertEquals(original.eventId, decoded.eventId);
        assertEquals(original.reportJson, decoded.reportJson);
        try {
            new DiagnosticBatchEnvelope("b", "e", "r", "p", 0, 1,
                    new String(new char[DiagnosticBatchEnvelope.MAX_REPORT_JSON_CHARS + 1]).replace((char) 0, 'x'));
            fail("oversized payload accepted");
        } catch (IllegalArgumentException expected) { }
    }
}
