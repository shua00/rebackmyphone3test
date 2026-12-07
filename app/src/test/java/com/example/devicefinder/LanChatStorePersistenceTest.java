package com.example.devicefinder;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanChatStorePersistenceTest {
    private static final String DB_NAME = "lan_p2p_delivery.db";
    private Context context;
    private LanChatStore store;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB_NAME);
        store = new LanChatStore(context);
    }

    @After
    public void tearDown() {
        if (store != null) {
            store.closeStore();
            store = null;
        }
        context.deleteDatabase(DB_NAME);
    }

    @Test
    public void knownOfflinePeersWithoutCurrentRoutesAreFrozenAndNeverExpandedAfterRestart() {
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("INSERT INTO lan_peers(peer_id,endpoint_ip,endpoint_port,last_seen_at,status) " +
                "VALUES(?,?,?,?,?)",
                new Object[]{"android-offline-route", "192.0.2.30", 8888, 100L, "offline"});
        db.execSQL("INSERT INTO lan_peers(peer_id,endpoint_ip,endpoint_port,last_seen_at,status) " +
                "VALUES(?,?,?,?,?)",
                new Object[]{"android-offline-no-route", "", 0, 90L, "offline"});

        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-offline-fixed", "desktop-peer", "offline recipient body",
                1234L, Collections.emptyMap()));
        List<LanChatStore.Target> initial = store.loadTargets("android-offline-fixed");
        assertEquals(2, initial.size());
        assertEquals("android-offline-no-route", initial.get(0).peerId);
        assertEquals("", initial.get(0).endpointIp);
        assertEquals("android-offline-route", initial.get(1).peerId);
        assertEquals("192.0.2.30", initial.get(1).endpointIp);

        store.closeStore();
        store = new LanChatStore(context);
        db = store.getWritableDatabase();
        db.execSQL("INSERT INTO lan_peers(peer_id,endpoint_ip,endpoint_port,last_seen_at,status) " +
                "VALUES(?,?,?,?,?)",
                new Object[]{"android-late-joiner", "192.0.2.31", 8888, 200L, "active"});

        List<LanChatStore.Target> afterRestart = store.loadTargets("android-offline-fixed");
        assertEquals(2, afterRestart.size());
        assertEquals("android-offline-no-route", afterRestart.get(0).peerId);
        assertEquals("android-offline-route", afterRestart.get(1).peerId);
        assertFalse(store.acknowledge("android-offline-fixed", "android-late-joiner"));
    }

    @Test
    public void lateCompatibilityCandidateCannotExpandExpiredDiscoveryWindow() {
        SQLiteDatabase db = store.getWritableDatabase();
        String messageId = "android-window-compatibility-expiry";
        assertTrue(store.enqueue(messageId, "desktop-peer", "window body", 1234L));

        long openDeadline = System.currentTimeMillis() + 60_000L;
        db.execSQL("INSERT INTO lan_outbox_targets(message_id,peer_id,status,last_endpoint) "
                + "VALUES(?,?,?,?)",
                new Object[]{messageId, "android-first-peer", "pending", "192.0.2.70:8888"});
        db.execSQL("UPDATE lan_outbox SET state='discovery_pending',delivery_deadline_ms=? "
                + "WHERE message_id=?", new Object[]{openDeadline, messageId});

        assertTrue("the first peer is part of the still-open recipient window",
                store.isDiscoveryPending(messageId));
        assertTrue("an additional authenticated candidate may join before the fixed deadline",
                store.setTargets(messageId, Collections.singletonList(
                        new LanChatStore.Target("android-window-peer", "pending", 0,
                                "192.0.2.71", 8888))));
        assertEquals(2, store.loadTargets(messageId).size());
        assertEquals("adding a candidate must not extend the original deadline", openDeadline,
                scalarLong(db, "SELECT delivery_deadline_ms FROM lan_outbox WHERE message_id=?",
                        messageId));

        long expiredDeadline = System.currentTimeMillis() - 1L;
        db.execSQL("UPDATE lan_outbox SET delivery_deadline_ms=? WHERE message_id=?",
                new Object[]{expiredDeadline, messageId});
        assertFalse("the fixed recipient window must now be closed",
                store.isDiscoveryPending(messageId));

        assertTrue("late cache-derived candidate is a durable no-op, not a storage retry",
                store.setTargets(messageId, Collections.singletonList(
                        new LanChatStore.Target("android-too-late", "pending", 0,
                                "192.0.2.72", 8888))));
        List<LanChatStore.Target> finalTargets = store.loadTargets(messageId);
        assertEquals(2, finalTargets.size());
        boolean latePeerFound = false;
        for (LanChatStore.Target target : finalTargets) {
            if ("android-too-late".equals(target.peerId)) latePeerFound = true;
        }
        assertFalse("late compatibility cache candidate must not become a recipient", latePeerFound);
        assertEquals("the original absolute deadline must remain unchanged", expiredDeadline,
                scalarLong(db, "SELECT delivery_deadline_ms FROM lan_outbox WHERE message_id=?",
                        messageId));
    }

    private static long scalarLong(SQLiteDatabase db, String sql, String argument) {
        Cursor cursor = db.rawQuery(sql, new String[]{argument});
        try {
            if (!cursor.moveToFirst()) throw new AssertionError("missing scalar query row");
            return cursor.getLong(0);
        } finally {
            cursor.close();
        }
    }

    @Test
    public void recentDeliverySummaryReflectsPartialAndCompleteDurableAcks() {
        Map<String, InetSocketAddress> routes = new java.util.LinkedHashMap<>();
        routes.put("android-a", new InetSocketAddress("192.0.2.10", 8888));
        routes.put("android-b", new InetSocketAddress("192.0.2.11", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-summary", "desktop-peer", "summary body", 1234L, routes));

        List<LanChatStore.DeliverySummary> summary = store.loadRecentDeliverySummaries(3);
        assertEquals(1, summary.size());
        assertEquals(2, summary.get(0).totalTargets);
        assertEquals(0, summary.get(0).ackedTargets);
        assertEquals("pending", summary.get(0).state);

        assertTrue(store.acknowledge("android-summary", "android-a"));
        summary = store.loadRecentDeliverySummaries(3);
        assertEquals(1, summary.get(0).ackedTargets);
        assertEquals(2, summary.get(0).totalTargets);
        assertEquals("pending", summary.get(0).state);

        assertTrue(store.acknowledge("android-summary", "android-b"));
        summary = store.loadRecentDeliverySummaries(3);
        assertEquals(2, summary.get(0).ackedTargets);
        assertEquals("delivered", summary.get(0).state);
    }

    @Test
    public void fixedRecipientOutboxAndAckSurviveCloseAndReopen() {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-a", new InetSocketAddress("192.0.2.10", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-restart-outbox", "desktop-peer", "durable body", 1234L, routes));
        List<LanChatStore.Target> initial = store.loadTargets("android-restart-outbox");
        assertEquals(1, initial.size());
        assertEquals("android-a", initial.get(0).peerId);

        assertTrue(store.markAttempt(
                "android-restart-outbox", "android-a", "192.0.2.10:8888", ""));
        assertTrue(store.recordSuccessfulSendEndpoint(
                "android-restart-outbox", "android-a", "192.0.2.10:8888"));
        store.closeStore();

        store = new LanChatStore(context);
        List<LanChatStore.PendingMessage> pending = store.loadPending(10);
        assertEquals(1, pending.size());
        assertEquals("android-restart-outbox", pending.get(0).messageId);
        assertEquals("durable body", pending.get(0).body);
        assertTrue(store.matchesExpectedAckEndpoint(
                "android-restart-outbox", "android-a", "192.0.2.10", 8888));
        assertTrue(store.acknowledge("android-restart-outbox", "android-a"));
        assertTrue(store.acknowledge("android-restart-outbox", "android-a"));
        store.closeStore();

        store = new LanChatStore(context);
        assertTrue(store.allTargetsAcked("android-restart-outbox"));
        assertEquals(0, store.loadPending(10).size());
        LanChatStore.AckProgress progress = store.getTargetAckProgress("android-restart-outbox");
        assertNotNull(progress);
        assertEquals(1, progress.totalTargets);
        assertEquals(1, progress.ackedTargets);
    }

    @Test
    public void perTargetRetryBudgetAllowsExactlyEightReservationsAndRejectsNinth() {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-budget-peer", new InetSocketAddress("192.0.2.40", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-budget-eight", "desktop-peer", "budget body", 1234L, routes));

        for (int attempt = 1; attempt <= LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS; attempt++) {
            // A changed endpoint represents a newly selected route and avoids
            // conflating the attempt cap with same-endpoint backoff timing.
            assertTrue("reservation " + attempt, store.markAttempt(
                    "android-budget-eight", "android-budget-peer",
                    "192.0.2." + (40 + attempt) + ":8888", ""));
        }
        assertFalse("ninth reservation must be rejected", store.markAttempt(
                "android-budget-eight", "android-budget-peer",
                "192.0.2.60:8888", ""));

        List<LanChatStore.Target> targets = store.loadTargets("android-budget-eight");
        assertEquals(1, targets.size());
        assertEquals(LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS, targets.get(0).attemptCount);
        Cursor outbox = store.getReadableDatabase().rawQuery(
                "SELECT state FROM lan_outbox WHERE message_id=?",
                new String[]{"android-budget-eight"});
        try {
            assertTrue(outbox.moveToFirst());
            assertEquals("retry_paused", outbox.getString(0));
        } finally {
            outbox.close();
        }
    }

    @Test
    public void exhaustedTargetDoesNotBlockAnotherRecipientsRetryOrAck() {
        Map<String, InetSocketAddress> routes = new java.util.LinkedHashMap<>();
        routes.put("android-exhausted-target", new InetSocketAddress("192.0.2.51", 8888));
        routes.put("android-live-target", new InetSocketAddress("192.0.2.52", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-target-isolation", "desktop-peer", "target isolation body", 1234L, routes));

        for (int attempt = 1; attempt <= LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS; attempt++) {
            assertTrue("exhausted target reservation " + attempt, store.markAttempt(
                    "android-target-isolation", "android-exhausted-target",
                    "192.0.2." + (51 + attempt) + ":8888", ""));
        }
        assertFalse("exhausted target must reject a ninth reservation", store.markAttempt(
                "android-target-isolation", "android-exhausted-target",
                "192.0.2.70:8888", ""));

        // The message remains dispatchable because the other fixed recipient still has budget.
        assertTrue("healthy recipient must retain its independent retry budget",
                store.markAttempt("android-target-isolation", "android-live-target",
                        "192.0.2.80:8888", ""));
        assertTrue(store.recordSuccessfulSendEndpoint(
                "android-target-isolation", "android-live-target", "192.0.2.80:8888"));
        assertEquals("pending", store.loadRecentDeliverySummaries(5).get(0).state);
        assertTrue("ACK from the healthy recipient must be accepted",
                store.acknowledge("android-target-isolation", "android-live-target"));

        List<LanChatStore.Target> targets = store.loadTargets("android-target-isolation");
        assertEquals(2, targets.size());
        for (LanChatStore.Target target : targets) {
            if ("android-exhausted-target".equals(target.peerId)) {
                assertEquals(LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS, target.attemptCount);
                assertFalse("acked".equals(target.status));
            } else if ("android-live-target".equals(target.peerId)) {
                assertEquals(1, target.attemptCount);
                assertEquals("acked", target.status);
            }
        }

        List<LanChatStore.DeliverySummary> summaries = store.loadRecentDeliverySummaries(5);
        assertEquals(1, summaries.size());
        assertEquals(1, summaries.get(0).ackedTargets);
        assertEquals(2, summaries.get(0).totalTargets);
        // Once the only remaining unacked target is exhausted, the aggregate
        // message state is retry_paused; the healthy target was still independently
        // dispatchable and its ACK was accepted above.
        assertEquals("retry_paused", summaries.get(0).state);
        Cursor outbox = store.getReadableDatabase().rawQuery(
                "SELECT state FROM lan_outbox WHERE message_id=?",
                new String[]{"android-target-isolation"});
        try {
            assertTrue(outbox.moveToFirst());
            assertEquals("retry_paused", outbox.getString(0));
        } finally {
            outbox.close();
        }
    }

    @Test
    public void peerRecoveryResetsOnlyExhaustedUnackedTargetAndHonorsCooldown() {
        Map<String, InetSocketAddress> routes = new java.util.LinkedHashMap<>();
        routes.put("android-already-acked", new InetSocketAddress("192.0.2.41", 8888));
        routes.put("android-exhausted", new InetSocketAddress("192.0.2.42", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-recovery-budget", "desktop-peer", "recovery body", 1234L, routes));
        assertTrue(store.acknowledge("android-recovery-budget", "android-already-acked"));

        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox_targets SET attempt_count=?,last_recovery_at_ms=0 " +
                        "WHERE message_id=? AND peer_id=?",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        "android-recovery-budget", "android-exhausted"});
        db.execSQL("UPDATE lan_outbox SET state='retry_paused' WHERE message_id=?",
                new Object[]{"android-recovery-budget"});

        long recoveryAt = 120_000L;
        int resumed = store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-exhausted", recoveryAt);
        assertTrue("one exhausted target should be reopened", resumed >= 1);

        List<LanChatStore.Target> targets = store.loadTargets("android-recovery-budget");
        assertEquals(2, targets.size());
        for (LanChatStore.Target target : targets) {
            if ("android-already-acked".equals(target.peerId)) {
                assertEquals("acked", target.status);
                assertEquals(0, target.attemptCount);
            } else if ("android-exhausted".equals(target.peerId)) {
                assertFalse("acked".equals(target.status));
                assertEquals(0, target.attemptCount);
            }
        }
        assertEquals("pending", store.loadRecentDeliverySummaries(5).get(0).state);

        assertEquals("repeated recovery callback inside cooldown must not reset again",
                0, store.resumeExhaustedRetriesForPeerRecoveryEvent(
                        "android-exhausted", recoveryAt + 1));
        targets = store.loadTargets("android-recovery-budget");
        for (LanChatStore.Target target : targets) {
            if ("android-exhausted".equals(target.peerId)) {
                assertEquals(0, target.attemptCount);
            }
            if ("android-already-acked".equals(target.peerId)) {
                assertEquals("acked", target.status);
            }
        }
    }

    @Test
    public void peerRecoveryResetsOnlyItsOwnExhaustedTargetInMultiRecipientMessage() {
        Map<String, InetSocketAddress> routes = new java.util.LinkedHashMap<>();
        routes.put("android-already-acked", new InetSocketAddress("192.0.2.91", 8888));
        routes.put("android-recovered-peer", new InetSocketAddress("192.0.2.92", 8888));
        routes.put("android-still-offline", new InetSocketAddress("192.0.2.93", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-peer-scoped-recovery", "desktop-peer",
                "peer scoped recovery body", 1234L, routes));
        assertTrue(store.acknowledge(
                "android-peer-scoped-recovery", "android-already-acked"));

        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox_targets SET attempt_count=?,last_recovery_at_ms=0 " +
                        "WHERE message_id=? AND peer_id IN (?,?)",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        "android-peer-scoped-recovery",
                        "android-recovered-peer", "android-still-offline"});
        db.execSQL("UPDATE lan_outbox SET state='retry_paused' WHERE message_id=?",
                new Object[]{"android-peer-scoped-recovery"});

        long firstRecoveryAt = 120_000L;
        assertTrue(store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-recovered-peer", firstRecoveryAt) >= 1);
        List<LanChatStore.Target> targets =
                store.loadTargets("android-peer-scoped-recovery");
        for (LanChatStore.Target target : targets) {
            if ("android-already-acked".equals(target.peerId)) {
                assertEquals("acked", target.status);
                assertEquals(0, target.attemptCount);
            } else if ("android-recovered-peer".equals(target.peerId)) {
                assertEquals(0, target.attemptCount);
                assertFalse("acked".equals(target.status));
            } else if ("android-still-offline".equals(target.peerId)) {
                assertEquals(LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        target.attemptCount);
                assertFalse("acked".equals(target.status));
            }
        }
        assertEquals("pending", store.loadRecentDeliverySummaries(5).get(0).state);

        // A's repeated callback is cooldown-limited; B remains exhausted and
        // cannot reserve a send merely because the shared message was reopened.
        assertEquals(0, store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-recovered-peer", firstRecoveryAt + 1));
        assertFalse(store.markAttempt("android-peer-scoped-recovery",
                "android-still-offline", "192.0.2.103:8888", ""));

        // A separate genuine recovery event for B opens only B's retry epoch.
        assertTrue(store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-still-offline", firstRecoveryAt + 60_001L) >= 1);
        assertTrue(store.markAttempt("android-peer-scoped-recovery",
                "android-still-offline", "192.0.2.104:8888", ""));
        targets = store.loadTargets("android-peer-scoped-recovery");
        for (LanChatStore.Target target : targets) {
            if ("android-already-acked".equals(target.peerId)) {
                assertEquals("acked", target.status);
                assertEquals(0, target.attemptCount);
            } else if ("android-recovered-peer".equals(target.peerId)) {
                assertEquals(0, target.attemptCount);
            } else if ("android-still-offline".equals(target.peerId)) {
                assertEquals(1, target.attemptCount);
            }
        }
    }

    @Test
    public void onePeerRecoveryEventResetsOnlyThatPeersTargetsAcrossMultipleMessages() {
        Map<String, InetSocketAddress> firstRoutes = new java.util.LinkedHashMap<>();
        firstRoutes.put("android-returning-peer", new InetSocketAddress("192.0.2.111", 8888));
        firstRoutes.put("android-unavailable-peer", new InetSocketAddress("192.0.2.112", 8888));
        Map<String, InetSocketAddress> secondRoutes = new java.util.LinkedHashMap<>();
        secondRoutes.put("android-returning-peer", new InetSocketAddress("192.0.2.113", 8888));
        secondRoutes.put("android-unavailable-peer", new InetSocketAddress("192.0.2.114", 8888));

        assertTrue(store.enqueueWithRecipientSnapshot(
                "peer-event-message-1", "desktop-peer", "first body", 1234L, firstRoutes));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "peer-event-message-2", "desktop-peer", "second body", 1235L, secondRoutes));
        assertTrue(store.acknowledge("peer-event-message-1", "android-returning-peer"));

        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox_targets SET attempt_count=?,last_recovery_at_ms=0 WHERE status!='acked'",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS});
        db.execSQL("UPDATE lan_outbox SET state='retry_paused' WHERE message_id IN (?,?)",
                new Object[]{"peer-event-message-1", "peer-event-message-2"});

        assertTrue(store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-returning-peer", 180_000L) >= 1);

        for (String messageId : new String[]{"peer-event-message-1", "peer-event-message-2"}) {
            for (LanChatStore.Target target : store.loadTargets(messageId)) {
                if ("android-returning-peer".equals(target.peerId)) {
                    if ("peer-event-message-1".equals(messageId)) {
                        assertEquals("acked", target.status);
                    } else {
                        assertFalse("acked".equals(target.status));
                        assertEquals(0, target.attemptCount);
                    }
                } else if ("android-unavailable-peer".equals(target.peerId)) {
                    assertEquals(LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                            target.attemptCount);
                    assertFalse("acked".equals(target.status));
                }
            }
        }

        // The recovered peer can reserve its second message, but cannot revive
        // its already-ACKed first target or the still-offline recipient.
        assertFalse(store.markAttempt("peer-event-message-1",
                "android-returning-peer", "192.0.2.115:8888", ""));
        assertTrue(store.markAttempt("peer-event-message-2",
                "android-returning-peer", "192.0.2.116:8888", ""));
        assertFalse(store.markAttempt("peer-event-message-2",
                "android-unavailable-peer", "192.0.2.117:8888", ""));

        assertEquals(0, store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-returning-peer", 180_001L));
        for (LanChatStore.Target target : store.loadTargets("peer-event-message-1")) {
            if ("android-returning-peer".equals(target.peerId)) {
                assertEquals("acked", target.status);
            }
        }
    }

    @Test
    public void peerRecoveryCooldownDeadlineSurvivesStoreRestart() {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-cooldown-peer", new InetSocketAddress("192.0.2.121", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "peer-recovery-cooldown-restart", "desktop-peer", "cooldown body", 1234L, routes));

        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox_targets SET attempt_count=?,last_recovery_at_ms=0 " +
                        "WHERE message_id=? AND peer_id=?",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        "peer-recovery-cooldown-restart", "android-cooldown-peer"});
        db.execSQL("UPDATE lan_outbox SET state='retry_paused' WHERE message_id=?",
                new Object[]{"peer-recovery-cooldown-restart"});

        assertTrue(store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-cooldown-peer", 120_000L) >= 1);
        assertEquals(180_000L, store.nextPeerRecoveryEventEligibleAtMs(
                "android-cooldown-peer", 150_000L));
        assertEquals(180_000L, store.nextRecoveryEventEligibleAtMs(150_000L));

        store.closeStore();
        store = new LanChatStore(context);

        // The cooldown is durable: recreating the Store must not turn a scheduler
        // wakeup into an immediate second recovery epoch.
        assertEquals(180_000L, store.nextPeerRecoveryEventEligibleAtMs(
                "android-cooldown-peer", 179_999L));
        assertEquals(0, store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-cooldown-peer", 179_999L));
        assertEquals(0, store.loadTargets("peer-recovery-cooldown-restart").get(0).attemptCount);

        // Exhaust the target again during the cooldown. Its persisted recovery timestamp
        // must still schedule the deadline even though the previous recovery reset its counter.
        db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox_targets SET attempt_count=? WHERE message_id=? AND peer_id=?",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        "peer-recovery-cooldown-restart", "android-cooldown-peer"});
        assertEquals(180_000L, store.nextPeerRecoveryEventEligibleAtMs(
                "android-cooldown-peer", 179_999L));
        assertEquals(180_000L, store.nextRecoveryEventEligibleAtMs(179_999L));

        assertTrue(store.resumeExhaustedRetriesForPeerRecoveryEvent(
                "android-cooldown-peer", 180_000L) >= 1);
        long nextPeerDeadline = store.nextPeerRecoveryEventEligibleAtMs(
                "android-cooldown-peer", 180_000L);
        assertEquals("peer cooldown deadline after second recovery", 240_000L, nextPeerDeadline);
        assertEquals(0, store.loadTargets("peer-recovery-cooldown-restart").get(0).attemptCount);
    }

    @Test
    public void discoveryRecoveryCooldownDeadlineSurvivesStoreRestart() {
        assertTrue(store.enqueue(
                "discovery-cooldown-restart", "desktop-peer", "discovery cooldown body", 1234L));
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET retry_attempt_count=?,last_event_retry_at_ms=0,state='retry_paused' " +
                        "WHERE message_id=?",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        "discovery-cooldown-restart"});

        assertTrue(store.resumeExhaustedRetriesForRecoveryEvent(120_000L) >= 1);
        assertEquals(180_000L, store.nextRecoveryEventEligibleAtMs(150_000L));

        store.closeStore();
        store = new LanChatStore(context);
        assertEquals(180_000L, store.nextRecoveryEventEligibleAtMs(179_999L));
        assertEquals(0, store.resumeExhaustedRetriesForRecoveryEvent(179_999L));
        assertEquals(0, store.getOutboxRetryAttemptCount("discovery-cooldown-restart"));

        // A discovery-only message can exhaust again before cooldown expiry; the persisted
        // last-event timestamp must continue to drive the scheduler after its counter reset.
        db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET retry_attempt_count=? WHERE message_id=?",
                new Object[]{LanChatStore.MAX_AUTOMATIC_RETRY_ATTEMPTS,
                        "discovery-cooldown-restart"});
        assertEquals(180_000L, store.nextRecoveryEventEligibleAtMs(179_999L));
        assertTrue(store.resumeExhaustedRetriesForRecoveryEvent(180_000L) >= 1);
        assertEquals(240_000L, store.nextRecoveryEventEligibleAtMs(180_000L));
    }

    @Test
    public void inboxCommitAndDisplayMarkerSurviveCloseAndReopen() {
        assertTrue(store.storeIncoming(
                "android-main", "desktop-peer", "android-inbox-restart",
                "persist before ACK", "Desktop", 1234L, "12:34:56"));
        assertFalse(store.isIncomingDisplayed(
                "android-main", "desktop-peer", "android-inbox-restart"));
        store.closeStore();

        store = new LanChatStore(context);
        List<LanChatStore.IncomingMessage> undisplayed =
                store.loadUndisplayedIncoming("android-main", 20);
        assertEquals(1, undisplayed.size());
        assertEquals("persist before ACK", undisplayed.get(0).body);
        assertTrue(store.storeIncoming(
                "android-main", "desktop-peer", "android-inbox-restart",
                "persist before ACK", "Desktop", 1234L, "12:34:56"));
        assertFalse(store.storeIncoming(
                "android-main", "desktop-peer", "android-inbox-restart",
                "tampered duplicate", "Desktop", 1234L, "12:34:56"));
        assertTrue(store.markIncomingDisplayed(
                "android-main", "desktop-peer", "android-inbox-restart"));
        store.closeStore();

        store = new LanChatStore(context);
        assertTrue(store.isIncomingDisplayed(
                "android-main", "desktop-peer", "android-inbox-restart"));
        assertEquals(0, store.loadUndisplayedIncoming("android-main", 20).size());
    }

    @Test
    public void versionEightTargetLedgerMigratesAttemptEndpointWithoutLosingSentEndpoint() {
        SQLiteDatabase legacy = context.openOrCreateDatabase(DB_NAME, Context.MODE_PRIVATE, null);
        legacy.execSQL("CREATE TABLE lan_outbox_targets (" +
                "message_id TEXT NOT NULL, peer_id TEXT NOT NULL, " +
                "status TEXT NOT NULL DEFAULT 'pending', attempt_count INTEGER NOT NULL DEFAULT 0, " +
                "last_attempt_at INTEGER NOT NULL DEFAULT 0, last_ack_at INTEGER NOT NULL DEFAULT 0, " +
                "last_endpoint TEXT NOT NULL DEFAULT '', last_sent_endpoint TEXT NOT NULL DEFAULT '', " +
                "last_error TEXT NOT NULL DEFAULT '', last_recovery_at_ms INTEGER NOT NULL DEFAULT 0, " +
                "PRIMARY KEY(message_id,peer_id))");
        legacy.execSQL("INSERT INTO lan_outbox_targets " +
                "(message_id,peer_id,last_endpoint,last_sent_endpoint) VALUES(?,?,?,?)",
                new Object[]{"legacy-message", "android-a", "192.0.2.10:8888", "192.0.2.10:8888"});
        legacy.setVersion(8);
        legacy.close();

        store = new LanChatStore(context);
        SQLiteDatabase migrated = store.getReadableDatabase();
        boolean hasAttemptEndpoint = false;
        Cursor columns = migrated.rawQuery("PRAGMA table_info(lan_outbox_targets)", null);
        try {
            int nameColumn = columns.getColumnIndex("name");
            while (columns.moveToNext()) {
                if ("last_attempt_endpoint".equals(columns.getString(nameColumn))) {
                    hasAttemptEndpoint = true;
                    break;
                }
            }
        } finally {
            columns.close();
        }
        assertTrue(hasAttemptEndpoint);

        Cursor row = migrated.rawQuery(
                "SELECT last_sent_endpoint,last_attempt_endpoint FROM lan_outbox_targets " +
                        "WHERE message_id=? AND peer_id=?",
                new String[]{"legacy-message", "android-a"});
        try {
            assertTrue(row.moveToFirst());
            assertEquals("192.0.2.10:8888", row.getString(0));
            assertEquals("", row.getString(1));
        } finally {
            row.close();
        }
    }

    @Test
    public void sqliteWriteFailuresRollbackAndRemainRetryable() {
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER reject_inbox_insert BEFORE INSERT ON lan_inbox " +
                "BEGIN SELECT RAISE(ABORT, 'injected inbox write failure'); END");
        assertFalse(store.storeIncoming(
                "android-main", "desktop-peer", "android-inbox-failure",
                "must not ACK before durable commit", "Desktop", 1234L, "12:34:56"));
        assertEquals(0, store.loadUndisplayedIncoming("android-main", 20).size());
        db.execSQL("DROP TRIGGER reject_inbox_insert");
        assertTrue(store.storeIncoming(
                "android-main", "desktop-peer", "android-inbox-failure",
                "must not ACK before durable commit", "Desktop", 1234L, "12:34:56"));

        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-a", new InetSocketAddress("192.0.2.10", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-write-failure", "desktop-peer", "retry after rollback", 1234L, routes));
        db.execSQL("CREATE TRIGGER reject_target_update BEFORE UPDATE ON lan_outbox_targets " +
                "BEGIN SELECT RAISE(ABORT, 'injected target write failure'); END");
        assertFalse(store.markAttempt(
                "android-write-failure", "android-a", "192.0.2.10:8888", ""));
        assertEquals(0, store.loadTargets("android-write-failure").get(0).attemptCount);
        db.execSQL("DROP TRIGGER reject_target_update");

        assertTrue(store.markAttempt(
                "android-write-failure", "android-a", "192.0.2.10:8888", ""));
        db.execSQL("CREATE TRIGGER reject_ack_update BEFORE UPDATE OF status ON lan_outbox_targets " +
                "BEGIN SELECT RAISE(ABORT, 'injected ACK write failure'); END");
        assertFalse(store.acknowledge("android-write-failure", "android-a"));
        assertFalse(store.allTargetsAcked("android-write-failure"));
        db.execSQL("DROP TRIGGER reject_ack_update");

        assertTrue(store.acknowledge("android-write-failure", "android-a"));
        assertTrue(store.allTargetsAcked("android-write-failure"));
    }

    @Test
    public void concurrentIdenticalInboxDeliveriesCommitExactlyOneDurableRow() throws Exception {
        final int workers = 6;
        final int deliveries = 12;
        final CountDownLatch ready = new CountDownLatch(workers);
        final CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            @SuppressWarnings("unchecked")
            Future<Boolean>[] results = new Future[deliveries];
            for (int i = 0; i < deliveries; i++) {
                results[i] = pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) return false;
                    return store.storeIncoming(
                            "android-main", "desktop-peer", "android-inbox-concurrent",
                            "same authenticated payload", "Desktop", 1234L, "12:34:56");
                });
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            for (Future<Boolean> result : results) {
                assertTrue(result.get(10, TimeUnit.SECONDS));
            }
        } finally {
            start.countDown();
            pool.shutdownNow();
        }

        List<LanChatStore.IncomingMessage> pending =
                store.loadUndisplayedIncoming("android-main", 20);
        assertEquals(1, pending.size());
        assertEquals("android-inbox-concurrent", pending.get(0).messageId);
        assertFalse(store.storeIncoming(
                "android-main", "desktop-peer", "android-inbox-concurrent",
                "different payload under reused message ID", "Desktop", 1234L, "12:34:56"));
        assertEquals(1, store.loadUndisplayedIncoming("android-main", 20).size());
    }

    @Test
    public void acknowledgementsCannotInventFixedRecipientsOrJoinClosedDiscovery() {
        assertTrue(store.enqueue(
                "android-ack-discovery", "desktop-peer", "discovery body", 1234L));
        assertFalse(store.acknowledge("android-ack-discovery", "android-late"));
        assertEquals(0, store.loadTargets("android-ack-discovery").size());

        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("android-ack-discovery"));
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET delivery_deadline_ms=1 WHERE message_id=?",
                new Object[]{"android-ack-discovery"});
        assertTrue(store.finalizeDiscoveryWindow("android-ack-discovery"));
        assertFalse(store.acknowledge("android-ack-discovery", "android-late"));
        assertEquals(0, store.loadTargets("android-ack-discovery").size());

        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-fixed", new InetSocketAddress("192.0.2.12", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-ack-fixed", "desktop-peer", "fixed recipients", 1234L, routes));
        assertFalse(store.acknowledge("android-ack-fixed", "android-late"));
        List<LanChatStore.Target> fixed = store.loadTargets("android-ack-fixed");
        assertEquals(1, fixed.size());
        assertEquals("android-fixed", fixed.get(0).peerId);
        assertTrue(store.acknowledge("android-ack-fixed", "android-fixed"));
        assertTrue(store.acknowledge("android-ack-fixed", "android-fixed"));
        assertTrue(store.allTargetsAcked("android-ack-fixed"));
    }

    @Test
    public void expiredDiscoveryWindowRemainsFrozenAfterCloseAndReopen() {
        assertTrue(store.enqueue(
                "android-restart-discovery", "desktop-peer", "discovery body", 1234L));
        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("android-restart-discovery"));
        store.closeStore();

        store = new LanChatStore(context);
        assertEquals(LanChatStore.DISCOVERY_WINDOW_OPEN,
                store.beginOrReadDiscoveryWindow("android-restart-discovery"));
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET delivery_deadline_ms=1 WHERE message_id=?",
                new Object[]{"android-restart-discovery"});
        store.closeStore();

        store = new LanChatStore(context);
        assertTrue(store.finalizeDiscoveryWindow("android-restart-discovery"));
        assertTrue(store.isWaitingForPeers("android-restart-discovery"));
        assertEquals(0, store.loadTargets("android-restart-discovery").size());
        store.closeStore();

        store = new LanChatStore(context);
        assertTrue(store.isWaitingForPeers("android-restart-discovery"));
        assertEquals(0, store.loadTargets("android-restart-discovery").size());
    }
    @Test
    public void firstDiscoveryWindowSurvivesReopenWithoutRouteBasedRecipientAdmission() {
        assertTrue(store.enqueue("android-open-discovery", "desktop-peer", "discovery body", 1234L));
        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("android-open-discovery"));
        SQLiteDatabase db = store.getWritableDatabase();
        Cursor deadlineRow = db.rawQuery("SELECT delivery_deadline_ms FROM lan_outbox WHERE message_id=?",
                new String[]{"android-open-discovery"});
        long originalDeadline;
        try {
            assertTrue(deadlineRow.moveToFirst());
            originalDeadline = deadlineRow.getLong(0);
            assertTrue(originalDeadline > System.currentTimeMillis());
        } finally { deadlineRow.close(); }
        store.closeStore();
        store = new LanChatStore(context);
        Cursor restoredDeadline = store.getReadableDatabase().rawQuery(
                "SELECT delivery_deadline_ms FROM lan_outbox WHERE message_id=?",
                new String[]{"android-open-discovery"});
        try {
            assertTrue(restoredDeadline.moveToFirst());
            assertEquals(originalDeadline, restoredDeadline.getLong(0));
        } finally { restoredDeadline.close(); }
        assertEquals(0, store.loadTargets("android-open-discovery").size());
        db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET delivery_deadline_ms=1 WHERE message_id=?",
                new Object[]{"android-open-discovery"});
        assertTrue(store.finalizeDiscoveryWindow("android-open-discovery"));
        assertTrue(store.isWaitingForPeers("android-open-discovery"));
        assertEquals(0, store.loadTargets("android-open-discovery").size());
    }

    @Test
    public void directKnownRecipientSnapshotDoesNotExpandWithLaterVerifiedPeers() {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-known", new InetSocketAddress("192.0.2.31", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-direct-snapshot", "desktop-peer", "known recipients", 1234L, routes));
        List<LanChatStore.Target> targets = store.loadTargets("android-direct-snapshot");
        assertEquals(1, targets.size());
        assertEquals("android-known", targets.get(0).peerId);
    }

    @Test
    public void verifiedPeerRouteAdmissionDoesNotJoinAnAlreadyBroadcastMessage() {
        long now = System.currentTimeMillis();
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("INSERT INTO lan_peers(peer_id,endpoint_ip,endpoint_port,status,last_verified_at,"
                        + "lease_expires_at,verified_path_fingerprint,verified_listener_generation,"
                        + "verified_listener_instance_id,verified_route_admitted) VALUES(?,?,?,?,?,?,?,?,?,0)",
                new Object[]{"android-atomic-peer", "192.0.2.51", 8888, "active", now,
                        now + 120_000L, "wifi-path-a", 9L, "service-epoch-a"});
        assertTrue(store.enqueue("atomic-route-admission", "desktop-peer", "empty snapshot", now));
        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("atomic-route-admission"));
        assertTrue(store.markPeerRouteRegistryAdmitted("android-atomic-peer", "192.0.2.51",
                8888, now, "wifi-path-a", 9L, "service-epoch-a"));
        Cursor route = db.rawQuery("SELECT verified_route_admitted FROM lan_peers WHERE peer_id=?",
                new String[]{"android-atomic-peer"});
        try {
            assertTrue(route.moveToFirst());
            assertEquals(1, route.getInt(0));
        } finally { route.close(); }
        assertEquals("route admission is not proof of receipt of this message",
                0, store.loadTargets("atomic-route-admission").size());
        assertTrue(store.acknowledge("atomic-route-admission", "android-atomic-peer"));
        List<LanChatStore.Target> targets = store.loadTargets("atomic-route-admission");
        assertEquals(1, targets.size());
        assertEquals("android-atomic-peer", targets.get(0).peerId);
        assertEquals("acked", targets.get(0).status);
    }

    @Test
    public void ackCommittedAfterAttemptReservationMayStillAllowAlreadyReservedDatagram() throws Exception {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-race-peer", new InetSocketAddress("192.0.2.61", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "android-ack-dispatch-race", "desktop-peer", "race body", 1234L, routes));

        CountDownLatch attemptCommitted = new CountDownLatch(1);
        CountDownLatch allowDatagram = new CountDownLatch(1);
        DatagramSocket receiver = new DatagramSocket(0, InetAddress.getLoopbackAddress());
        DatagramSocket senderSocket = new DatagramSocket();
        receiver.setSoTimeout(5000);
        ExecutorService sender = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> dispatch = sender.submit(() -> {
                // Production ordering: attempt reservation commits before UDP send.
                if (!store.markAttempt("android-ack-dispatch-race", "android-race-peer",
                        "192.0.2.61:8888", "")) return false;
                attemptCommitted.countDown();
                if (!allowDatagram.await(5, TimeUnit.SECONDS)) return false;
                // Send a real loopback UDP datagram after the delayed ACK has committed.
                byte[] payload = "already-reserved".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                DatagramPacket packet = new DatagramPacket(payload, payload.length,
                        InetAddress.getLoopbackAddress(), receiver.getLocalPort());
                senderSocket.send(packet);
                return true;
            });

            assertTrue("sender must commit its attempt reservation",
                    attemptCommitted.await(5, TimeUnit.SECONDS));
            // A delayed ACK from an earlier successful attempt wins before this send.
            assertTrue(store.acknowledge("android-ack-dispatch-race", "android-race-peer"));
            assertFalse("an ACKed target must reject any new attempt reservation",
                    store.markAttempt("android-ack-dispatch-race", "android-race-peer",
                            "192.0.2.62:8888", ""));
            allowDatagram.countDown();

            assertTrue("the reserved dispatch currently proceeds after the ACK",
                    dispatch.get(5, TimeUnit.SECONDS));
            DatagramPacket received = new DatagramPacket(new byte[64], 64);
            receiver.receive(received);
            assertEquals("already-reserved", new String(received.getData(), received.getOffset(),
                    received.getLength(), java.nio.charset.StandardCharsets.UTF_8));
            List<LanChatStore.Target> targets = store.loadTargets("android-ack-dispatch-race");
            assertEquals(1, targets.size());
            assertEquals("acked", targets.get(0).status);
            assertEquals(1, targets.get(0).attemptCount);
        } finally {
            allowDatagram.countDown();
            sender.shutdownNow();
            senderSocket.close();
            receiver.close();
        }
    }

    @Test
    public void ordinaryAckJoinsOnlyOpenDiscoveryWindowWithoutExtendingDeadline() {
        assertTrue(store.enqueue(
                "android-ack-discovery-window", "desktop-peer", "ack discovery body", 1234L));

        // A message ACK cannot invent a target before the first actual broadcast opens a window.
        assertFalse(store.acknowledge("android-ack-discovery-window", "android-before-window"));
        assertEquals(0, store.loadTargets("android-ack-discovery-window").size());

        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("android-ack-discovery-window"));
        SQLiteDatabase db = store.getWritableDatabase();
        Cursor beforeAck = db.rawQuery(
                "SELECT delivery_deadline_ms FROM lan_outbox WHERE message_id=?",
                new String[]{"android-ack-discovery-window"});
        long deadline;
        try {
            assertTrue(beforeAck.moveToFirst());
            deadline = beforeAck.getLong(0);
            assertTrue(deadline > System.currentTimeMillis());
        } finally {
            beforeAck.close();
        }

        assertTrue(store.acknowledge("android-ack-discovery-window", "android-during-window"));
        assertTrue(store.acknowledge("android-ack-discovery-window", "android-during-window"));
        assertTrue(store.isDiscoveryPending("android-ack-discovery-window"));
        assertFalse(store.allTargetsAcked("android-ack-discovery-window"));
        List<LanChatStore.Target> targets = store.loadTargets("android-ack-discovery-window");
        assertEquals(1, targets.size());
        assertEquals("android-during-window", targets.get(0).peerId);
        assertEquals("acked", targets.get(0).status);

        Cursor afterAck = db.rawQuery(
                "SELECT delivery_deadline_ms FROM lan_outbox WHERE message_id=?",
                new String[]{"android-ack-discovery-window"});
        try {
            assertTrue(afterAck.moveToFirst());
            assertEquals("ACK must not extend the first-discovery deadline",
                    deadline, afterAck.getLong(0));
        } finally {
            afterAck.close();
        }

        // Expire the window: an ACK from a previously unseen peer may no longer create a target.
        db.execSQL("UPDATE lan_outbox SET delivery_deadline_ms=1 WHERE message_id=?",
                new Object[]{"android-ack-discovery-window"});
        assertFalse(store.acknowledge("android-ack-discovery-window", "android-after-window"));
        assertEquals(1, store.loadTargets("android-ack-discovery-window").size());
        assertTrue(store.finalizeDiscoveryWindow("android-ack-discovery-window"));
        assertTrue(store.allTargetsAcked("android-ack-discovery-window"));
    }

    @Test
    public void broadcastFragmentAckBitmapsArePeerScopedIdempotentAndDurable() {
        assertTrue(store.enqueue(
                "broadcast-fragment-ledger", "desktop-peer", "x".repeat(3000), 1234L));
        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("broadcast-fragment-ledger"));

        // The first authenticated ACK from each broadcast recipient creates only a
        // message-scoped target and records that peer's own first-flight bitmap.
        assertTrue(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-ledger", "android-a", "192.0.2.10", 8888, 7));
        assertTrue(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-ledger", "android-b", "192.0.2.11", 8888, 0));
        assertFalse(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-ledger", "android-c", "192.0.2.12", 8888, 8));
        assertFalse(store.acknowledgeTargetFragment(
                "broadcast-fragment-ledger", "android-unknown", 0));

        assertEquals("0000000100",
                store.loadTargetFragmentAckBitmap("broadcast-fragment-ledger", "android-a"));
        assertEquals("1000000000",
                store.loadTargetFragmentAckBitmap("broadcast-fragment-ledger", "android-b"));

        // Out-of-order and duplicate ACKs update only the matching peer's bitmap.
        assertTrue(store.acknowledgeTargetFragment(
                "broadcast-fragment-ledger", "android-a", 2));
        assertTrue(store.acknowledgeTargetFragment(
                "broadcast-fragment-ledger", "android-a", 2));
        assertTrue(store.acknowledgeTargetFragment(
                "broadcast-fragment-ledger", "android-b", 1));
        assertEquals("0010000100",
                store.loadTargetFragmentAckBitmap("broadcast-fragment-ledger", "android-a"));
        assertEquals("1100000000",
                store.loadTargetFragmentAckBitmap("broadcast-fragment-ledger", "android-b"));

        // Fragment ACKs are not final delivery ACKs and must not create trusted peers.
        assertFalse(store.allTargetsAcked("broadcast-fragment-ledger"));
        Cursor trusted = store.getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM lan_peers WHERE peer_id IN (?,?)",
                new String[]{"android-a", "android-b"});
        try {
            assertTrue(trusted.moveToFirst());
            assertEquals(0, trusted.getInt(0));
        } finally {
            trusted.close();
        }

        store.closeStore();
        store = new LanChatStore(context);
        assertEquals("0010000100",
                store.loadTargetFragmentAckBitmap("broadcast-fragment-ledger", "android-a"));
        assertEquals("1100000000",
                store.loadTargetFragmentAckBitmap("broadcast-fragment-ledger", "android-b"));
        assertFalse(store.allTargetsAcked("broadcast-fragment-ledger"));
    }

    @Test
    public void broadcastFragmentAckAdmissionIsBoundedAndCannotReopenFrozenMessages() {
        assertTrue(store.enqueue(
                "broadcast-fragment-bounds", "desktop-peer", "x".repeat(3000), 1234L));
        assertEquals(LanChatStore.DISCOVERY_WINDOW_STARTED,
                store.beginOrReadDiscoveryWindow("broadcast-fragment-bounds"));
        assertFalse(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-bounds", "android-a", "192.0.2.10", 8888, -1));
        assertFalse(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-bounds", "android-a", "192.0.2.10", 8888, 8));
        assertFalse(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-bounds", "android-a", "192.0.2.10", 70000, 0));

        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET delivery_deadline_ms=1 WHERE message_id=?",
                new Object[]{"broadcast-fragment-bounds"});
        assertTrue(store.finalizeDiscoveryWindow("broadcast-fragment-bounds"));
        assertFalse(store.admitBroadcastFragmentAckTarget(
                "broadcast-fragment-bounds", "android-late", "192.0.2.13", 8888, 0));
        assertEquals(0, store.loadTargets("broadcast-fragment-bounds").size());
    }

    @Test
    public void pendingOutboxCapacityCountsWaitingPeersAndReleasesDeliveredRows() {
        long base = System.currentTimeMillis();
        for (int i = 0; i < LanChatStore.MAX_PENDING_MESSAGES; i++) {
            assertTrue("enqueue " + i, store.enqueue(
                    "capacity-" + i, "desktop-peer", "x", base + i));
        }
        assertFalse(store.enqueue("capacity-overflow", "desktop-peer", "x", base + 1000L));

        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE lan_outbox SET state='waiting_peers' WHERE message_id=?",
                new Object[]{"capacity-0"});
        assertFalse("waiting_peers must continue to consume capacity",
                store.enqueue("capacity-still-full", "desktop-peer", "x", base + 1001L));

        db.execSQL("UPDATE lan_outbox SET state='delivered' WHERE message_id=?",
                new Object[]{"capacity-1"});
        assertTrue("terminal delivered row must release pending capacity",
                store.enqueue("capacity-after-delivery", "desktop-peer", "x", base + 1002L));
    }

    @Test
    public void pendingOutboxEnforcesAggregateUtf8BodyBudget() {
        long base = System.currentTimeMillis();
        int halfBudget = (int) (LanChatStore.MAX_PENDING_BODY_BYTES / 2L);
        char[] chars = new char[halfBudget];
        java.util.Arrays.fill(chars, 'x');
        String halfBudgetBody = new String(chars);
        assertTrue(store.enqueue("byte-budget-a", "desktop-peer", halfBudgetBody, base));
        assertTrue(store.enqueue("byte-budget-b", "desktop-peer", halfBudgetBody, base + 1L));
        assertFalse(store.enqueue("byte-budget-overflow", "desktop-peer", "x", base + 2L));
    }

    @Test
    public void outboxTtlExpiresWithoutDeletingHistory() {
        long now = System.currentTimeMillis();
        assertTrue(store.enqueue("ttl-expired", "desktop-peer", "old body",
                now - LanChatStore.OUTBOX_MESSAGE_TTL_MS - 1L));
        assertEquals(1, store.expireOutboxMessages(now));
        Cursor c = store.getReadableDatabase().rawQuery(
                "SELECT state,terminal_reason FROM lan_outbox WHERE message_id=?",
                new String[]{"ttl-expired"});
        try {
            assertTrue(c.moveToFirst());
            assertEquals("expired", c.getString(0));
            assertEquals("ttl", c.getString(1));
        } finally { c.close(); }
        assertEquals(1, store.loadRecentDeliverySummaries(10).size());
    }

    @Test
    public void userCancellationStopsRetryButRetainsMessageRecord() {
        long now = System.currentTimeMillis();
        assertTrue(store.enqueue("cancel-pending", "desktop-peer", "body", now));
        assertTrue(store.cancelPendingMessage("cancel-pending"));
        assertFalse(store.cancelPendingMessage("cancel-pending"));
        Cursor c = store.getReadableDatabase().rawQuery(
                "SELECT state,terminal_reason FROM lan_outbox WHERE message_id=?",
                new String[]{"cancel-pending"});
        try {
            assertTrue(c.moveToFirst());
            assertEquals("expired", c.getString(0));
            assertEquals("cancelled", c.getString(1));
        } finally { c.close(); }
    }

    @Test
    public void lateAckCanCompleteMessageAfterTtlExpiry() {
        long now = System.currentTimeMillis();
        assertTrue(store.enqueue("late-ack-expired", "desktop-peer", "body", now));
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("INSERT INTO lan_outbox_targets(message_id,peer_id,status) VALUES(?,?,'pending')",
                new Object[]{"late-ack-expired", "android-peer"});
        db.execSQL("UPDATE lan_outbox SET state='expired',terminal_reason='ttl' WHERE message_id=?",
                new Object[]{"late-ack-expired"});
        assertTrue(store.acknowledge("late-ack-expired", "android-peer"));
        Cursor c = db.rawQuery("SELECT state,terminal_reason FROM lan_outbox WHERE message_id=?",
                new String[]{"late-ack-expired"});
        try {
            assertTrue(c.moveToFirst());
            assertEquals("delivered", c.getString(0));
            assertEquals("", c.getString(1));
        } finally { c.close(); }
    }

    @Test
    public void terminalOutboxCleanupNeverDeletesPendingRows() {
        long now = System.currentTimeMillis();
        assertTrue(store.enqueue("cleanup-delivered", "desktop-peer", "done", now));
        assertTrue(store.enqueue("cleanup-pending", "desktop-peer", "waiting", now + 1L));
        store.getWritableDatabase().execSQL(
                "UPDATE lan_outbox SET state='delivered' WHERE message_id=?",
                new Object[]{"cleanup-delivered"});
        assertEquals(1, store.clearTerminalOutboxRecords());
        Cursor c = store.getReadableDatabase().rawQuery(
                "SELECT message_id FROM lan_outbox ORDER BY message_id", null);
        try {
            assertTrue(c.moveToFirst());
            assertEquals("cleanup-pending", c.getString(0));
            assertFalse(c.moveToNext());
        } finally { c.close(); }
    }

    @Test
    public void nextOutboxExpiryTracksOnlyUnfinishedRows() {
        long now = System.currentTimeMillis();
        assertTrue(store.enqueue("expiry-schedule", "desktop-peer", "body", now));
        assertEquals(now + LanChatStore.OUTBOX_MESSAGE_TTL_MS, store.getNextOutboxExpiryMs());
        assertTrue(store.cancelPendingMessage("expiry-schedule"));
        assertEquals(-1L, store.getNextOutboxExpiryMs());
    }


    @Test
    public void targetDispatchStateQueriesTrackFinalAndFragmentAcks() {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-dispatch-state", new InetSocketAddress("192.0.2.44", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "dispatch-state-message", "desktop-peer", "fragmented payload",
                1234L, routes));

        assertFalse(store.isTargetAcked("dispatch-state-message", "android-dispatch-state"));
        assertTrue(store.initializeTargetFragmentProgress(
                "dispatch-state-message", "android-dispatch-state", 2));
        assertFalse(store.isTargetFragmentAcked("dispatch-state-message", "android-dispatch-state", 0));
        assertFalse(store.isTargetFragmentAcked("dispatch-state-message", "android-dispatch-state", 1));

        assertTrue(store.acknowledgeTargetFragment("dispatch-state-message", "android-dispatch-state", 0));
        assertTrue(store.isTargetFragmentAcked("dispatch-state-message", "android-dispatch-state", 0));
        assertFalse(store.isTargetFragmentAcked("dispatch-state-message", "android-dispatch-state", 1));

        assertTrue(store.acknowledge("dispatch-state-message", "android-dispatch-state"));
        assertTrue(store.isTargetAcked("dispatch-state-message", "android-dispatch-state"));
        assertTrue(store.isTargetFragmentAcked("dispatch-state-message", "android-dispatch-state", 1));
    }

    @Test
    public void targetDispatchStateQueriesFailClosedForMissingMalformedAndUnreadableRows() {
        assertTrue(store.isTargetAcked("missing-message", "missing-peer"));
        assertTrue(store.isTargetFragmentAcked("missing-message", "missing-peer", 0));

        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-malformed-state", new InetSocketAddress("192.0.2.45", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "malformed-state-message", "desktop-peer", "fragmented payload",
                1234L, routes));
        assertTrue(store.initializeTargetFragmentProgress(
                "malformed-state-message", "android-malformed-state", 2));
        store.getWritableDatabase().execSQL(
                "UPDATE lan_outbox_targets SET fragment_ack_bitmap='x' WHERE message_id=? AND peer_id=?",
                new Object[]{"malformed-state-message", "android-malformed-state"});
        assertTrue(store.isTargetFragmentAcked("malformed-state-message", "android-malformed-state", 0));

        // An unknown target status is not a sendable pending state. Both final-state and
        // fragment-state checks must fail closed instead of interpreting it as unacked.
        store.getWritableDatabase().execSQL(
                "UPDATE lan_outbox_targets SET status='corrupt',fragment_ack_bitmap='00' " +
                        "WHERE message_id=? AND peer_id=?",
                new Object[]{"malformed-state-message", "android-malformed-state"});
        assertTrue(store.isTargetAcked("malformed-state-message", "android-malformed-state"));
        assertTrue(store.isTargetFragmentAcked("malformed-state-message", "android-malformed-state", 0));

        store.getWritableDatabase().execSQL("DROP TABLE lan_outbox_targets");
        assertTrue(store.isTargetAcked("malformed-state-message", "android-malformed-state"));
        assertTrue(store.isTargetFragmentAcked("malformed-state-message", "android-malformed-state", 0));
    }


    @Test
    public void perTargetCoordinatorKeepsLongMessageFragmentAcksIsolatedAcrossPeers() throws Exception {
        Map<String, InetSocketAddress> routes = new java.util.LinkedHashMap<>();
        routes.put("android-fragment-a", new InetSocketAddress("192.0.2.46", 8888));
        routes.put("android-fragment-b", new InetSocketAddress("192.0.2.47", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "multi-peer-fragment-race", "desktop-peer", "long fragmented body",
                1234L, routes));
        assertTrue(store.initializeTargetFragmentProgress(
                "multi-peer-fragment-race", "android-fragment-a", 10));
        assertTrue(store.initializeTargetFragmentProgress(
                "multi-peer-fragment-race", "android-fragment-b", 10));

        LanChatTargetDispatchGate gate = new LanChatTargetDispatchGate();
        LanChatTargetDispatchCoordinator coordinator =
                new LanChatTargetDispatchCoordinator(gate,
                        new LanChatTargetDispatchCoordinator.TargetState() {
                            @Override public boolean isTargetAcked(String messageId, String peerId) {
                                return store.isTargetAcked(messageId, peerId);
                            }
                            @Override public boolean isTargetFragmentAcked(
                                    String messageId, String peerId, int fragmentIndex) {
                                return store.isTargetFragmentAcked(messageId, peerId, fragmentIndex);
                            }
                        });

        CountDownLatch firstAEntered = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        CountDownLatch ackAStarted = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        java.util.concurrent.atomic.AtomicInteger sentA = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger sentB = new java.util.concurrent.atomic.AtomicInteger();
        try {
            Future<Boolean> firstA = workers.submit(() ->
                    coordinator.dispatchIfPending("multi-peer-fragment-race", "android-fragment-a",
                            0, false, () -> {
                                firstAEntered.countDown();
                                assertTrue(releaseA.await(5, TimeUnit.SECONDS));
                                sentA.incrementAndGet();
                                return true;
                            }));
            assertTrue(firstAEntered.await(5, TimeUnit.SECONDS));

            Future<Boolean> ackA = workers.submit(() -> {
                ackAStarted.countDown();
                return coordinator.runExclusive("multi-peer-fragment-race", "android-fragment-a",
                        () -> store.acknowledgeTargetFragment(
                                "multi-peer-fragment-race", "android-fragment-a", 0));
            });
            assertTrue(ackAStarted.await(5, TimeUnit.SECONDS));
            long queueDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!gate.hasQueuedWaitersForTest(
                    "multi-peer-fragment-race", "android-fragment-a")
                    && System.nanoTime() < queueDeadline) {
                Thread.yield();
            }
            assertTrue(gate.hasQueuedWaitersForTest(
                    "multi-peer-fragment-race", "android-fragment-a"));

            // Peer B is a different target and must not wait for Peer A's in-flight datagram/ACK.
            assertTrue(coordinator.dispatchIfPending(
                    "multi-peer-fragment-race", "android-fragment-b", 0, false,
                    () -> { sentB.incrementAndGet(); return true; }));

            releaseA.countDown();
            assertTrue(firstA.get(5, TimeUnit.SECONDS));
            assertTrue(ackA.get(5, TimeUnit.SECONDS));

            assertFalse(coordinator.dispatchIfPending(
                    "multi-peer-fragment-race", "android-fragment-a", 0, false,
                    () -> { sentA.incrementAndGet(); return true; }));
            assertTrue(coordinator.dispatchIfPending(
                    "multi-peer-fragment-race", "android-fragment-a", 1, false,
                    () -> { sentA.incrementAndGet(); return true; }));

            assertTrue(coordinator.runExclusive(
                    "multi-peer-fragment-race", "android-fragment-a",
                    () -> store.acknowledge("multi-peer-fragment-race", "android-fragment-a")));
            assertFalse(coordinator.dispatchIfPending(
                    "multi-peer-fragment-race", "android-fragment-a", -1, true,
                    () -> { sentA.incrementAndGet(); return true; }));

            // A's final ACK and fragment bitmap must not suppress B's remaining fragments.
            assertTrue(coordinator.dispatchIfPending(
                    "multi-peer-fragment-race", "android-fragment-b", 1, false,
                    () -> { sentB.incrementAndGet(); return true; }));
            assertEquals(2, sentA.get());
            assertEquals(2, sentB.get());
            assertTrue(store.isTargetAcked("multi-peer-fragment-race", "android-fragment-a"));
        } finally {
            releaseA.countDown();
            workers.shutdownNow();
        }
    }


    @Test
    public void eightFragmentFlightInterleavesAcksAndSelectivelyResendsOnlyMissingParts() throws Exception {
        Map<String, InetSocketAddress> routes = Collections.singletonMap(
                "android-flight-peer", new InetSocketAddress("192.0.2.48", 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "eight-fragment-flight", "desktop-peer", "long body for selective repeat",
                1234L, routes));
        assertTrue(store.initializeTargetFragmentProgress(
                "eight-fragment-flight", "android-flight-peer", 10));

        LanChatTargetDispatchCoordinator coordinator =
                new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(),
                        new LanChatTargetDispatchCoordinator.TargetState() {
                            @Override public boolean isTargetAcked(String messageId, String peerId) {
                                return store.isTargetAcked(messageId, peerId);
                            }
                            @Override public boolean isTargetFragmentAcked(
                                    String messageId, String peerId, int fragmentIndex) {
                                return store.isTargetFragmentAcked(messageId, peerId, fragmentIndex);
                            }
                        });

        java.util.concurrent.atomic.AtomicInteger firstFlight = new java.util.concurrent.atomic.AtomicInteger();
        for (int i = 0; i < 8; i++) {
            final int fragmentIndex = i;
            assertTrue(coordinator.dispatchIfPending(
                    "eight-fragment-flight", "android-flight-peer", fragmentIndex, false,
                    () -> { firstFlight.incrementAndGet(); return true; }));
            if (fragmentIndex == 2 || fragmentIndex == 7) {
                assertTrue(coordinator.runExclusive(
                        "eight-fragment-flight", "android-flight-peer",
                        () -> store.acknowledgeTargetFragment(
                                "eight-fragment-flight", "android-flight-peer", fragmentIndex)));
            }
        }
        assertEquals(8, firstFlight.get());

        java.util.concurrent.atomic.AtomicInteger selectiveRetry = new java.util.concurrent.atomic.AtomicInteger();
        for (int i = 0; i < 8; i++) {
            final int fragmentIndex = i;
            boolean dispatched = coordinator.dispatchIfPending(
                    "eight-fragment-flight", "android-flight-peer", fragmentIndex, false,
                    () -> { selectiveRetry.incrementAndGet(); return true; });
            assertEquals(fragmentIndex == 2 || fragmentIndex == 7, !dispatched);
        }
        assertEquals(6, selectiveRetry.get());

        // Complete the bitmap: the completion probe is still allowed before final chat.ack.
        for (int i = 0; i < 10; i++) {
            final int fragmentIndex = i;
            assertTrue(coordinator.runExclusive(
                    "eight-fragment-flight", "android-flight-peer",
                    () -> store.acknowledgeTargetFragment(
                            "eight-fragment-flight", "android-flight-peer", fragmentIndex)));
        }
        java.util.concurrent.atomic.AtomicInteger probes = new java.util.concurrent.atomic.AtomicInteger();
        assertTrue(coordinator.dispatchIfPending(
                "eight-fragment-flight", "android-flight-peer", -1, true,
                () -> { probes.incrementAndGet(); return true; }));
        assertEquals(1, probes.get());

        assertTrue(coordinator.runExclusive(
                "eight-fragment-flight", "android-flight-peer",
                () -> store.acknowledge("eight-fragment-flight", "android-flight-peer")));
        assertFalse(coordinator.dispatchIfPending(
                "eight-fragment-flight", "android-flight-peer", -1, true,
                () -> { probes.incrementAndGet(); return true; }));
        assertEquals(1, probes.get());
    }

}
