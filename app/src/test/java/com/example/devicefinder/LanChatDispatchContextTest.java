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

}
