package com.example.devicefinder;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanChatFragmentReceiveCoordinatorTest {
    private static final String DB_NAME = "lan_chat_fragment_coordinator_test.db";
    private static final String RECEIVER = "android:receiver";
    private static final String SENDER = "android-sender";
    private static final String MESSAGE = "fragment-coordinator-message";
    private static final long CREATED_AT = 1_000L;
    private static final long NOW = 2_000L;
    private Context context;
    private LanChatStore store;
    private final Set<String> activeReceives = new HashSet<>();

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB_NAME);
        store = new LanChatStore(context);
    }

    @After public void tearDown() {
        if (store != null) store.closeStore();
        context.deleteDatabase(DB_NAME);
    }

    private LanChatFragmentReceiveCoordinator.ReceiveGate gate() {
        return new LanChatFragmentReceiveCoordinator.ReceiveGate() {
            @Override public boolean tryAcquire(String key) { return activeReceives.add(key); }
            @Override public void release(String key) { activeReceives.remove(key); }
        };
    }

    private LanChatFragmentReceiveCoordinator.Result receive(
            LanP2pFragments.Fragment fragment,
            AtomicBoolean current,
            AtomicInteger fragmentAcks,
            AtomicInteger finalAcks,
            AtomicBoolean finalAckResult,
            AtomicInteger inboxCommits,
            AtomicBoolean inboxCommitResult) {
        return LanChatFragmentReceiveCoordinator.receive(
                store, RECEIVER, SENDER, MESSAGE, fragment.index, fragment.count,
                fragment.totalBytes, fragment.sha256, CREATED_AT, fragment.base64Data,
                "sender", NOW, current::get,
                new LanChatFragmentReceiveCoordinator.AckSender() {
                    @Override public boolean sendFragmentAck() {
                        fragmentAcks.incrementAndGet();
                        return true;
                    }
                    @Override public boolean sendFinalAck() {
                        finalAcks.incrementAndGet();
                        return finalAckResult.get();
                    }
                },
                (body, name) -> {
                    inboxCommits.incrementAndGet();
                    return inboxCommitResult.get()
                            && store.storeIncoming(RECEIVER, SENDER, MESSAGE,
                                    body, name, CREATED_AT, "12:00");
                }, gate());
    }

    @Test public void outOfOrderFragmentsCommitInboxBeforeFinalAckAndClearCache() throws Exception {
        String body = repeat('x', 901);
        List<LanP2pFragments.Fragment> parts = LanP2pFragments.split(body);
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();
        AtomicBoolean finalAckResult = new AtomicBoolean(true);
        AtomicBoolean inboxCommitResult = new AtomicBoolean(true);

        receive(parts.get(2), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        receive(parts.get(0), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        receive(parts.get(1), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        LanChatFragmentReceiveCoordinator.Result completed =
                receive(parts.get(3), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);

        assertEquals(LanChatFragmentReceiveCoordinator.Status.INBOX_COMMITTED, completed.status);
        assertTrue(completed.cacheCleared);
        assertTrue(completed.finalAckSent);
        assertEquals(4, fragmentAcks.get());
        assertEquals(1, finalAcks.get());
        assertEquals(1, inboxCommits.get());
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
        assertTrue(store.storeIncoming(RECEIVER, SENDER, MESSAGE, body, "sender", CREATED_AT, "12:00"));
    }

    @Test public void lostFinalAckCompletionProbeRepeatsAckWithoutRecreatingPartialSession() throws Exception {
        String body = repeat('p', 601);
        List<LanP2pFragments.Fragment> parts = LanP2pFragments.split(body);
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();
        AtomicBoolean finalAckResult = new AtomicBoolean(false);
        AtomicBoolean inboxCommitResult = new AtomicBoolean(true);

        for (LanP2pFragments.Fragment part : parts) {
            receive(part, current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        }
        assertEquals(1, inboxCommits.get());
        assertEquals(1, finalAcks.get());
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());

        finalAckResult.set(true);
        LanChatFragmentReceiveCoordinator.Result probe =
                receive(parts.get(parts.size() - 1), current, fragmentAcks, finalAcks,
                        finalAckResult, inboxCommits, inboxCommitResult);

        assertEquals(LanChatFragmentReceiveCoordinator.Status.ALREADY_DELIVERED, probe.status);
        assertTrue(probe.finalAckSent);
        assertEquals(2, finalAcks.get());
        assertEquals("Inbox must not be written again on a completion probe", 1, inboxCommits.get());
        assertTrue("completion probe must not recreate a partial session",
                store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
    }

    @Test public void inboxCommitFailureWithholdsFinalAckAndRetainsFragmentsForRetry() throws Exception {
        // Exactly two full 300-byte fragments, so the second receive reaches Inbox commit.
        String body = repeat('q', 600);
        List<LanP2pFragments.Fragment> parts = LanP2pFragments.split(body);
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();
        AtomicBoolean finalAckResult = new AtomicBoolean(true);
        AtomicBoolean inboxCommitResult = new AtomicBoolean(false);

        receive(parts.get(0), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        LanChatFragmentReceiveCoordinator.Result failed =
                receive(parts.get(1), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        assertEquals(LanChatFragmentReceiveCoordinator.Status.INBOX_COMMIT_FAILED, failed.status);
        assertEquals(0, finalAcks.get());
        assertEquals(2, store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).size());

        inboxCommitResult.set(true);
        LanChatFragmentReceiveCoordinator.Result retried =
                receive(parts.get(1), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        assertEquals(LanChatFragmentReceiveCoordinator.Status.INBOX_COMMITTED, retried.status);
        assertEquals(1, finalAcks.get());
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
    }

    @Test public void staleIngressDoesNotPersistOrAcknowledgeFragment() throws Exception {
        LanP2pFragments.Fragment part = LanP2pFragments.split(repeat('s', 301)).get(0);
        AtomicBoolean current = new AtomicBoolean(false);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();

        LanChatFragmentReceiveCoordinator.Result result = receive(part, current,
                fragmentAcks, finalAcks, new AtomicBoolean(true),
                inboxCommits, new AtomicBoolean(true));

        assertEquals(LanChatFragmentReceiveCoordinator.Status.STALE, result.status);
        assertEquals(0, fragmentAcks.get());
        assertEquals(0, finalAcks.get());
        assertEquals(0, inboxCommits.get());
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
    }

    @Test public void fragmentAckSendFailureDoesNotLoseDurableFragmentAndDuplicateCanBeAcked()
            throws Exception {
        LanP2pFragments.Fragment part = LanP2pFragments.split(repeat('f', 301)).get(0);
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();

        LanChatFragmentReceiveCoordinator.Result first =
                LanChatFragmentReceiveCoordinator.receive(
                        store, RECEIVER, SENDER, MESSAGE, part.index, part.count,
                        part.totalBytes, part.sha256, CREATED_AT, part.base64Data,
                        "sender", NOW, current::get,
                        new LanChatFragmentReceiveCoordinator.AckSender() {
                            @Override public boolean sendFragmentAck() {
                                fragmentAcks.incrementAndGet();
                                return false;
                            }
                            @Override public boolean sendFinalAck() { finalAcks.incrementAndGet(); return false; }
                        },
                        (body, name) -> { inboxCommits.incrementAndGet(); return false; }, gate());
        assertEquals(LanChatFragmentReceiveCoordinator.Status.PARTIAL, first.status);
        assertEquals(1, store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).size());
        assertEquals(1, fragmentAcks.get());

        LanChatFragmentReceiveCoordinator.Result retry =
                receive(part, current, fragmentAcks, finalAcks, new AtomicBoolean(true),
                        inboxCommits, new AtomicBoolean(true));
        assertEquals(LanChatFragmentReceiveCoordinator.Status.PARTIAL, retry.status);
        assertEquals(1, store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).size());
        assertEquals(2, fragmentAcks.get());
        assertEquals(0, finalAcks.get());
    }

    @Test public void staleIngressAfterFragmentCommitWithholdsAckButKeepsDurableFragment()
            throws Exception {
        LanP2pFragments.Fragment part = LanP2pFragments.split(repeat('g', 301)).get(0);
        AtomicInteger guardChecks = new AtomicInteger();
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();

        LanChatFragmentReceiveCoordinator.Result stale =
                LanChatFragmentReceiveCoordinator.receive(
                        store, RECEIVER, SENDER, MESSAGE, part.index, part.count,
                        part.totalBytes, part.sha256, CREATED_AT, part.base64Data,
                        "sender", NOW,
                        () -> guardChecks.incrementAndGet() == 1,
                        new LanChatFragmentReceiveCoordinator.AckSender() {
                            @Override public boolean sendFragmentAck() { fragmentAcks.incrementAndGet(); return true; }
                            @Override public boolean sendFinalAck() { finalAcks.incrementAndGet(); return true; }
                        },
                        (body, name) -> { inboxCommits.incrementAndGet(); return true; }, gate());

        assertEquals(LanChatFragmentReceiveCoordinator.Status.STALE, stale.status);
        assertEquals(0, fragmentAcks.get());
        assertEquals(0, finalAcks.get());
        assertEquals(0, inboxCommits.get());
        assertEquals(1, store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).size());
    }

    @Test public void partialSessionReopenedThenFinalFragmentCompletesThroughProductionCoordinator()
            throws Exception {
        String body = repeat('r', 901);
        List<LanP2pFragments.Fragment> parts = LanP2pFragments.split(body);
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();
        AtomicBoolean finalAckResult = new AtomicBoolean(true);
        AtomicBoolean inboxCommitResult = new AtomicBoolean(true);

        receive(parts.get(0), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        receive(parts.get(2), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        store.closeStore();
        store = new LanChatStore(context);

        receive(parts.get(1), current, fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        LanChatFragmentReceiveCoordinator.Result completed =
                receive(parts.get(3), current, fragmentAcks, finalAcks,
                        finalAckResult, inboxCommits, inboxCommitResult);

        assertEquals(LanChatFragmentReceiveCoordinator.Status.INBOX_COMMITTED, completed.status);
        assertTrue(completed.finalAckSent);
        assertEquals(1, inboxCommits.get());
        assertEquals(1, finalAcks.get());
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
    }

    @Test public void ingressRevokedDuringInboxCommitKeepsInboxAndCompletionProbeRecoversFinalAck()
            throws Exception {
        String body = repeat('h', 600);
        List<LanP2pFragments.Fragment> parts = LanP2pFragments.split(body);
        assertEquals(2, parts.size());
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();
        AtomicBoolean finalAckResult = new AtomicBoolean(true);
        AtomicBoolean inboxCommitResult = new AtomicBoolean(true);

        LanChatFragmentReceiveCoordinator.Result first = receive(parts.get(0), current,
                fragmentAcks, finalAcks, finalAckResult, inboxCommits, inboxCommitResult);
        assertEquals(LanChatFragmentReceiveCoordinator.Status.PARTIAL, first.status);

        LanChatFragmentReceiveCoordinator.Result stale =
                LanChatFragmentReceiveCoordinator.receive(
                        store, RECEIVER, SENDER, MESSAGE, parts.get(1).index,
                        parts.get(1).count, parts.get(1).totalBytes, parts.get(1).sha256,
                        CREATED_AT, parts.get(1).base64Data, "sender", NOW, current::get,
                        new LanChatFragmentReceiveCoordinator.AckSender() {
                            @Override public boolean sendFragmentAck() {
                                fragmentAcks.incrementAndGet();
                                return true;
                            }
                            @Override public boolean sendFinalAck() {
                                finalAcks.incrementAndGet();
                                return true;
                            }
                        },
                        (assembled, name) -> {
                            inboxCommits.incrementAndGet();
                            boolean committed = inboxCommitResult.get()
                                    && store.storeIncoming(RECEIVER, SENDER, MESSAGE,
                                            assembled, name, CREATED_AT, "12:00");
                            // Revoke only after the durable Inbox transaction has returned.
                            current.set(false);
                            return committed;
                        }, gate());

        assertEquals(LanChatFragmentReceiveCoordinator.Status.INBOX_COMMITTED_STALE,
                stale.status);
        assertTrue("Inbox commit remains durable even though its ingress Listener was revoked",
                store.storeIncoming(RECEIVER, SENDER, MESSAGE, body, "sender", CREATED_AT, "12:00"));
        assertTrue("completed fragment cache is cleared after the durable Inbox commit",
                store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
        assertEquals(1, inboxCommits.get());
        assertEquals("no final ACK may be sent after revoke during Inbox commit", 0, finalAcks.get());

        android.database.Cursor inbox = store.getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM lan_inbox WHERE receiver_scope=? AND sender_peer_id=? AND message_id=?",
                new String[]{RECEIVER, SENDER, MESSAGE});
        try {
            assertTrue(inbox.moveToFirst());
            assertEquals(1, inbox.getInt(0));
        } finally {
            inbox.close();
        }

        // A completion probe through the replacement Listener can finish the ACK without
        // committing the Inbox a second time or recreating a partial fragment session.
        current.set(true);
        LanChatFragmentReceiveCoordinator.Result recovered =
                receive(parts.get(1), current, fragmentAcks, finalAcks,
                        finalAckResult, inboxCommits, inboxCommitResult);
        assertEquals(LanChatFragmentReceiveCoordinator.Status.ALREADY_DELIVERED,
                recovered.status);
        assertTrue(recovered.finalAckSent);
        assertEquals(1, inboxCommits.get());
        assertEquals(1, finalAcks.get());
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER, MESSAGE, NOW).isEmpty());
    }

    @Test public void alreadyDeliveredProbeRevokedAfterFragmentAckWithholdsFinalAck()
            throws Exception {
        String body = repeat('j', 301);
        LanP2pFragments.Fragment part = LanP2pFragments.split(body).get(0);
        assertTrue(store.storeIncoming(RECEIVER, SENDER, MESSAGE, body,
                "sender", CREATED_AT, "12:00"));
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();

        LanChatFragmentReceiveCoordinator.Result result =
                LanChatFragmentReceiveCoordinator.receive(
                        store, RECEIVER, SENDER, MESSAGE, part.index, part.count,
                        part.totalBytes, part.sha256, CREATED_AT, part.base64Data,
                        "sender", NOW, current::get,
                        new LanChatFragmentReceiveCoordinator.AckSender() {
                            @Override public boolean sendFragmentAck() {
                                fragmentAcks.incrementAndGet();
                                current.set(false);
                                return true;
                            }
                            @Override public boolean sendFinalAck() {
                                finalAcks.incrementAndGet();
                                return true;
                            }
                        },
                        (assembled, name) -> {
                            inboxCommits.incrementAndGet();
                            return true;
                        }, gate());

        assertEquals(LanChatFragmentReceiveCoordinator.Status.INBOX_COMMITTED_STALE,
                result.status);
        assertEquals(1, fragmentAcks.get());
        assertEquals("final ACK must be withheld after Context expires between ACK sends",
                0, finalAcks.get());
        assertEquals("already-delivered probe must not rewrite Inbox", 0, inboxCommits.get());
    }

    @Test public void deliveredInboxDigestMismatchIsRejectedWithoutAck() throws Exception {
        String original = repeat('a', 301);
        assertTrue(store.storeIncoming(RECEIVER, SENDER, MESSAGE,
                original, "sender", CREATED_AT, "12:00"));
        LanP2pFragments.Fragment conflicting = LanP2pFragments.split(repeat('b', 301)).get(0);
        AtomicInteger fragmentAcks = new AtomicInteger();
        AtomicInteger finalAcks = new AtomicInteger();
        AtomicInteger inboxCommits = new AtomicInteger();
        LanChatFragmentReceiveCoordinator.Result result = receive(conflicting,
                new AtomicBoolean(true), fragmentAcks, finalAcks,
                new AtomicBoolean(true), inboxCommits, new AtomicBoolean(true));

        assertEquals(LanChatFragmentReceiveCoordinator.Status.REJECTED, result.status);
        assertEquals(0, fragmentAcks.get());
        assertEquals(0, finalAcks.get());
        assertEquals(0, inboxCommits.get());
    }

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
    }
}
