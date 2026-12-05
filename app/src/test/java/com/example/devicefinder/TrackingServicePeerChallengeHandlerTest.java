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


    @Test
    public void samePathSocketReplacementCanReuseDurableRouteAndReserveOutboxAttempt()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket oldSocket = null;
        DatagramSocket newSocket = null;
        LanPathResourceOwner oldOwner = null;
        LanPathResourceOwner newOwner = null;
        LanChatListenerRuntime.Lease oldLease = null;
        LanChatListenerRuntime.Lease newLease = null;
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
                    "same-path-socket-replacement-test",
                    (Inet4Address) InetAddress.getByName("192.168.52.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.52.255"));
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion version = lifecycle.versionFor(path.identity());
            assertNotNull(version);
            String fingerprint = path.diagnosticFingerprint();
            String serviceInstanceId = (String) value(service, "serviceInstanceId");
            String peerId = "same-path-replacement-peer";
            String peerIp = "192.168.52.30";
            int peerPort = 8888;
            long now = System.currentTimeMillis();
            long expiresAt = now + 120_000L;

            oldOwner = new LanPathResourceOwner(version, lifecycle);
            oldSocket = new DatagramSocket(null);
            oldSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            oldLease = runtime.register(fingerprint, oldSocket, version, oldOwner);
            assertTrue("initial authenticated Peer row must be persisted",
                    store.upsertPeer(peerId, "android", "android-main", "test-lan",
                            peerIp, peerPort, now, expiresAt, fingerprint,
                            oldLease.generation, serviceInstanceId));
            registry.recordVerifiedPeer(peerId, fingerprint,
                    new InetSocketAddress(InetAddress.getByName(peerIp), peerPort),
                    now, expiresAt, oldSocket, oldLease.generation);
            assertTrue("initial route must be admitted after Registry registration",
                    store.markPeerRouteRegistryAdmitted(peerId, peerIp, peerPort,
                            now, fingerprint, oldLease.generation, serviceInstanceId));
            assertNotNull("the original listener must expose an authenticated route",
                    LanAdaptiveRouteSelector.selectPrimaryBinding(
                            registry, peerId, fingerprint, android.os.SystemClock.elapsedRealtime()));

            String messageId = "same-path-replacement-outbox-" + System.nanoTime();
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            assertTrue("fixed recipient snapshot must be created from the known Peer row",
                    store.enqueueWithRecipientSnapshot(messageId, localPeerId,
                            "same-path socket replacement test", now, Collections.emptyMap()));

            final LanPathResourceOwner retiringOwner = oldOwner;
            final LanChatListenerRuntime.Lease retiringLease = oldLease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(retiringOwner.revoke());
                assertTrue(runtime.remove(retiringLease));
            });
            assertTrue("retiring the socket removes its in-memory Registry route",
                    registry.getFreshPeerRouteBindings(
                            peerId, android.os.SystemClock.elapsedRealtime()).isEmpty());
            assertTrue("the durable route-admission marker currently survives socket retirement",
                    store.hasFreshVerifiedPeerRoute(peerId, peerIp, peerPort,
                            System.currentTimeMillis(), fingerprint,
                            version.pathGeneration, serviceInstanceId));

            newOwner = new LanPathResourceOwner(version, lifecycle);
            newSocket = new DatagramSocket(null);
            newSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            newLease = runtime.register(fingerprint, newSocket, version, newOwner);
            assertNotSame("Socket/Resource Lease identity must change", oldLease, newLease);
            assertEquals("the logical Path Generation remains unchanged",
                    oldLease.generation, newLease.generation);

            LanTransferPathSet pathSet = LanTransferPathSet.select(
                    Collections.<LanNetworkPath>emptyList(),
                    Collections.singletonList(path),
                    Collections.<String>emptySet());
            field(service, "lanChatListenerPathPlan").set(
                    service, LanChatListenerPathPlan.from(pathSet));
            field(service, "rescueSocketPathFingerprint").set(service, fingerprint);
            field(service, "rescueSocketRef").set(service, newSocket);
            java.util.concurrent.atomic.AtomicLong socketGeneration =
                    (java.util.concurrent.atomic.AtomicLong) value(service, "lanSocketGeneration");
            long currentSocketGeneration = 73L;
            socketGeneration.set(currentSocketGeneration);

            Method targetGate = TrackingService.class.getDeclaredMethod(
                    "isCurrentLanChatTargetBinding",
                    LanChatPathRegistry.RouteBinding.class,
                    DatagramSocket.class, long.class, String.class, InetSocketAddress.class);
            targetGate.setAccessible(true);
            boolean eligible = (Boolean) targetGate.invoke(service, null, newSocket,
                    currentSocketGeneration, peerId,
                    new InetSocketAddress(InetAddress.getByName(peerIp), peerPort));
            assertTrue("new Socket with the same Path Generation currently passes the "
                    + "production cached-route target gate using the old durable admission",
                    eligible);

            assertTrue("the fixed Outbox target can now reserve an attempt after that gate passes",
                    store.markAttempt(messageId, peerId, peerIp + ":" + peerPort, ""));
            android.database.Cursor attempts = store.getReadableDatabase().rawQuery(
                    "SELECT attempt_count,last_attempt_endpoint FROM lan_outbox_targets "
                            + "WHERE message_id=? AND peer_id=?",
                    new String[]{messageId, peerId});
            try {
                assertTrue(attempts.moveToFirst());
                assertEquals("the target send budget was charged", 1, attempts.getInt(0));
                assertEquals(peerIp + ":" + peerPort, attempts.getString(1));
            } finally {
                attempts.close();
            }
        } finally {
            final LanPathResourceOwner cleanupOldOwner = oldOwner;
            final LanChatListenerRuntime.Lease cleanupOldLease = oldLease;
            final LanPathResourceOwner cleanupNewOwner = newOwner;
            final LanChatListenerRuntime.Lease cleanupNewLease = newLease;
            try {
                if (cleanupNewOwner != null && cleanupNewLease != null) {
                    gateCleanup(service, cleanupNewOwner, cleanupNewLease);
                } else if (cleanupOldOwner != null && cleanupOldLease != null) {
                    gateCleanup(service, cleanupOldOwner, cleanupOldLease);
                }
            } catch (Exception ignored) { }
            if (oldSocket != null) oldSocket.close();
            if (newSocket != null) newSocket.close();
            controller.destroy();
        }
    }

    private static void gateCleanup(TrackingService service,
            LanPathResourceOwner owner, LanChatListenerRuntime.Lease lease) throws Exception {
        LanDispatchGate gate = (LanDispatchGate) value(service, "lanDispatchGate");
        LanChatListenerRuntime runtime =
                (LanChatListenerRuntime) value(service, "lanChatListenerRuntime");
        gate.withPathWrite(lease.pathVersion.pathIdentity, () -> {
            owner.revoke();
            runtime.remove(lease);
        });
    }


    @Test
    public void pathGenerationChangeRejectsPreviouslyAdmittedDurableRoute()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket oldSocket = null;
        DatagramSocket newSocket = null;
        LanPathResourceOwner oldOwner = null;
        LanPathResourceOwner newOwner = null;
        LanChatListenerRuntime.Lease oldLease = null;
        LanChatListenerRuntime.Lease newLease = null;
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
                    "path-generation-change-route-test",
                    (Inet4Address) InetAddress.getByName("192.168.53.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.53.255"));
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion oldVersion = lifecycle.versionFor(path.identity());
            assertNotNull(oldVersion);
            String fingerprint = path.diagnosticFingerprint();
            String serviceInstanceId = (String) value(service, "serviceInstanceId");
            String peerId = "path-generation-change-peer";
            String peerIp = "192.168.53.30";
            int peerPort = 8888;
            long now = System.currentTimeMillis();
            long expiresAt = now + 120_000L;

            oldOwner = new LanPathResourceOwner(oldVersion, lifecycle);
            oldSocket = new DatagramSocket(null);
            oldSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            oldLease = runtime.register(fingerprint, oldSocket, oldVersion, oldOwner);
            assertTrue(store.upsertPeer(peerId, "android", "android-main", "test-lan",
                    peerIp, peerPort, now, expiresAt, fingerprint,
                    oldLease.generation, serviceInstanceId));
            registry.recordVerifiedPeer(peerId, fingerprint,
                    new InetSocketAddress(InetAddress.getByName(peerIp), peerPort),
                    now, expiresAt, oldSocket, oldLease.generation);
            assertTrue(store.markPeerRouteRegistryAdmitted(peerId, peerIp, peerPort,
                    now, fingerprint, oldLease.generation, serviceInstanceId));

            String messageId = "path-generation-change-outbox-" + System.nanoTime();
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            assertTrue(store.enqueueWithRecipientSnapshot(messageId, localPeerId,
                    "path generation change test", now, Collections.emptyMap()));

            final LanPathResourceOwner retiringOwner = oldOwner;
            final LanChatListenerRuntime.Lease retiringLease = oldLease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(retiringOwner.revoke());
                assertTrue(runtime.remove(retiringLease));
            });

            lifecycle.reconcileCompletePlan(Collections.<LanNetworkPath>emptyList());
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion newVersion = lifecycle.versionFor(path.identity());
            assertNotNull(newVersion);
            assertNotEquals("re-added Path Identity must receive a new Path Generation",
                    oldVersion.pathGeneration, newVersion.pathGeneration);

            newOwner = new LanPathResourceOwner(newVersion, lifecycle);
            newSocket = new DatagramSocket(null);
            newSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            newLease = runtime.register(fingerprint, newSocket, newVersion, newOwner);

            LanTransferPathSet pathSet = LanTransferPathSet.select(
                    Collections.<LanNetworkPath>emptyList(),
                    Collections.singletonList(path),
                    Collections.<String>emptySet());
            field(service, "lanChatListenerPathPlan").set(
                    service, LanChatListenerPathPlan.from(pathSet));
            field(service, "rescueSocketPathFingerprint").set(service, fingerprint);
            field(service, "rescueSocketRef").set(service, newSocket);
            java.util.concurrent.atomic.AtomicLong socketGeneration =
                    (java.util.concurrent.atomic.AtomicLong) value(service, "lanSocketGeneration");
            long currentSocketGeneration = 74L;
            socketGeneration.set(currentSocketGeneration);

            Method targetGate = TrackingService.class.getDeclaredMethod(
                    "isCurrentLanChatTargetBinding",
                    LanChatPathRegistry.RouteBinding.class,
                    DatagramSocket.class, long.class, String.class, InetSocketAddress.class);
            targetGate.setAccessible(true);
            boolean eligible = (Boolean) targetGate.invoke(service, null, newSocket,
                    currentSocketGeneration, peerId,
                    new InetSocketAddress(InetAddress.getByName(peerIp), peerPort));
            assertFalse("new Path Generation must reject the old durable route admission",
                    eligible);
            assertFalse("the old admission tuple must no longer be fresh",
                    store.hasFreshVerifiedPeerRoute(peerId, peerIp, peerPort,
                            System.currentTimeMillis(), fingerprint,
                            newVersion.pathGeneration, serviceInstanceId));

            android.database.Cursor attempts = store.getReadableDatabase().rawQuery(
                    "SELECT attempt_count FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
                    new String[]{messageId, peerId});
            try {
                assertTrue(attempts.moveToFirst());
                assertEquals("rejected route must not consume the target attempt budget",
                        0, attempts.getInt(0));
            } finally {
                attempts.close();
            }
        } finally {
            final LanPathResourceOwner cleanupNewOwner = newOwner;
            final LanChatListenerRuntime.Lease cleanupNewLease = newLease;
            final LanPathResourceOwner cleanupOldOwner = oldOwner;
            final LanChatListenerRuntime.Lease cleanupOldLease = oldLease;
            try {
                if (cleanupNewOwner != null && cleanupNewLease != null) {
                    gateCleanup(service, cleanupNewOwner, cleanupNewLease);
                } else if (cleanupOldOwner != null && cleanupOldLease != null) {
                    gateCleanup(service, cleanupOldOwner, cleanupOldLease);
                }
            } catch (Exception ignored) { }
            if (oldSocket != null) oldSocket.close();
            if (newSocket != null) newSocket.close();
            controller.destroy();
        }
    }



    private static final class ForwardingDatagramSocket extends DatagramSocket {
        private final InetAddress forwardAddress;
        private final int forwardPort;
        private final DatagramSocket relaySocket;
        volatile InetSocketAddress requestedEndpoint;
        volatile String sendFailure;
        volatile int sendCalls;
        final java.util.List<byte[]> sentPayloads =
                new java.util.concurrent.CopyOnWriteArrayList<>();

        ForwardingDatagramSocket(InetAddress bindAddress,
                InetAddress forwardAddress, int forwardPort) throws java.net.SocketException {
            super(new InetSocketAddress(bindAddress, 0));
            this.forwardAddress = forwardAddress;
            this.forwardPort = forwardPort;
            this.relaySocket = new DatagramSocket();
        }

        @Override
        public void send(DatagramPacket packet) throws java.io.IOException {
            requestedEndpoint = new InetSocketAddress(packet.getAddress(), packet.getPort());
            sendCalls++;
            sentPayloads.add(java.util.Arrays.copyOfRange(
                    packet.getData(), packet.getOffset(), packet.getOffset() + packet.getLength()));
            DatagramPacket forwarded = new DatagramPacket(packet.getData(), packet.getOffset(),
                    packet.getLength(), forwardAddress, forwardPort);
            try {
                // Keep the production socket bound to the selected LAN interface, but use an
                // independent loopback relay for deterministic CI delivery to the test receiver.
                relaySocket.send(forwarded);
            } catch (java.io.IOException failure) {
                sendFailure = failure.getClass().getName() + ": " + failure.getMessage();
                throw failure;
            }
        }

        void sendRelayProbe() throws java.io.IOException {
            byte[] payload = "relay probe".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            relaySocket.send(new DatagramPacket(payload, payload.length, forwardAddress, forwardPort));
        }

        @Override
        public void close() {
            super.close();
            relaySocket.close();
        }
    }

    private static void publishPrimaryPath(TrackingService service, LanNetworkPath path,
            LanPathVersion version, LanPathResourceOwner owner,
            DatagramSocket socket, long socketGeneration) throws Exception {
        LanChatListenerInstance instance =
                new LanChatListenerInstance(path.diagnosticFingerprint(), version, owner);
        assertTrue("listener instance must attach the exact replacement socket",
                instance.attachSocket(socket));
        LanTransferPathSet pathSet = LanTransferPathSet.select(
                Collections.<LanNetworkPath>emptyList(),
                Collections.singletonList(path),
                Collections.<String>emptySet());
        field(service, "lanChatListenerPathPlan").set(
                service, LanChatListenerPathPlan.from(pathSet));
        field(service, "rescueSocketBoundPath").set(service, path);
        field(service, "activeLanChatListenerInstance").set(service, instance);
        field(service, "rescueSocketPathFingerprint").set(
                service, path.diagnosticFingerprint());
        field(service, "rescueSocketRef").set(service, socket);
        ((java.util.concurrent.atomic.AtomicLong) value(service, "lanSocketGeneration"))
                .set(socketGeneration);
    }

    @Test
    public void realOutboxSenderUsesSamePathReplacementButRejectsNewPathGeneration()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket receiver = null;
        DatagramSocket oldSocket = null;
        DatagramSocket samePathSocket = null;
        DatagramSocket changedPathSocket = null;
        LanPathResourceOwner oldOwner = null;
        LanPathResourceOwner samePathOwner = null;
        LanPathResourceOwner changedPathOwner = null;
        LanChatListenerRuntime.Lease oldLease = null;
        LanChatListenerRuntime.Lease samePathLease = null;
        LanChatListenerRuntime.Lease changedPathLease = null;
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

            Inet4Address localAddress = null;
            Inet4Address broadcastAddress = null;
            short prefixLength = -1;
            java.util.Enumeration<java.net.NetworkInterface> interfaces =
                    java.net.NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements() && localAddress == null) {
                java.net.NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback()) continue;
                for (java.net.InterfaceAddress interfaceAddress : networkInterface.getInterfaceAddresses()) {
                    InetAddress candidate = interfaceAddress.getAddress();
                    InetAddress candidateBroadcast = interfaceAddress.getBroadcast();
                    short candidatePrefix = interfaceAddress.getNetworkPrefixLength();
                    if (candidate instanceof Inet4Address && candidate.isSiteLocalAddress()
                            && !candidate.isLoopbackAddress()
                            && candidateBroadcast instanceof Inet4Address
                            && candidatePrefix > 0 && candidatePrefix <= 30) {
                        localAddress = (Inet4Address) candidate;
                        broadcastAddress = (Inet4Address) candidateBroadcast;
                        prefixLength = candidatePrefix;
                        break;
                    }
                }
            }
            assertNotNull("CI must expose a site-local IPv4 interface for the real UDP integration",
                    localAddress);
            long localValue = ((long) (localAddress.getAddress()[0] & 0xff) << 24)
                    | ((long) (localAddress.getAddress()[1] & 0xff) << 16)
                    | ((long) (localAddress.getAddress()[2] & 0xff) << 8)
                    | (long) (localAddress.getAddress()[3] & 0xff);
            long mask = (0xffffffffL << (32 - prefixLength)) & 0xffffffffL;
            long network = localValue & mask;
            long broadcast = network | (~mask & 0xffffffffL);
            long peerValue = network + 1L;
            if (peerValue == localValue) peerValue++;
            if (peerValue >= broadcast) peerValue = network + 1L;
            assertTrue("selected peer address must be a different usable host on the same subnet",
                    peerValue != localValue && peerValue > network && peerValue < broadcast);
            byte[] peerBytes = new byte[] {
                    (byte) (peerValue >>> 24), (byte) (peerValue >>> 16),
                    (byte) (peerValue >>> 8), (byte) peerValue
            };
            Inet4Address peerAddress = (Inet4Address) InetAddress.getByAddress(peerBytes);
            // Outbox recipient snapshots only retain protocol chat ports. Bind one of those
            // ports so the test exercises the same endpoint shape as a real LAN peer.
            receiver = new DatagramSocket(new InetSocketAddress(8890));
            receiver.setSoTimeout(1500);
            String peerIp = peerAddress.getHostAddress();
            int peerPort = receiver.getLocalPort();

            LanNetworkPath path = LanNetworkPath.localInterfaceCandidate(
                    "outbox-real-send-local-interface",
                    localAddress, prefixLength, broadcastAddress);
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion originalVersion = lifecycle.versionFor(path.identity());
            assertNotNull(originalVersion);
            String fingerprint = path.diagnosticFingerprint();
            String serviceInstanceId = (String) value(service, "serviceInstanceId");
            String peerId = "outbox-real-send-peer";
            long now = System.currentTimeMillis();
            long expiresAt = now + 120_000L;

            oldOwner = new LanPathResourceOwner(originalVersion, lifecycle);
            oldSocket = new DatagramSocket(null);
            oldSocket.bind(new InetSocketAddress(localAddress, 0));
            oldLease = runtime.register(fingerprint, oldSocket, originalVersion, oldOwner);
            assertTrue(store.upsertPeer(peerId, "android", "android-main", "test-lan",
                    peerIp, peerPort, now, expiresAt, fingerprint,
                    oldLease.generation, serviceInstanceId));
            registry.recordVerifiedPeer(peerId, fingerprint,
                    new InetSocketAddress(peerAddress, peerPort), now, expiresAt,
                    oldSocket, oldLease.generation);
            assertTrue(store.markPeerRouteRegistryAdmitted(peerId, peerIp, peerPort,
                    now, fingerprint, oldLease.generation, serviceInstanceId));

            final LanPathResourceOwner retiringOldOwner = oldOwner;
            final LanChatListenerRuntime.Lease retiringOldLease = oldLease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(retiringOldOwner.revoke());
                assertTrue(runtime.remove(retiringOldLease));
            });

            samePathOwner = new LanPathResourceOwner(originalVersion, lifecycle);
            samePathSocket = new ForwardingDatagramSocket(localAddress, InetAddress.getByName("127.0.0.1"), peerPort);
            samePathLease = runtime.register(
                    fingerprint, samePathSocket, originalVersion, samePathOwner);
            assertEquals("same-path socket replacement retains Path Generation",
                    oldLease.generation, samePathLease.generation);
            publishPrimaryPath(service, path, originalVersion, samePathOwner,
                    samePathSocket, 73L);
            // The sender integration test starts after the replacement listener has
            // completed a fresh authenticated admission. Durable-route inheritance across
            // socket replacement is covered independently by the target-gate/markAttempt test.
            registry.recordVerifiedPeer(peerId, fingerprint,
                    new InetSocketAddress(peerAddress, peerPort), System.currentTimeMillis(),
                    expiresAt, samePathSocket, samePathLease.generation);

            Method transmit = TrackingService.class.getDeclaredMethod(
                    "transmitLocalUdpMessage", String.class, String.class);
            transmit.setAccessible(true);
            String firstMessageId = "outbox-real-same-path-" + System.nanoTime();
            String firstBody = "real UDP send after same-path socket replacement";
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            assertTrue(store.enqueueWithRecipientSnapshot(firstMessageId, localPeerId,
                    firstBody, now, Collections.emptyMap()));
            assertEquals("the fixed recipient snapshot must contain the authenticated peer",
                    1, store.loadTargets(firstMessageId).size());
            assertTrue("durable admission marker must survive same-path socket replacement",
                    store.hasFreshVerifiedPeerRoute(peerId, peerIp, peerPort,
                            System.currentTimeMillis(), fingerprint,
                            originalVersion.pathGeneration, serviceInstanceId));
            assertEquals(1, runtime.unicastListenerCount());
            assertEquals(1, registry.unicastListenerCount());
            assertNotNull(runtime.get(fingerprint));
            assertTrue(LanChatCachedRoutePolicy.isEligible(true, true,
                    localAddress, prefixLength, peerAddress));
            Method targetGate = TrackingService.class.getDeclaredMethod(
                    "isCurrentLanChatTargetBinding", LanChatPathRegistry.RouteBinding.class,
                    DatagramSocket.class, long.class, String.class, InetSocketAddress.class);
            targetGate.setAccessible(true);
            assertTrue("the production target gate must admit the inherited same-path route",
                    (Boolean) targetGate.invoke(service, null, samePathSocket, 73L,
                            peerId, new InetSocketAddress(peerAddress, peerPort)));
            Method usablePath = TrackingService.class.getDeclaredMethod("hasUsableWifiLanPath");
            usablePath.setAccessible(true);
            assertTrue("the current primary listener path must be usable",
                    (Boolean) usablePath.invoke(service));

            ForwardingDatagramSocket forwardingSocket =
                    (ForwardingDatagramSocket) samePathSocket;
            forwardingSocket.sendRelayProbe();
            DatagramPacket relayProbe = new DatagramPacket(new byte[64], 64);
            receiver.receive(relayProbe);
            assertEquals("relay probe", new String(relayProbe.getData(), relayProbe.getOffset(),
                    relayProbe.getLength(), java.nio.charset.StandardCharsets.UTF_8));

            transmit.invoke(service, firstBody, firstMessageId);
            System.out.println("OUTBOX_GATE_DIAGNOSTIC messageId=" + firstMessageId
                    + " sendCalls=" + forwardingSocket.sendCalls
                    + " serviceDestroyed=" + value(service, "serviceDestroyed")
                    + " socketCurrent=" + (value(service, "rescueSocketRef") == samePathSocket)
                    + " socketGeneration=" + value(service, "lanSocketGeneration")
                    + " targetCount=" + store.loadTargets(firstMessageId).size()
                    + " targets=" + store.loadTargets(firstMessageId).stream()
                            .map(target -> target.peerId + ":" + target.status + ":" + target.endpointIp
                                    + ":" + target.endpointPort)
                            .collect(java.util.stream.Collectors.toList()));
            assertTrue("Outbox sender must invoke the forwarding DatagramSocket.send seam",
                    forwardingSocket.sendCalls > 0);
            assertNotNull("Outbox sender must reach the real DatagramSocket send seam",
                    forwardingSocket.requestedEndpoint);
            assertNull("underlying DatagramSocket.send must succeed; calls="
                    + ((ForwardingDatagramSocket) samePathSocket).sendCalls
                    + ", failure=" + ((ForwardingDatagramSocket) samePathSocket).sendFailure,
                    ((ForwardingDatagramSocket) samePathSocket).sendFailure);

            java.lang.reflect.Field secretField =
                    TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            boolean senderEmittedExpectedMessage = false;
            java.util.List<String> observedPacketTypes = new java.util.ArrayList<>();
            for (byte[] payload : forwardingSocket.sentPayloads) {
                JSONObject candidate = LanP2pProtocol.decode(payload, 0, payload.length, secret);
                observedPacketTypes.add(candidate.optString("type"));
                if ("chat.message".equals(candidate.optString("type"))
                        && firstMessageId.equals(candidate.optString("message_id"))) {
                    senderEmittedExpectedMessage = true;
                }
            }
            System.out.println("OUTBOX_SEND_DIAGNOSTIC messageId=" + firstMessageId
                    + " observedTypes=" + observedPacketTypes
                    + " sendCalls=" + forwardingSocket.sendCalls
                    + " endpoint=" + forwardingSocket.requestedEndpoint
                    + " payloadCount=" + forwardingSocket.sentPayloads.size());
            assertTrue("real Outbox sender must pass the matching chat.message through the "
                    + "production DatagramSocket seam; observed types=" + observedPacketTypes
                    + ", sendCalls=" + forwardingSocket.sendCalls
                    + ", endpoint=" + forwardingSocket.requestedEndpoint,
                    senderEmittedExpectedMessage);
            JSONObject decoded = null;
            DatagramPacket received = null;
            long receiveDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(1500L);
            while (System.nanoTime() < receiveDeadline) {
                byte[] receivedBytes = new byte[2048];
                received = new DatagramPacket(receivedBytes, receivedBytes.length);
                receiver.receive(received);
                JSONObject candidate = LanP2pProtocol.decode(
                        received.getData(), received.getOffset(), received.getLength(), secret);
                if ("chat.message".equals(candidate.optString("type"))
                        && firstMessageId.equals(candidate.optString("message_id"))) {
                    decoded = candidate;
                    break;
                }
            }
            assertNotNull("real Outbox sender must emit the matching chat.message datagram", decoded);
            assertEquals(firstBody, decoded.optString("body"));
            assertEquals(peerPort, received.getPort());
            assertEquals("production dispatch must retain the authenticated peer endpoint",
                    new InetSocketAddress(peerAddress, peerPort),
                    ((ForwardingDatagramSocket) samePathSocket).requestedEndpoint);

            java.util.concurrent.ExecutorService peerExecutor =
                    (java.util.concurrent.ExecutorService) value(service, "lanChatPeerExecutor");
            peerExecutor.submit(() -> { }).get(2, TimeUnit.SECONDS);
            android.database.Cursor firstAttempt = store.getReadableDatabase().rawQuery(
                    "SELECT attempt_count,last_attempt_endpoint,last_sent_endpoint "
                            + "FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
                    new String[]{firstMessageId, peerId});
            try {
                assertTrue(firstAttempt.moveToFirst());
                assertEquals("real sender must charge exactly one target attempt",
                        1, firstAttempt.getInt(0));
                assertEquals(peerIp + ":" + peerPort, firstAttempt.getString(1));
                assertEquals("successful UDP send must persist last_sent_endpoint",
                        peerIp + ":" + peerPort, firstAttempt.getString(2));
            } finally {
                firstAttempt.close();
            }

            final LanPathResourceOwner retiringSamePathOwner = samePathOwner;
            final LanChatListenerRuntime.Lease retiringSamePathLease = samePathLease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(retiringSamePathOwner.revoke());
                assertTrue(runtime.remove(retiringSamePathLease));
            });
            lifecycle.reconcileCompletePlan(Collections.<LanNetworkPath>emptyList());
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion changedVersion = lifecycle.versionFor(path.identity());
            assertNotNull(changedVersion);
            assertNotEquals("re-adding the path must create a new Path Generation",
                    originalVersion.pathGeneration, changedVersion.pathGeneration);

            changedPathOwner = new LanPathResourceOwner(changedVersion, lifecycle);
            changedPathSocket = new DatagramSocket(null);
            changedPathSocket.bind(new InetSocketAddress(localAddress, 0));
            changedPathLease = runtime.register(
                    fingerprint, changedPathSocket, changedVersion, changedPathOwner);
            publishPrimaryPath(service, path, changedVersion, changedPathOwner,
                    changedPathSocket, 74L);

            String secondMessageId = "outbox-real-new-path-generation-" + System.nanoTime();
            String secondBody = "must not send on a new Path Generation";
            assertTrue(store.enqueueWithRecipientSnapshot(secondMessageId, localPeerId,
                    secondBody, System.currentTimeMillis(), Collections.emptyMap()));
            transmit.invoke(service, secondBody, secondMessageId);

            receiver.setSoTimeout(500);
            try {
                DatagramPacket unexpected = new DatagramPacket(
                        new byte[2048], 2048);
                receiver.receive(unexpected);
                JSONObject unexpectedPacket = LanP2pProtocol.decode(
                        unexpected.getData(), unexpected.getOffset(),
                        unexpected.getLength(), secret);
                assertNotEquals("old durable route must not authorize a datagram on the new Path Generation",
                        secondMessageId, unexpectedPacket.optString("message_id"));
            } catch (java.net.SocketTimeoutException expected) {
                // No UDP datagram is the expected fail-closed result for the new generation.
            }

            android.database.Cursor secondAttempt = store.getReadableDatabase().rawQuery(
                    "SELECT attempt_count FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
                    new String[]{secondMessageId, peerId});
            try {
                assertTrue(secondAttempt.moveToFirst());
                assertEquals("rejected stale route must not consume the target send budget",
                        0, secondAttempt.getInt(0));
            } finally {
                secondAttempt.close();
            }
        } finally {
            try {
                if (changedPathOwner != null && changedPathLease != null) {
                    gateCleanup(service, changedPathOwner, changedPathLease);
                }
                if (samePathOwner != null && samePathLease != null) {
                    gateCleanup(service, samePathOwner, samePathLease);
                }
                if (oldOwner != null && oldLease != null) {
                    gateCleanup(service, oldOwner, oldLease);
                }
            } catch (Exception ignored) { }
            if (receiver != null) receiver.close();
            if (oldSocket != null) oldSocket.close();
            if (samePathSocket != null) samePathSocket.close();
            if (changedPathSocket != null) changedPathSocket.close();
            controller.destroy();
        }
    }

}
