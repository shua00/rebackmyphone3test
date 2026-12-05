package com.example.devicefinder;

import android.os.SystemClock;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServicePeerChallengeHandlerTest {
    private static Field field(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field result = type.getDeclaredField(name);
                result.setAccessible(true);
                return result;
            } catch (NoSuchFieldException missing) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object value(Object target, String name) throws Exception {
        return field(target, name).get(target);
    }

    private static Thread waitForBlockedThread(String name, long timeoutMs)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (name.equals(thread.getName()) && thread.isAlive()
                        && thread.getState() == Thread.State.BLOCKED) {
                    return thread;
                }
            }
            Thread.sleep(5L);
        }
        return null;
    }

    private static boolean awaitLatchCount(CountDownLatch latch, long timeoutMs)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (latch.getCount() == 0L) return true;
            Thread.sleep(5L);
        }
        return latch.getCount() == 0L;
    }

    @Test
    public void realPeerAckHandlerCanPromoteCompatibilityRouteAfterLeaseRevocation()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket socket = null;
        LanPathResourceOwner owner = null;
        LanChatListenerRuntime.Lease lease = null;
        String nonce = "real-peer-ack-handler-" + System.nanoTime();
        CountDownLatch challengeLatch = new CountDownLatch(1);
        try {
            Thread startup = (Thread) value(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle = (LanPathLifecycle) value(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime =
                    (LanChatListenerRuntime) value(service, "lanChatListenerRuntime");
            LanChatPathRegistry registry =
                    (LanChatPathRegistry) value(service, "lanChatPathRegistry");
            LanDispatchGate gate = (LanDispatchGate) value(service, "lanDispatchGate");
            LanChatStore store = (LanChatStore) value(service, "lanChatStore");
            assertNotNull("TrackingService must own its production SQLite store", store);
            store.getWritableDatabase();

            LanNetworkPath path = LanNetworkPath.localInterfaceCandidate(
                    "peer-ack-handler-test",
                    (Inet4Address) InetAddress.getByName("192.168.50.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.50.255"));
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion version = lifecycle.versionFor(path.identity());
            assertNotNull(version);
            owner = new LanPathResourceOwner(version, lifecycle);

            socket = new DatagramSocket(null);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            String fingerprint = path.diagnosticFingerprint();
            lease = runtime.register(fingerprint, socket, version, owner);
            LanChatDispatchContext context = LanChatDispatchContext.capture(
                    runtime, socket, fingerprint, lease.generation);
            assertNotNull("the synthetic ingress must capture a real current Lease", context);

            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, CountDownLatch> pending =
                    (ConcurrentHashMap<String, CountDownLatch>) value(service, "pendingPeerChallenges");
            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, Object> pendingIngress =
                    (ConcurrentHashMap<String, Object>) value(service, "pendingPeerChallengeIngress");
            pending.put(nonce, challengeLatch);

            Class<?> ingressType = Class.forName(
                    "com.example.devicefinder.TrackingService$PendingPeerChallengeIngress");
            Constructor<?> ingressConstructor =
                    ingressType.getDeclaredConstructor(LanChatDispatchContext.class);
            ingressConstructor.setAccessible(true);
            pendingIngress.put(nonce, ingressConstructor.newInstance(context));

            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, Long> routeVersions =
                    (ConcurrentHashMap<String, Long>) value(service, "verifiedChatPeerRouteVersions");
            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, InetSocketAddress> compatibilityRoutes =
                    (ConcurrentHashMap<String, InetSocketAddress>) value(service, "verifiedChatPeers");
            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, Long> compatibilitySeen =
                    (ConcurrentHashMap<String, Long>) value(service, "verifiedChatPeerSeen");

            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            String senderPeerId = "real-peer-ack-sender";
            String peerIp = "192.168.50.30";
            int peerPort = 8888;
            String serviceInstanceId = (String) value(service, "serviceInstanceId");

            Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            JSONObject ack = LanP2pProtocol.create(
                    "peer.ack", senderPeerId, "android", "android-main");
            ack.put("reply_nonce", nonce);
            ack.put("listen_port", peerPort);
            ack.put("network_scope", "test-lan");
            byte[] encoded = LanP2pProtocol.encode(ack, secret);
            DatagramPacket packet = new DatagramPacket(encoded, encoded.length,
                    InetAddress.getByName(peerIp), peerPort);

            final LanPathResourceOwner admittedOwner = owner;
            final LanChatListenerRuntime.Lease admittedLease = lease;
            // Hold the exact monitor used by the production handler after its final
            // Context check. The real control worker must reach and block on this monitor.
            synchronized (routeVersions) {
                service.handleSecondaryLanRealtimePacket(
                        socket, packet, SystemClock.elapsedRealtime(), context);
                Thread controlWorker = waitForBlockedThread("LanChat-Control", 5000L);
                assertNotNull("real peer.ack handler must reach its post-check cache section",
                        controlWorker);

                assertTrue("durable peer row and registry-admission marker must commit first",
                        store.hasFreshVerifiedPeerRoute(senderPeerId, peerIp, peerPort,
                                System.currentTimeMillis(), fingerprint, lease.generation,
                                serviceInstanceId));
                assertEquals("exact listener route must be admitted before the final check",
                        1, registry.getFreshPeerRouteBindings(
                                senderPeerId, SystemClock.elapsedRealtime()).size());
                assertEquals("challenge remains open until the post-check side effect",
                        1L, challengeLatch.getCount());

                gate.withPathWrite(path.identity(), () -> {
                    assertTrue("test must revoke the exact Path Owner", admittedOwner.revoke());
                    assertTrue("test must remove the exact Listener Lease", runtime.remove(admittedLease));
                });
                assertFalse("captured ingress must now be stale", context.isCurrent());
            }

            assertTrue("real handler must continue after the test releases the monitor",
                    awaitLatchCount(challengeLatch, 3000L));
            assertFalse("revoked listener must have no Registry route",
                    registry.getFreshPeerRouteBindings(
                            senderPeerId, SystemClock.elapsedRealtime()).size() > 0);
            assertEquals("the real handler still promotes the compatibility endpoint",
                    new InetSocketAddress(InetAddress.getByName(peerIp), peerPort),
                    compatibilityRoutes.get(senderPeerId));
            assertTrue("the real handler still advances the compatibility route version",
                    routeVersions.get(senderPeerId) != null
                            && routeVersions.get(senderPeerId) > 0L);
            assertTrue("the real handler still updates compatibility freshness",
                    compatibilitySeen.containsKey(senderPeerId));
            Method freshRoute = TrackingService.class.getDeclaredMethod(
                    "hasFreshLanChatPeerRoute", String.class);
            freshRoute.setAccessible(true);
            assertFalse("compatibility cache promotion must not authorize a retired Registry route",
                    (Boolean) freshRoute.invoke(service, senderPeerId));
            assertEquals("the real handler still closes the challenge latch after revocation",
                    0L, challengeLatch.getCount());
        } finally {
            final LanPathResourceOwner cleanupOwner = owner;
            final LanChatListenerRuntime.Lease cleanupLease = lease;
            if (cleanupOwner != null && cleanupLease != null) {
                try {
                    LanDispatchGate cleanupGate =
                            (LanDispatchGate) value(service, "lanDispatchGate");
                    LanChatListenerRuntime cleanupRuntime =
                            (LanChatListenerRuntime) value(service, "lanChatListenerRuntime");
                    LanPathIdentity identity = cleanupLease.pathVersion.pathIdentity;
                    cleanupGate.withPathWrite(identity, () -> {
                        cleanupOwner.revoke();
                        cleanupRuntime.remove(cleanupLease);
                    });
                } catch (Exception ignored) { }
            }
            if (socket != null) socket.close();
            try {
                Method clear = TrackingService.class.getDeclaredMethod(
                        "clearPendingPeerChallenge", String.class);
                clear.setAccessible(true);
                clear.invoke(service, nonce);
            } catch (Exception ignored) { }
            controller.destroy();
        }
    }

    @Test
    public void queuedPeerAckIsRejectedBeforeStoreWhenListenerLeaseWasRevoked()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket socket = null;
        LanPathResourceOwner owner = null;
        LanChatListenerRuntime.Lease lease = null;
        String nonce = "queued-peer-ack-stale-" + System.nanoTime();
        CountDownLatch challengeLatch = new CountDownLatch(1);
        CountDownLatch blockerEntered = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);
        try {
            Thread startup = (Thread) value(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle =
                    (LanPathLifecycle) value(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime =
                    (LanChatListenerRuntime) value(service, "lanChatListenerRuntime");
            LanChatPathRegistry registry =
                    (LanChatPathRegistry) value(service, "lanChatPathRegistry");
            LanDispatchGate gate = (LanDispatchGate) value(service, "lanDispatchGate");
            LanChatStore store = (LanChatStore) value(service, "lanChatStore");
            assertNotNull(store);
            store.getWritableDatabase();

            LanNetworkPath path = LanNetworkPath.localInterfaceCandidate(
                    "peer-ack-queued-stale-test",
                    (Inet4Address) InetAddress.getByName("192.168.51.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.51.255"));
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion version = lifecycle.versionFor(path.identity());
            assertNotNull(version);
            owner = new LanPathResourceOwner(version, lifecycle);

            socket = new DatagramSocket(null);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            String fingerprint = path.diagnosticFingerprint();
            lease = runtime.register(fingerprint, socket, version, owner);
            LanChatDispatchContext context = LanChatDispatchContext.capture(
                    runtime, socket, fingerprint, lease.generation);
            assertNotNull(context);

            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, CountDownLatch> pending =
                    (ConcurrentHashMap<String, CountDownLatch>) value(
                            service, "pendingPeerChallenges");
            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, Object> pendingIngress =
                    (ConcurrentHashMap<String, Object>) value(
                            service, "pendingPeerChallengeIngress");
            pending.put(nonce, challengeLatch);
            Class<?> ingressType = Class.forName(
                    "com.example.devicefinder.TrackingService$PendingPeerChallengeIngress");
            Constructor<?> ingressConstructor =
                    ingressType.getDeclaredConstructor(LanChatDispatchContext.class);
            ingressConstructor.setAccessible(true);
            pendingIngress.put(nonce, ingressConstructor.newInstance(context));

            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, Long> routeVersions =
                    (ConcurrentHashMap<String, Long>) value(
                            service, "verifiedChatPeerRouteVersions");
            @SuppressWarnings("unchecked")
            ConcurrentHashMap<String, InetSocketAddress> compatibilityRoutes =
                    (ConcurrentHashMap<String, InetSocketAddress>) value(
                            service, "verifiedChatPeers");

            String senderPeerId = "queued-peer-ack-stale-sender";
            String peerIp = "192.168.51.30";
            int peerPort = 8888;
            String serviceInstanceId = (String) value(service, "serviceInstanceId");
            Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            JSONObject ack = LanP2pProtocol.create(
                    "peer.ack", senderPeerId, "android", "android-main");
            ack.put("reply_nonce", nonce);
            ack.put("listen_port", peerPort);
            ack.put("network_scope", "test-lan");
            byte[] encoded = LanP2pProtocol.encode(ack, secret);
            DatagramPacket packet = new DatagramPacket(encoded, encoded.length,
                    InetAddress.getByName(peerIp), peerPort);

            java.util.concurrent.ExecutorService control =
                    (java.util.concurrent.ExecutorService) value(
                            service, "lanChatControlExecutor");
            control.execute(() -> {
                blockerEntered.countDown();
                try {
                    releaseBlocker.await(5L, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue("control executor blocker must start",
                    blockerEntered.await(3L, TimeUnit.SECONDS));

            service.handleSecondaryLanRealtimePacket(
                    socket, packet, SystemClock.elapsedRealtime(), context);

            final LanPathResourceOwner admittedOwner = owner;
            final LanChatListenerRuntime.Lease admittedLease = lease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(admittedOwner.revoke());
                assertTrue(runtime.remove(admittedLease));
            });
            assertFalse("ingress context must be stale before queued handler starts",
                    context.isCurrent());

            releaseBlocker.countDown();
            CountDownLatch controlBarrier = new CountDownLatch(1);
            control.execute(controlBarrier::countDown);
            assertTrue("queued peer.ack must finish before the executor barrier",
                    controlBarrier.await(5L, TimeUnit.SECONDS));

            android.database.Cursor cursor = store.getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM lan_peers WHERE peer_id=?",
                    new String[]{senderPeerId});
            try {
                assertTrue(cursor.moveToFirst());
                assertEquals("pre-store Context gate must prevent the durable Peer row",
                        0, cursor.getInt(0));
            } finally {
                cursor.close();
            }
            assertTrue("stale queued challenge must not enter the Registry",
                    registry.getFreshPeerRouteBindings(
                            senderPeerId, SystemClock.elapsedRealtime()).isEmpty());
            assertFalse("stale queued challenge must not promote compatibility route",
                    compatibilityRoutes.containsKey(senderPeerId));
            assertFalse("stale queued challenge must not allocate a route version",
                    routeVersions.containsKey(senderPeerId));
            assertEquals("stale queued challenge must not complete its latch",
                    1L, challengeLatch.getCount());
            assertFalse("stale queued challenge must not receive admission marker",
                    store.hasFreshVerifiedPeerRoute(senderPeerId, peerIp, peerPort,
                            System.currentTimeMillis(), fingerprint, lease.generation,
                            serviceInstanceId));
        } finally {
            releaseBlocker.countDown();
            final LanPathResourceOwner cleanupOwner = owner;
            final LanChatListenerRuntime.Lease cleanupLease = lease;
            if (cleanupOwner != null && cleanupLease != null) {
                try {
                    LanDispatchGate cleanupGate =
                            (LanDispatchGate) value(service, "lanDispatchGate");
                    LanChatListenerRuntime cleanupRuntime =
                            (LanChatListenerRuntime) value(service, "lanChatListenerRuntime");
                    cleanupGate.withPathWrite(cleanupLease.pathVersion.pathIdentity, () -> {
                        cleanupOwner.revoke();
                        cleanupRuntime.remove(cleanupLease);
                    });
                } catch (Exception ignored) { }
            }
            if (socket != null) socket.close();
            try {
                Method clear = TrackingService.class.getDeclaredMethod(
                        "clearPendingPeerChallenge", String.class);
                clear.setAccessible(true);
                clear.invoke(service, nonce);
            } catch (Exception ignored) { }
            controller.destroy();
        }
    }

}
