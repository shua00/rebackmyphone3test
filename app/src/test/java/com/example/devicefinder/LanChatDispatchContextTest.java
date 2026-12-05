package com.example.devicefinder;

import static org.junit.Assert.*;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class LanChatDispatchContextTest {
    private static LanNetworkPath path() throws Exception {
        return LanNetworkPath.localInterfaceCandidate("wlan0",
                (Inet4Address) InetAddress.getByName("192.168.50.2"), 24,
                (Inet4Address) InetAddress.getByName("192.168.50.255"));
}
    @Test public void captureBindsSocketToExactPathLeaseAndOwner() throws Exception {
        LanNetworkPath path = path(); LanPathLifecycle lifecycle = new LanPathLifecycle("context-epoch-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        DatagramSocket socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            LanChatListenerRuntime.Lease lease = runtime.register("path-A", socket, version, owner);
            LanChatDispatchContext context = LanChatDispatchContext.capture(runtime, socket, "path-A", lease.generation);
            assertNotNull(context); assertSame(lease, context.lease); assertSame(owner, context.resourceOwner);
            assertSame(version, context.pathVersion); assertEquals("context-epoch-A", context.serviceEpoch);
            assertTrue(context.lease.resourceLeaseId > 0L);
            assertTrue(context.isCurrent());
            assertNull(LanChatDispatchContext.capture(runtime, socket, "path-B", lease.generation));
            assertNull(LanChatDispatchContext.capture(runtime, socket, "path-A", lease.generation + 1L));
        } finally { socket.close(); }
    }
    @Test public void capturedContextCannotDispatchAfterPathOwnerRetirement() throws Exception {
        LanNetworkPath path = path(); LanPathLifecycle lifecycle = new LanPathLifecycle("context-epoch-B");
        LanPathVersion version = lifecycle.reconcileCompletePlan(Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        LanDispatchGate gate = new LanDispatchGate("context-epoch-B");
        DatagramSocket socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            LanChatListenerRuntime.Lease lease = runtime.register("path-A", socket, version, owner);
            LanChatDispatchContext context = LanChatDispatchContext.capture(runtime, socket, "path-A", lease.generation);
            assertNotNull(context); AtomicBoolean sent = new AtomicBoolean(false);
            assertTrue(context.dispatch(gate, lifecycle, () -> sent.set(true))); assertTrue(sent.get());
            gate.withPathWrite(path.identity(), () -> { owner.revoke(); runtime.remove(lease); });
            sent.set(false); assertFalse(context.isCurrent());
            assertFalse(context.dispatch(gate, lifecycle, () -> sent.set(true))); assertFalse(sent.get());
        } finally { socket.close(); }
    }
    @Test public void legacyLeaseCanBeCapturedButCannotUseVersionedDispatchGate() throws Exception {
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        DatagramSocket socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            LanChatListenerRuntime.Lease lease = runtime.register("legacy-path", socket, 9L);
            LanChatDispatchContext context = LanChatDispatchContext.capture(runtime, socket, "legacy-path", 9L);
            assertNotNull(context); assertTrue(context.isCurrent());
            assertFalse(context.dispatch(new LanDispatchGate("legacy-epoch"), new LanPathLifecycle("legacy-epoch"),
                    () -> fail("legacy lease must not dispatch")));
        } finally { socket.close(); }
    }
    @Test public void dispatchContextCapturesExactListenerRoleOnSharedPath() throws Exception {
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (Inet4Address) InetAddress.getByName("192.168.50.2"), 24,
                (Inet4Address) InetAddress.getByName("192.168.50.255")).identity();
        LanPathLifecycle lifecycle = new LanPathLifecycle("context-role-epoch");
        LanNetworkPath pathSnapshot = path();
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(pathSnapshot)).current.versionFor(pathSnapshot.identity());
        LanPathResourceOwner unicastOwner = new LanPathResourceOwner(version, lifecycle);
        LanPathResourceOwner broadcastOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        DatagramSocket unicast = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket broadcast = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            LanChatListenerRuntime.Lease unicastLease = runtime.register("role-path",
                    LanChatListenerKey.Role.UNICAST, unicast, version, unicastOwner);
            LanChatListenerRuntime.Lease broadcastLease = runtime.register("role-path",
                    LanChatListenerKey.Role.BROADCAST_INGRESS, broadcast, version, broadcastOwner);
            LanChatDispatchContext context = LanChatDispatchContext.capture(runtime, broadcast,
                    "role-path", LanChatListenerKey.Role.BROADCAST_INGRESS, broadcastLease.generation);
            assertNotNull(context);
            assertEquals(LanChatListenerKey.Role.BROADCAST_INGRESS, context.role);
            assertSame(broadcastLease, context.lease);
            assertNull(LanChatDispatchContext.capture(runtime, broadcast, "role-path",
                    LanChatListenerKey.Role.UNICAST, broadcastLease.generation));
            assertTrue(context.isCurrent());
            assertTrue(runtime.isCurrent(unicastLease));
            AtomicBoolean sentFromIngress = new AtomicBoolean(false);
            assertFalse(context.dispatch(new LanDispatchGate("context-role-epoch"), lifecycle,
                    () -> sentFromIngress.set(true)));
            assertFalse(sentFromIngress.get());
        } finally { unicast.close(); broadcast.close(); }
    }

    @Test public void broadcastIngressResolvesOnlySamePathVersionUnicastReplyLease() throws Exception {
        LanNetworkPath path = path();
        LanPathLifecycle lifecycle = new LanPathLifecycle("reply-context-epoch");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner unicastOwner = new LanPathResourceOwner(version, lifecycle);
        LanPathResourceOwner ingressOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        DatagramSocket unicast = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket ingressSocket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            LanChatListenerRuntime.Lease unicastLease = runtime.register("reply-path",
                    LanChatListenerKey.Role.UNICAST, unicast, version, unicastOwner);
            LanChatListenerRuntime.Lease ingressLease = runtime.register("reply-path",
                    LanChatListenerKey.Role.BROADCAST_INGRESS, ingressSocket, version, ingressOwner);
            LanChatDispatchContext ingress = LanChatDispatchContext.capture(runtime, ingressSocket,
                    "reply-path", LanChatListenerKey.Role.BROADCAST_INGRESS, ingressLease.generation);
            assertNotNull(ingress);
            LanChatDispatchContext reply = LanChatDispatchContext.captureUnicastReplyContext(runtime, ingress);
            assertNotNull(reply);
            assertSame(unicastLease, reply.lease);
            assertEquals(LanChatListenerKey.Role.UNICAST, reply.role);
            assertEquals(ingress.pathVersion, reply.pathVersion);
            assertSame(unicastOwner, reply.resourceOwner);
            assertTrue(reply.isCurrent());
        } finally { unicast.close(); ingressSocket.close(); }
    }

    @Test public void broadcastIngressCannotResolveReplyWhenIngressOwnerIsRetired() throws Exception {
        LanNetworkPath path = path();
        LanPathLifecycle lifecycle = new LanPathLifecycle("reply-context-stale-epoch");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner ingressOwner = new LanPathResourceOwner(version, lifecycle);
        LanPathResourceOwner unicastOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        DatagramSocket unicast = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket ingressSocket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        try {
            runtime.register("reply-path", LanChatListenerKey.Role.UNICAST, unicast, version, unicastOwner);
            LanChatListenerRuntime.Lease ingressLease = runtime.register("reply-path",
                    LanChatListenerKey.Role.BROADCAST_INGRESS, ingressSocket, version, ingressOwner);
            LanChatDispatchContext ingress = LanChatDispatchContext.capture(runtime, ingressSocket,
                    "reply-path", LanChatListenerKey.Role.BROADCAST_INGRESS, ingressLease.generation);
            assertNotNull(ingress);
            ingressOwner.revoke();
            assertNull(LanChatDispatchContext.captureUnicastReplyContext(runtime, ingress));
        } finally { unicast.close(); ingressSocket.close(); }
    }


    /**
     * Audit probe: isCurrent() is a snapshot, not a reservation spanning the caller's
     * subsequent commit. This models the final peer.ack stage after the durable peer row
     * and registry-admission marker have committed: teardown may revoke the lease after
     * the check but before the compatibility-cache/waiter side effects.
     *
     * A passing test means the TOCTOU window is reproducible; it is not a product pass.
     */
    @Test public void challengePostCheckSideEffectCanRaceWithListenerLeaseRevocation()
            throws Exception {
        final LanNetworkPath path = path();
        final LanPathLifecycle lifecycle = new LanPathLifecycle("challenge-race-epoch");
        final LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        final LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        final LanChatPathRegistry registry = new LanChatPathRegistry();
        final LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        final LanDispatchGate gate = new LanDispatchGate("challenge-race-epoch");
        final DatagramSocket socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        final java.util.concurrent.CountDownLatch checked = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch allowPromotion = new java.util.concurrent.CountDownLatch(1);
        final AtomicBoolean durablePeerWriteCommitted = new AtomicBoolean(false);
        final AtomicBoolean compatibilityCachePromoted = new AtomicBoolean(false);
        final AtomicBoolean waiterReleased = new AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        try {
            final LanChatListenerRuntime.Lease lease =
                    runtime.register("challenge-path", socket, version, owner);
            final LanChatDispatchContext context = LanChatDispatchContext.capture(
                    runtime, socket, "challenge-path", lease.generation);
            assertNotNull(context);

            Thread challengeCommit = new Thread(new Runnable() {
                @Override public void run() {
                    try {
                        // Represents successful upsertPeer + markPeerRouteRegistryAdmitted.
                        durablePeerWriteCommitted.set(true);
                        if (!context.isCurrent()) return;
                        checked.countDown();
                        if (!allowPromotion.await(2, java.util.concurrent.TimeUnit.SECONDS)) {
                            throw new AssertionError("promotion gate timed out");
                        }
                        // Mirrors the production side effects after the final isCurrent check.
                        compatibilityCachePromoted.set(true);
                        waiterReleased.set(true);
                    } catch (Throwable error) {
                        failure.set(error);
                    }
                }
            }, "challenge-post-check-race");
            challengeCommit.start();

            assertTrue("challenge must reach its post-commit context check",
                    checked.await(2, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(durablePeerWriteCommitted.get());

            // Model production teardown ordering: Path Write -> owner revoke -> Lease removal.
            gate.withPathWrite(path.identity(), new Runnable() {
                @Override public void run() {
                    assertTrue(owner.revoke());
                    assertTrue(runtime.remove(lease));
                }
            });

            allowPromotion.countDown();
            challengeCommit.join(2000L);
            assertFalse("challenge worker must finish", challengeCommit.isAlive());
            if (failure.get() != null) throw new AssertionError("challenge race probe failed", failure.get());

            assertFalse("the captured context is stale after teardown", context.isCurrent());
            assertTrue("the snapshot check did not reserve the lease", compatibilityCachePromoted.get());
            assertTrue("a waiter can be released after revocation in this interleaving", waiterReleased.get());
            assertTrue("registry route admission must remain absent after Lease removal",
                    registry.getFreshPeerRouteBindings("peer-a", 1L).isEmpty());
        } finally {
            allowPromotion.countDown();
            socket.close();
        }
    }

}
