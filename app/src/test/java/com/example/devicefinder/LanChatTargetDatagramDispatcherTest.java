package com.example.devicefinder;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.SocketException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanChatTargetDatagramDispatcherTest {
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

    private static LanNetworkPath testPath() throws Exception {
        return LanNetworkPath.localInterfaceCandidate("wlan0",
                (Inet4Address) InetAddress.getByName("192.168.50.2"), 24,
                (Inet4Address) InetAddress.getByName("192.168.50.255"));
    }

    @Test
    public void realLoopbackDatagramIsSerializedWithAckAndIsolatedPerPeer() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        DatagramSocket receiver = new DatagramSocket(0, loopback);
        DatagramSocket senderSocket = new DatagramSocket(0, loopback);
        LanPathLifecycle lifecycle = new LanPathLifecycle("udp-dispatch-epoch");
        LanNetworkPath path = testPath();
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        LanChatListenerRuntime.Lease lease = runtime.register(
                "udp-loopback-path", senderSocket, version, owner);
        LanChatDispatchContext dispatchContext = LanChatDispatchContext.capture(
                runtime, senderSocket, "udp-loopback-path", lease.generation);
        assertTrue(dispatchContext != null && dispatchContext.isCurrent());
        LanDispatchGate pathGate = new LanDispatchGate("udp-dispatch-epoch");
        LanChatPathDatagramSender pathSender = new LanChatPathDatagramSender(pathGate, lifecycle);
        receiver.setSoTimeout(2500);
        String messageId = "udp-dispatch-ack-race";
        Map<String, InetSocketAddress> routes = new LinkedHashMap<>();
        // Route metadata must use a protocol port; the real loopback receiver deliberately
        // binds an ephemeral port so the test does not contend with the app's UDP listener.
        routes.put("android-a", new InetSocketAddress(loopback, 8888));
        routes.put("android-b", new InetSocketAddress(loopback, 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                messageId, "desktop-peer", "loopback integration body", 1234L, routes));

        LanChatTargetDispatchGate gate = new LanChatTargetDispatchGate();
        LanChatTargetDispatchCoordinator coordinator =
                new LanChatTargetDispatchCoordinator(gate, new LanChatTargetDispatchCoordinator.TargetState() {
                    @Override public boolean isTargetAcked(String id, String peerId) {
                        return store.isTargetAcked(id, peerId);
                    }
                    @Override public boolean isTargetFragmentAcked(String id, String peerId, int index) {
                        return store.isTargetFragmentAcked(id, peerId, index);
                    }
                });
        LanChatTargetDatagramDispatcher dispatcher = new LanChatTargetDatagramDispatcher(coordinator);

        CountDownLatch peerASendEntered = new CountDownLatch(1);
        CountDownLatch releasePeerASend = new CountDownLatch(1);
        CountDownLatch ackStarted = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            byte[] peerABytes = "peer-a-first".getBytes(StandardCharsets.UTF_8);
            DatagramPacket peerAPacket = new DatagramPacket(
                    peerABytes, peerABytes.length, loopback, receiver.getLocalPort());
            Future<Boolean> peerASend = workers.submit(() ->
                    dispatcher.dispatchIfPending(messageId, "android-a", -1, false, () -> {
                        peerASendEntered.countDown();
                        assertTrue("release peer A send", releasePeerASend.await(5, TimeUnit.SECONDS));
                        pathSender.send(dispatchContext, peerAPacket);
                    }));
            assertTrue("peer A must enter the production dispatch callback",
                    peerASendEntered.await(5, TimeUnit.SECONDS));

            Future<Boolean> peerAAck = workers.submit(() -> {
                ackStarted.countDown();
                return dispatcher.runExclusive(messageId, "android-a",
                        () -> store.acknowledge(messageId, "android-a"));
            });
            assertTrue(ackStarted.await(5, TimeUnit.SECONDS));
            long queueDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!gate.hasQueuedWaitersForTest(messageId, "android-a")
                    && System.nanoTime() < queueDeadline) {
                Thread.yield();
            }
            assertTrue("ACK must queue behind the in-flight peer A datagram",
                    gate.hasQueuedWaitersForTest(messageId, "android-a"));

            // A different target has an independent gate and must send while A is held.
            byte[] peerBBytes = "peer-b-independent".getBytes(StandardCharsets.UTF_8);
            DatagramPacket peerBPacket = new DatagramPacket(
                    peerBBytes, peerBBytes.length, loopback, receiver.getLocalPort());
            assertTrue(dispatcher.dispatchIfPending(messageId, "android-b", -1, false,
                    () -> pathSender.send(dispatchContext, peerBPacket)));

            releasePeerASend.countDown();
            assertTrue(peerASend.get(5, TimeUnit.SECONDS));
            assertTrue(peerAAck.get(5, TimeUnit.SECONDS));

            // The durable ACK has acquired the same target gate; no later A datagram may escape.
            byte[] peerARetryBytes = "peer-a-must-not-send".getBytes(StandardCharsets.UTF_8);
            DatagramPacket peerARetry = new DatagramPacket(
                    peerARetryBytes, peerARetryBytes.length, loopback, receiver.getLocalPort());
            assertFalse(dispatcher.dispatchIfPending(messageId, "android-a", -1, false,
                    () -> pathSender.send(dispatchContext, peerARetry)));

            Set<String> received = new HashSet<>();
            for (int i = 0; i < 2; i++) {
                DatagramPacket packet = new DatagramPacket(new byte[128], 128);
                receiver.receive(packet);
                received.add(new String(packet.getData(), packet.getOffset(),
                        packet.getLength(), StandardCharsets.UTF_8));
            }
            assertEquals(new HashSet<>(Arrays.asList("peer-a-first", "peer-b-independent")), received);

            try {
                DatagramPacket unexpected = new DatagramPacket(new byte[128], 128);
                receiver.receive(unexpected);
                throw new AssertionError("ACKed peer A must not emit another UDP datagram");
            } catch (SocketTimeoutException expected) {
                // Exactly two real UDP datagrams reached the loopback receiver.
            }
            assertTrue(store.isTargetAcked(messageId, "android-a"));
            assertFalse(store.isTargetAcked(messageId, "android-b"));

            // Retire the exact listener Lease under the Path Gate. The same production
            // sender must reject the stale context before a third datagram reaches UDP.
            pathGate.withPathWrite(path.identity(), () -> {
                owner.revoke();
                runtime.remove(lease);
            });
            byte[] stalePathBytes = "stale-path-must-not-send".getBytes(StandardCharsets.UTF_8);
            DatagramPacket stalePathPacket = new DatagramPacket(
                    stalePathBytes, stalePathBytes.length, loopback, receiver.getLocalPort());
            try {
                dispatcher.dispatchIfPending(messageId, "android-b", -1, false,
                        () -> pathSender.send(dispatchContext, stalePathPacket));
                throw new AssertionError("retired Path Lease must reject UDP dispatch");
            } catch (SocketException expected) {
                // Path Gate / Lease validation prevented the socket send.
            }
            try {
                DatagramPacket unexpected = new DatagramPacket(new byte[128], 128);
                receiver.receive(unexpected);
                throw new AssertionError("stale Path Lease must not emit a UDP datagram");
            } catch (SocketTimeoutException expected) {
                // No third datagram was emitted after Path Lease retirement.
            }
        } finally {
            releasePeerASend.countDown();
            workers.shutdownNow();
            senderSocket.close();
            receiver.close();
        }
    }

    @Test
    public void socketClosedWhileTargetDispatchIsHeldFailsWithoutReportingSuccess() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        DatagramSocket receiver = new DatagramSocket(0, loopback);
        DatagramSocket senderSocket = new DatagramSocket(0, loopback);
        LanPathLifecycle lifecycle = new LanPathLifecycle("udp-socket-close-epoch");
        LanNetworkPath path = testPath();
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        LanChatListenerRuntime.Lease lease = runtime.register(
                "udp-socket-close-path", senderSocket, version, owner);
        LanChatDispatchContext dispatchContext = LanChatDispatchContext.capture(
                runtime, senderSocket, "udp-socket-close-path", lease.generation);
        LanDispatchGate pathGate = new LanDispatchGate("udp-socket-close-epoch");
        LanChatPathDatagramSender pathSender = new LanChatPathDatagramSender(pathGate, lifecycle);
        receiver.setSoTimeout(500);
        Map<String, InetSocketAddress> routes = new LinkedHashMap<>();
        routes.put("android-a", new InetSocketAddress(loopback, 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                "udp-socket-close-message", "desktop-peer", "socket close body", 1235L, routes));
        LanChatTargetDispatchCoordinator coordinator =
                new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(),
                        new LanChatTargetDispatchCoordinator.TargetState() {
                            @Override public boolean isTargetAcked(String id, String peerId) {
                                return store.isTargetAcked(id, peerId);
                            }
                            @Override public boolean isTargetFragmentAcked(String id, String peerId, int index) {
                                return store.isTargetFragmentAcked(id, peerId, index);
                            }
                        });
        LanChatTargetDatagramDispatcher dispatcher = new LanChatTargetDatagramDispatcher(coordinator);
        CountDownLatch dispatchEntered = new CountDownLatch(1);
        CountDownLatch allowSocketSend = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            byte[] bytes = "must-not-send-after-close".getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(bytes, bytes.length, loopback, receiver.getLocalPort());
            Future<Boolean> send = worker.submit(() -> dispatcher.dispatchIfPending(
                    "udp-socket-close-message", "android-a", -1, false, () -> {
                        dispatchEntered.countDown();
                        assertTrue("release after socket close",
                                allowSocketSend.await(5, TimeUnit.SECONDS));
                        pathSender.send(dispatchContext, packet);
                    }));
            assertTrue("target dispatch entered", dispatchEntered.await(5, TimeUnit.SECONDS));
            // Close the exact leased Socket while the target gate is held but before UDP send.
            senderSocket.close();
            allowSocketSend.countDown();
            try {
                send.get(5, TimeUnit.SECONDS);
                throw new AssertionError("closed Socket must not be reported as a successful dispatch");
            } catch (ExecutionException expected) {
                assertTrue("failure must be a SocketException",
                        expected.getCause() instanceof SocketException);
            }
            try {
                receiver.receive(new DatagramPacket(new byte[128], 128));
                throw new AssertionError("closed Socket must not emit a UDP datagram");
            } catch (SocketTimeoutException expected) {
                // No datagram reached the receiver.
            }
            assertFalse(store.isTargetAcked("udp-socket-close-message", "android-a"));
        } finally {
            allowSocketSend.countDown();
            worker.shutdownNow();
            senderSocket.close();
            receiver.close();
        }
    }

    @Test
    public void oldContextCannotBorrowReplacementLeaseAfterPathGenerationChanges() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        DatagramSocket receiver = new DatagramSocket(0, loopback);
        DatagramSocket oldSocket = new DatagramSocket(0, loopback);
        DatagramSocket replacementSocket = new DatagramSocket(0, loopback);
        LanPathLifecycle lifecycle = new LanPathLifecycle("udp-generation-replacement-epoch");
        LanNetworkPath path = testPath();
        LanPathIdentity identity = path.identity();
        LanPathVersion oldVersion = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(identity);
        LanPathResourceOwner oldOwner = new LanPathResourceOwner(oldVersion, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        LanChatListenerRuntime.Lease oldLease = runtime.register(
                "udp-generation-path", oldSocket, oldVersion, oldOwner);
        LanChatDispatchContext oldContext = LanChatDispatchContext.capture(
                runtime, oldSocket, "udp-generation-path", oldLease.generation);
        LanDispatchGate pathGate = new LanDispatchGate("udp-generation-replacement-epoch");
        LanChatPathDatagramSender pathSender = new LanChatPathDatagramSender(pathGate, lifecycle);
        receiver.setSoTimeout(500);
        try {
            assertTrue(oldContext != null);
            assertTrue(oldContext.isCurrent());

            final LanPathVersion[] replacementVersion = new LanPathVersion[1];
            final LanChatDispatchContext[] replacementContext = new LanChatDispatchContext[1];
            pathGate.withPathWrite(identity, () -> {
                oldOwner.revoke();
                runtime.remove(oldLease);
                lifecycle.reconcileCompletePlan(Collections.<LanNetworkPath>emptyList());
                replacementVersion[0] = lifecycle.reconcileCompletePlan(
                        Collections.singletonList(path)).current.versionFor(identity);
                LanPathResourceOwner replacementOwner =
                        new LanPathResourceOwner(replacementVersion[0], lifecycle);
                LanChatListenerRuntime.Lease replacementLease = runtime.register(
                        "udp-generation-path", replacementSocket, replacementVersion[0], replacementOwner);
                replacementContext[0] = LanChatDispatchContext.capture(runtime, replacementSocket,
                        "udp-generation-path", replacementLease.generation);
            });
            assertTrue("recreated identity must advance Path Generation",
                    replacementVersion[0].pathGeneration > oldVersion.pathGeneration);
            assertFalse("old context must remain stale after replacement registration", oldContext.isCurrent());
            assertTrue(replacementContext[0] != null);
            assertTrue(replacementContext[0].isCurrent());

            byte[] staleBytes = "old-context-must-not-borrow-new-lease".getBytes(StandardCharsets.UTF_8);
            DatagramPacket stalePacket = new DatagramPacket(
                    staleBytes, staleBytes.length, loopback, receiver.getLocalPort());
            try {
                pathSender.send(oldContext, stalePacket);
                throw new AssertionError("old Context must not dispatch through replacement Path Generation");
            } catch (SocketException expected) {
                // The exact captured old Lease/PathVersion is stale; replacement is not substituted.
            }

            byte[] currentBytes = "replacement-generation-valid".getBytes(StandardCharsets.UTF_8);
            DatagramPacket currentPacket = new DatagramPacket(
                    currentBytes, currentBytes.length, loopback, receiver.getLocalPort());
            pathSender.send(replacementContext[0], currentPacket);
            DatagramPacket received = new DatagramPacket(new byte[128], 128);
            receiver.receive(received);
            assertEquals("replacement-generation-valid", new String(received.getData(),
                    received.getOffset(), received.getLength(), StandardCharsets.UTF_8));
            try {
                receiver.receive(new DatagramPacket(new byte[128], 128));
                throw new AssertionError("stale old Context must not emit a second datagram");
            } catch (SocketTimeoutException expected) {
                // Only the replacement context emitted a UDP datagram.
            }
        } finally {
            oldSocket.close();
            replacementSocket.close();
            receiver.close();
        }
    }


    @Test
    public void attemptReservationIsNotFinalAckAndFragmentBitmapRemainsAuthoritative() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        String messageId = "reserved-state-is-not-acked";
        Map<String, InetSocketAddress> routes = new LinkedHashMap<>();
        routes.put("android-a", new InetSocketAddress(loopback, 8888));
        assertTrue(store.enqueueWithRecipientSnapshot(
                messageId, "desktop-peer", "reservation state body", 1236L, routes));

        assertTrue("fragment progress initializes while target is pending",
                store.initializeTargetFragmentProgress(messageId, "android-a", 2));
        assertTrue("authenticated fragment zero ACK is persisted",
                store.acknowledgeTargetFragment(messageId, "android-a", 0));
        assertTrue("attempt budget reservation succeeds",
                store.markAttempt(messageId, "android-a", "127.0.0.1:8888", ""));

        assertFalse("reserved send state must not be mistaken for final delivery ACK",
                store.isTargetAcked(messageId, "android-a"));
        assertTrue("the acknowledged fragment remains suppressed",
                store.isTargetFragmentAcked(messageId, "android-a", 0));
        assertFalse("unacknowledged fragment remains eligible after attempt reservation",
                store.isTargetFragmentAcked(messageId, "android-a", 1));

        LanChatTargetDispatchCoordinator coordinator =
                new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(),
                        new LanChatTargetDispatchCoordinator.TargetState() {
                            @Override public boolean isTargetAcked(String id, String peerId) {
                                return store.isTargetAcked(id, peerId);
                            }
                            @Override public boolean isTargetFragmentAcked(String id, String peerId, int index) {
                                return store.isTargetFragmentAcked(id, peerId, index);
                            }
                        });
        java.util.concurrent.atomic.AtomicInteger sends = new java.util.concurrent.atomic.AtomicInteger();
        assertTrue("reserved target may send its remaining fragment",
                coordinator.dispatchIfPending(messageId, "android-a", 1, false, () -> {
                    sends.incrementAndGet();
                    return true;
                }));
        assertFalse("already ACKed fragment must remain suppressed",
                coordinator.dispatchIfPending(messageId, "android-a", 0, false, () -> {
                    sends.incrementAndGet();
                    return true;
                }));
        assertEquals(1, sends.get());

        assertTrue("final authenticated ACK commits",
                coordinator.runExclusive(messageId, "android-a",
                        () -> store.acknowledge(messageId, "android-a")));
        assertTrue("only final ACK closes the target",
                store.isTargetAcked(messageId, "android-a"));
        assertFalse("final ACK suppresses subsequent fragment sends",
                coordinator.dispatchIfPending(messageId, "android-a", 1, false, () -> {
                    sends.incrementAndGet();
                    return true;
                }));
        assertEquals(1, sends.get());
    }

}
