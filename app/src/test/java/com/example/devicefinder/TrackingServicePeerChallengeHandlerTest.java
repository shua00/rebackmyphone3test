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

    private static String describeLanChatThreads() {
        StringBuilder result = new StringBuilder();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (!thread.getName().contains("LanChat")) continue;
            result.append(thread.getName()).append('/').append(thread.getState()).append(':');
            for (StackTraceElement frame : thread.getStackTrace()) {
                result.append(frame.getClassName()).append('.').append(frame.getMethodName()).append(" <- ");
            }
            result.append(" | ");
        }
        return result.toString();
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

    private static boolean awaitThreadFrame(String threadName, String className,
            String methodName, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (!threadName.equals(thread.getName()) || !thread.isAlive()) continue;
                for (StackTraceElement frame : thread.getStackTrace()) {
                    if (className.equals(frame.getClassName())
                            && methodName.equals(frame.getMethodName())) return true;
                }
            }
            Thread.sleep(5L);
        }
        return false;
    }

    private static boolean awaitSuccessfulSendEndpoint(LanChatStore store, String messageId,
            String peerId, String endpoint, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            android.database.Cursor cursor = null;
            try {
                cursor = store.getReadableDatabase().rawQuery(
                        "SELECT last_sent_endpoint FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
                        new String[]{messageId, peerId});
                if (cursor.moveToFirst() && endpoint.equals(cursor.getString(0))) return true;
            } finally {
                if (cursor != null) cursor.close();
            }
            Thread.sleep(5L);
        }
        return false;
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
    public void peerAckRevokedDuringSqliteUpsertCommitsOnlyUnadmittedRouteHint()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket socket = null;
        LanPathResourceOwner owner = null;
        LanChatListenerRuntime.Lease lease = null;
        android.database.sqlite.SQLiteDatabase blocker = null;
        boolean blockerTransaction = false;
        String nonce = "peer-ack-db-race-" + System.nanoTime();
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
            assertNotNull(store);
            store.getWritableDatabase();

            LanNetworkPath path = LanNetworkPath.localInterfaceCandidate(
                    "peer-ack-db-race-test",
                    (Inet4Address) InetAddress.getByName("192.168.52.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.52.255"));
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

            String senderPeerId = "peer-ack-db-race-sender";
            String peerIp = "192.168.52.30";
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

            // Hold a real SQLite writer transaction on a second connection. The production
            // control worker must pass its pre-store Context gate, then block inside upsertPeer.
            java.io.File databaseFile = service.getDatabasePath("lan_p2p_delivery.db");
            assertTrue("service SQLite database must exist", databaseFile.isFile());
            blocker = android.database.sqlite.SQLiteDatabase.openDatabase(
                    databaseFile.getAbsolutePath(), null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READWRITE);
            blocker.beginTransaction();
            blockerTransaction = true;
            blocker.execSQL("INSERT OR REPLACE INTO lan_meta(key,value) VALUES('test_peer_ack_lock','held')");

            service.handleSecondaryLanRealtimePacket(
                    socket, packet, SystemClock.elapsedRealtime(), context);
            assertTrue("control worker must reach the production SQLite upsert before revocation",
                    awaitThreadFrame("LanChat-Control", LanChatStore.class.getName(),
                            "upsertPeer", 5000L));

            final LanPathResourceOwner admittedOwner = owner;
            final LanChatListenerRuntime.Lease admittedLease = lease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue("test must revoke the exact Path Owner", admittedOwner.revoke());
                assertTrue("test must remove the exact Listener Lease", runtime.remove(admittedLease));
            });
            assertFalse("Context must be stale while SQLite upsert is blocked", context.isCurrent());

            blocker.setTransactionSuccessful();
            blocker.endTransaction();
            blockerTransaction = false;
            blocker.close();
            blocker = null;

            java.util.concurrent.ExecutorService control =
                    (java.util.concurrent.ExecutorService) value(service, "lanChatControlExecutor");
            CountDownLatch controlBarrier = new CountDownLatch(1);
            control.execute(controlBarrier::countDown);
            assertTrue("peer.ack worker must finish after SQLite lock release",
                    controlBarrier.await(5L, TimeUnit.SECONDS));

            android.database.Cursor cursor = store.getReadableDatabase().rawQuery(
                    "SELECT endpoint_ip,endpoint_port,verified_route_admitted "
                            + "FROM lan_peers WHERE peer_id=?",
                    new String[]{senderPeerId});
            try {
                assertTrue("SQLite upsert may commit its non-authorizing route hint", cursor.moveToFirst());
                assertEquals(peerIp, cursor.getString(0));
                assertEquals(peerPort, cursor.getInt(1));
                assertEquals("revoked ingress must not promote the durable Registry-admission marker",
                        0, cursor.getInt(2));
            } finally {
                cursor.close();
            }
            assertFalse("unadmitted durable hint must not pass the exact route fallback gate",
                    store.hasFreshVerifiedPeerRoute(senderPeerId, peerIp, peerPort,
                            System.currentTimeMillis(), fingerprint, lease.generation, serviceInstanceId));
            assertTrue("revoked route must not be inserted into the Registry",
                    registry.getFreshPeerRouteBindings(
                            senderPeerId, SystemClock.elapsedRealtime()).isEmpty());
            assertFalse("revoked route must not update compatibility endpoint cache",
                    compatibilityRoutes.containsKey(senderPeerId));
            assertFalse("revoked route must not allocate compatibility route version",
                    routeVersions.containsKey(senderPeerId));
            assertEquals("revoked challenge must not release its waiter", 1L, challengeLatch.getCount());
        } finally {
            if (blockerTransaction && blocker != null) {
                try {
                    blocker.setTransactionSuccessful();
                    blocker.endTransaction();
                } catch (Exception ignored) { }
            }
            if (blocker != null) blocker.close();
            final LanPathResourceOwner cleanupOwner = owner;
            final LanChatListenerRuntime.Lease cleanupLease = lease;
            if (cleanupOwner != null && cleanupLease != null) {
                try {
                    LanDispatchGate cleanupGate = (LanDispatchGate) value(service, "lanDispatchGate");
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
    public void peerAckRevokedWhileRegistryMarkerSqliteTransactionBlockedCommitsOnlyPriorAdmission()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket socket = null;
        LanPathResourceOwner owner = null;
        LanChatListenerRuntime.Lease lease = null;
        android.database.sqlite.SQLiteDatabase blocker = null;
        boolean blockerTransaction = false;
        String nonce = "peer-ack-db-race-" + System.nanoTime();
        CountDownLatch challengeLatch = new CountDownLatch(1);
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
                    "peer-ack-db-race-test",
                    (Inet4Address) InetAddress.getByName("192.168.52.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.52.255"));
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

            String senderPeerId = "peer-ack-db-race-sender";
            String peerIp = "192.168.52.30";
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

            java.io.File databaseFile = service.getDatabasePath("lan_p2p_delivery.db");
            assertTrue("service SQLite database must exist", databaseFile.isFile());

            // First block the real upsert. While it is held, acquire the Registry monitor;
            // then release the upsert so the worker deterministically stops at Registry admission.
            blocker = android.database.sqlite.SQLiteDatabase.openDatabase(
                    databaseFile.getAbsolutePath(), null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READWRITE);
            blocker.beginTransaction();
            blockerTransaction = true;
            blocker.execSQL("INSERT OR REPLACE INTO lan_meta(key,value) "
                    + "VALUES('test_peer_upsert_lock','held')");
            service.handleSecondaryLanRealtimePacket(
                    socket, packet, SystemClock.elapsedRealtime(), context);
            assertTrue("control worker must reach the real peer upsert before the Registry barrier",
                    awaitThreadFrame("LanChat-Control", LanChatStore.class.getName(),
                            "upsertPeer", 5000L));

            synchronized (registry) {
                blocker.setTransactionSuccessful();
                blocker.endTransaction();
                blockerTransaction = false;
                assertTrue("upsert must complete and worker must block at Registry admission",
                        awaitThreadFrame("LanChat-Control", LanChatPathRegistry.class.getName(),
                                "recordVerifiedPeer", 5000L));
                blocker.beginTransaction();
                blockerTransaction = true;
                blocker.execSQL("INSERT OR REPLACE INTO lan_meta(key,value) "
                        + "VALUES('test_peer_marker_lock','held')");
            }

            assertTrue("control worker must enter the real marker transaction while writer-locked",
                    awaitThreadFrame("LanChat-Control", LanChatStore.class.getName(),
                            "markPeerRouteRegistryAdmitted", 5000L));
            assertEquals("Registry admission must already exist before the durable marker transaction",
                    1, registry.getFreshPeerRouteBindings(
                            senderPeerId, SystemClock.elapsedRealtime()).size());
            assertTrue("Context must still be current before the test revokes it", context.isCurrent());
            Thread.sleep(100L);
            assertEquals("marker must remain uncommitted while the second SQLite writer holds the lock",
                    1L, challengeLatch.getCount());

            final LanPathResourceOwner retiringOwner = owner;
            final LanChatListenerRuntime.Lease retiringLease = lease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue("test must revoke the exact Path Owner", retiringOwner.revoke());
                assertTrue("test must remove the exact Listener Lease", runtime.remove(retiringLease));
            });
            assertFalse("ingress Context must be stale while the marker transaction is blocked",
                    context.isCurrent());

            blocker.setTransactionSuccessful();
            blocker.endTransaction();
            blockerTransaction = false;
            blocker.close();
            blocker = null;

            java.util.concurrent.ExecutorService control =
                    (java.util.concurrent.ExecutorService) value(service, "lanChatControlExecutor");
            CountDownLatch controlBarrier = new CountDownLatch(1);
            control.execute(controlBarrier::countDown);
            assertTrue("peer.ack worker must finish after the marker transaction is released",
                    controlBarrier.await(5L, TimeUnit.SECONDS));

            android.database.Cursor cursor = store.getReadableDatabase().rawQuery(
                    "SELECT endpoint_ip,endpoint_port,verified_route_admitted "
                            + "FROM lan_peers WHERE peer_id=?",
                    new String[]{senderPeerId});
            try {
                assertTrue("prior authenticated peer row must remain durable", cursor.moveToFirst());
                assertEquals(peerIp, cursor.getString(0));
                assertEquals(peerPort, cursor.getInt(1));
                assertEquals("marker transaction may commit its prior Registry admission after revoke",
                        1, cursor.getInt(2));
            } finally {
                cursor.close();
            }
            assertTrue("the exact durable admission tuple must remain recorded",
                    store.hasFreshVerifiedPeerRoute(senderPeerId, peerIp, peerPort,
                            System.currentTimeMillis(), fingerprint, lease.generation,
                            serviceInstanceId));
            assertTrue("revocation must remove the old Registry route",
                    registry.getFreshPeerRouteBindings(
                            senderPeerId, SystemClock.elapsedRealtime()).isEmpty());
            assertFalse("old Listener Context cannot authorize a target after revoke",
                    context.isCurrent());
            assertFalse("late marker completion must not promote compatibility endpoint cache",
                    compatibilityRoutes.containsKey(senderPeerId));
            assertFalse("late marker completion must not allocate compatibility route version",
                    routeVersions.containsKey(senderPeerId));
            assertFalse("late marker completion must not update compatibility freshness",
                    compatibilitySeen.containsKey(senderPeerId));
            assertEquals("late marker completion must not release the challenge waiter",
                    1L, challengeLatch.getCount());
        } finally {
            if (blockerTransaction && blocker != null) {
                try {
                    blocker.setTransactionSuccessful();
                    blocker.endTransaction();
                } catch (Exception ignored) { }
            }
            if (blocker != null) blocker.close();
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
    public void lateRegistryAdmissionMarkerAfterRevokeCannotAuthorizeRetiredListener()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket socket = null;
        LanPathResourceOwner owner = null;
        LanChatListenerRuntime.Lease lease = null;
        String peerId = "late-registry-marker-peer";
        String peerIp = "192.168.53.30";
        int peerPort = 8888;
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
            assertNotNull(store);
            store.getWritableDatabase();

            LanNetworkPath path = LanNetworkPath.localInterfaceCandidate(
                    "late-registry-marker-test",
                    (Inet4Address) InetAddress.getByName("192.168.53.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.53.255"));
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion version = lifecycle.versionFor(path.identity());
            assertNotNull(version);
            owner = new LanPathResourceOwner(version, lifecycle);
            socket = new DatagramSocket(null);
            socket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            String fingerprint = path.diagnosticFingerprint();
            lease = runtime.register(fingerprint, socket, version, owner);
            publishPrimaryPath(service, path, version, owner, socket, lease.generation);

            InetAddress peerAddress = InetAddress.getByName(peerIp);
            InetSocketAddress endpoint = new InetSocketAddress(peerAddress, peerPort);
            long wallNow = System.currentTimeMillis();
            long wallExpiresAt = wallNow + 120_000L;
            long elapsedNow = SystemClock.elapsedRealtime();
            long elapsedExpiresAt = elapsedNow + 120_000L;
            String serviceInstanceId = (String) value(service, "serviceInstanceId");
            assertTrue("authenticated route hint must commit before Registry admission",
                    store.upsertPeer(peerId, "android", "android-main", "test-lan",
                            peerIp, peerPort, wallNow, wallExpiresAt, fingerprint,
                            lease.generation, serviceInstanceId));
            assertNotNull("current Listener must admit the exact verified endpoint",
                    registry.recordVerifiedPeer(peerId, fingerprint, endpoint,
                            elapsedNow, elapsedExpiresAt, socket, lease.generation));
            assertEquals(1, registry.getFreshPeerRouteBindings(
                    peerId, SystemClock.elapsedRealtime()).size());

            final LanPathResourceOwner retiringOwner = owner;
            final LanChatListenerRuntime.Lease retiringLease = lease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(retiringOwner.revoke());
                assertTrue(runtime.remove(retiringLease));
            });
            assertFalse("old Listener Context must no longer be current",
                    LanChatDispatchContext.capture(runtime, socket, fingerprint,
                            lease.generation) != null);

            // Model a delayed SQLite marker transaction that commits after the Listener revoke.
            // The marker is durable metadata only; it cannot recreate the retired Registry route.
            long markerNow = System.currentTimeMillis();
            assertTrue("late marker CAS may still commit for the old exact epoch",
                    store.markPeerRouteRegistryAdmitted(peerId, peerIp, peerPort, markerNow,
                            fingerprint, lease.generation, serviceInstanceId));
            assertTrue("test must expose the stale durable marker after its late commit",
                    store.hasFreshVerifiedPeerRoute(peerId, peerIp, peerPort, markerNow,
                            fingerprint, lease.generation, serviceInstanceId));
            assertTrue("retired Listener must have no current Registry binding",
                    registry.getFreshPeerRouteBindings(
                            peerId, SystemClock.elapsedRealtime()).isEmpty());

            Method sendGate = TrackingService.class.getDeclaredMethod(
                    "isCurrentLanChatTargetBinding", LanChatPathRegistry.RouteBinding.class,
                    DatagramSocket.class, long.class, String.class, InetSocketAddress.class);
            sendGate.setAccessible(true);
            assertFalse("durable admission marker alone must not authorize the retired Socket",
                    (Boolean) sendGate.invoke(service, null, socket, lease.generation, peerId, endpoint));
            Method routeLookup = TrackingService.class.getDeclaredMethod(
                    "hasFreshLanChatPeerRoute", String.class);
            routeLookup.setAccessible(true);
            assertFalse("peer-wide compatibility cache/DB marker cannot recreate a live Registry route",
                    (Boolean) routeLookup.invoke(service, peerId));
        } finally {
            final LanPathResourceOwner cleanupOwner = owner;
            final LanChatListenerRuntime.Lease cleanupLease = lease;
            if (cleanupOwner != null && cleanupLease != null) {
                try {
                    LanDispatchGate cleanupGate = (LanDispatchGate) value(service, "lanDispatchGate");
                    LanChatListenerRuntime cleanupRuntime =
                            (LanChatListenerRuntime) value(service, "lanChatListenerRuntime");
                    cleanupGate.withPathWrite(cleanupLease.pathVersion.pathIdentity, () -> {
                        cleanupOwner.revoke();
                        cleanupRuntime.remove(cleanupLease);
                    });
                } catch (Exception ignored) { }
            }
            if (socket != null) socket.close();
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



    private static final class CountingDatagramSocket extends DatagramSocket {
        volatile int sendCalls;

        CountingDatagramSocket(InetSocketAddress bindAddress) throws java.net.SocketException {
            super(bindAddress);
        }

        @Override
        public void send(DatagramPacket packet) throws java.io.IOException {
            sendCalls++;
            super.send(packet);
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
    public void realOutboxSenderSendsAfterAttemptReservationAndRejectsNewPathGeneration()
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

            java.lang.reflect.Field secretField =
                    TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);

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
            LanChatStore.Target reservedTarget = store.loadTargets(firstMessageId).get(0);
            assertEquals("markAttempt must reserve exactly one recipient attempt",
                    1, reservedTarget.attemptCount);
            assertEquals("attempt reservation is represented by the sent state",
                    "sent", reservedTarget.status);
            assertFalse("reserved send state is not a final ACK",
                    store.isTargetAcked(firstMessageId, peerId));
            assertEquals("real Outbox sender must invoke the leased UDP socket exactly once",
                    1, forwardingSocket.sendCalls);

            DatagramPacket firstDatagram = new DatagramPacket(new byte[2048], 2048);
            receiver.receive(firstDatagram);
            JSONObject firstPacket = LanP2pProtocol.decode(firstDatagram.getData(),
                    firstDatagram.getOffset(), firstDatagram.getLength(), secret);
            assertEquals("chat.message", firstPacket.optString("type"));
            assertEquals(firstMessageId, firstPacket.optString("message_id"));
            assertEquals(firstBody, firstPacket.optString("body"));

            assertTrue("successful-send endpoint is persisted asynchronously after UDP dispatch",
                    awaitSuccessfulSendEndpoint(store, firstMessageId, peerId,
                            peerIp + ":" + peerPort, 3000L));

            android.database.Cursor firstAttempt = store.getReadableDatabase().rawQuery(
                    "SELECT attempt_count,last_attempt_endpoint,last_sent_endpoint "
                            + "FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
                    new String[]{firstMessageId, peerId});
            try {
                assertTrue(firstAttempt.moveToFirst());
                assertEquals(1, firstAttempt.getInt(0));
                assertEquals(peerIp + ":" + peerPort, firstAttempt.getString(1));
                assertEquals("successful UDP send must persist the actual target endpoint",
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


    @Test
    public void authenticatedAcksQueuedBeforeSamePathRebindPersistWithoutOldSocketAuthority()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        CountingDatagramSocket oldSocket = null;
        DatagramSocket replacementSocket = null;
        LanPathResourceOwner oldOwner = null;
        LanPathResourceOwner replacementOwner = null;
        LanChatListenerRuntime.Lease oldLease = null;
        LanChatListenerRuntime.Lease replacementLease = null;
        CountDownLatch blockerEntered = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);
        String peerId = "ack-queue-revoke-peer";
        String fragmentMessageId = "ack-queue-fragment-" + System.nanoTime();
        String finalMessageId = "ack-queue-final-" + System.nanoTime();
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
                    "ack-queue-revoke-same-path",
                    (Inet4Address) InetAddress.getByName("192.168.52.2"),
                    24,
                    (Inet4Address) InetAddress.getByName("192.168.52.255"));
            lifecycle.reconcileCompletePlan(Collections.singletonList(path));
            LanPathVersion version = lifecycle.versionFor(path.identity());
            assertNotNull(version);
            String fingerprint = path.diagnosticFingerprint();
            oldOwner = new LanPathResourceOwner(version, lifecycle);
            oldSocket = new CountingDatagramSocket(
                    new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            oldLease = runtime.register(fingerprint, oldSocket, version, oldOwner);
            LanChatDispatchContext oldContext = LanChatDispatchContext.capture(
                    runtime, oldSocket, fingerprint, oldLease.generation);
            assertNotNull(oldContext);
            assertTrue(oldContext.isCurrent());

            InetAddress peerAddress = InetAddress.getByName("192.168.52.30");
            int peerPort = 8888;
            InetSocketAddress peerEndpoint = new InetSocketAddress(peerAddress, peerPort);
            long now = System.currentTimeMillis();
            long expiresAt = now + 120_000L;
            assertNotNull(registry.recordVerifiedPeer(peerId, fingerprint, peerEndpoint,
                    now, expiresAt, oldSocket, oldLease.generation));

            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            Map<String, InetSocketAddress> routes =
                    Collections.singletonMap(peerId, peerEndpoint);
            assertTrue(store.enqueueWithRecipientSnapshot(fragmentMessageId, localPeerId,
                    "fragment ACK queue race", now, routes));
            assertTrue(store.initializeTargetFragmentProgress(fragmentMessageId, peerId, 2));
            assertTrue(store.enqueueWithRecipientSnapshot(finalMessageId, localPeerId,
                    "final ACK queue race", now + 1L, routes));
            assertEquals("both ACK targets must exist before ingress",
                    1, store.loadTargets(fragmentMessageId).size());
            assertEquals(1, store.loadTargets(finalMessageId).size());

            java.util.concurrent.ThreadPoolExecutor ackExecutor =
                    (java.util.concurrent.ThreadPoolExecutor) value(service, "lanChatAckExecutor");
            ackExecutor.execute(() -> {
                blockerEntered.countDown();
                try {
                    releaseBlocker.await(10L, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue("ACK executor blocker must start",
                    blockerEntered.await(3L, TimeUnit.SECONDS));

            Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            JSONObject fragmentAck = LanP2pProtocol.create(
                    "chat.fragment.ack", peerId, "android", "android-main");
            fragmentAck.put("message_id", fragmentMessageId);
            fragmentAck.put("target_peer_id", localPeerId);
            fragmentAck.put("fragment_index", 0);
            fragmentAck.put("status", "received");
            byte[] fragmentBytes = LanP2pProtocol.encode(fragmentAck, secret);
            DatagramPacket fragmentPacket = new DatagramPacket(fragmentBytes,
                    fragmentBytes.length, peerAddress, peerPort);

            JSONObject finalAck = LanP2pProtocol.create(
                    "chat.ack", peerId, "android", "android-main");
            finalAck.put("message_id", finalMessageId);
            finalAck.put("target_peer_id", localPeerId);
            finalAck.put("status", "stored");
            byte[] finalBytes = LanP2pProtocol.encode(finalAck, secret);
            DatagramPacket finalPacket = new DatagramPacket(finalBytes,
                    finalBytes.length, peerAddress, peerPort);

            service.handleSecondaryLanRealtimePacket(
                    oldSocket, fragmentPacket, SystemClock.elapsedRealtime(), oldContext);
            service.handleSecondaryLanRealtimePacket(
                    oldSocket, finalPacket, SystemClock.elapsedRealtime(), oldContext);
            assertEquals("both authenticated ACKs must be admitted to the blocked production queue",
                    2, ackExecutor.getQueue().size());
            assertEquals("fragment ACK must not be persisted while worker is blocked", "00",
                    store.loadTargetFragmentAckBitmap(fragmentMessageId, peerId));
            assertFalse("final ACK must not be persisted while worker is blocked",
                    store.isTargetAcked(finalMessageId, peerId));

            final LanPathResourceOwner retiringOwner = oldOwner;
            final LanChatListenerRuntime.Lease retiringLease = oldLease;
            gate.withPathWrite(path.identity(), () -> {
                assertTrue(retiringOwner.revoke());
                assertTrue(runtime.remove(retiringLease));
            });
            assertFalse("old ingress context must be revoked after successful receive/admission",
                    oldContext.isCurrent());

            replacementOwner = new LanPathResourceOwner(version, lifecycle);
            replacementSocket = new DatagramSocket(null);
            replacementSocket.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            replacementLease = runtime.register(
                    fingerprint, replacementSocket, version, replacementOwner);
            LanChatDispatchContext replacementContext = LanChatDispatchContext.capture(
                    runtime, replacementSocket, fingerprint, replacementLease.generation);
            assertNotNull("same Path Generation must accept a replacement Listener", replacementContext);
            assertTrue(replacementContext.isCurrent());
            assertEquals("replacement keeps the same logical Path Generation",
                    oldLease.generation, replacementLease.generation);
            assertNotNull(registry.recordVerifiedPeer(peerId, fingerprint, peerEndpoint,
                    System.currentTimeMillis(), expiresAt, replacementSocket,
                    replacementLease.generation));
            assertEquals("replacement listener has a fresh verified route binding", 1,
                    registry.getFreshPeerRouteBindings(
                            peerId, SystemClock.elapsedRealtime()).size());

            releaseBlocker.countDown();
            CountDownLatch ackBarrier = new CountDownLatch(1);
            ackExecutor.execute(ackBarrier::countDown);
            assertTrue("both real ACK workers must finish before the executor barrier",
                    ackBarrier.await(5L, TimeUnit.SECONDS));
            java.util.concurrent.ExecutorService fragmentAdvanceExecutor =
                    (java.util.concurrent.ExecutorService) value(service, "lanChatFragmentSendExecutor");
            CountDownLatch fragmentAdvanceBarrier = new CountDownLatch(1);
            fragmentAdvanceExecutor.execute(fragmentAdvanceBarrier::countDown);
            assertTrue("retired-context Fragment continuation must drain before send-count assertion",
                    fragmentAdvanceBarrier.await(5L, TimeUnit.SECONDS));

            assertEquals("ingress receipt preserves the already-validated Fragment ACK after revoke",
                    "10", store.loadTargetFragmentAckBitmap(fragmentMessageId, peerId));
            assertTrue("ingress receipt preserves the already-validated final ACK after revoke",
                    store.isTargetAcked(finalMessageId, peerId));
            assertTrue("replacement route remains current; the drop is caused by the old ingress Context gate",
                    replacementContext.isCurrent());
            assertEquals("ACK Receipt may persist ACKs but must never authorize a send on the retired Socket",
                    0, oldSocket.sendCalls);

            assertEquals("same-path replacement does not create a second listener",
                    1, runtime.unicastListenerCount());

            // Positive control: the same ACK payloads must persist when admitted through
            // the replacement Listener Context that remains current through worker execution.
            String controlFragmentMessageId = "ack-queue-control-fragment-" + System.nanoTime();
            String controlFinalMessageId = "ack-queue-control-final-" + System.nanoTime();
            long controlNow = System.currentTimeMillis();
            assertTrue(store.enqueueWithRecipientSnapshot(controlFragmentMessageId, localPeerId,
                    "fragment ACK current-context control", controlNow, routes));
            assertTrue(store.initializeTargetFragmentProgress(controlFragmentMessageId, peerId, 2));
            assertTrue(store.enqueueWithRecipientSnapshot(controlFinalMessageId, localPeerId,
                    "final ACK current-context control", controlNow + 1L, routes));

            JSONObject controlFragmentAck = LanP2pProtocol.create(
                    "chat.fragment.ack", peerId, "android", "android-main");
            controlFragmentAck.put("message_id", controlFragmentMessageId);
            controlFragmentAck.put("target_peer_id", localPeerId);
            controlFragmentAck.put("fragment_index", 0);
            controlFragmentAck.put("status", "received");
            byte[] controlFragmentBytes = LanP2pProtocol.encode(controlFragmentAck, secret);
            DatagramPacket controlFragmentPacket = new DatagramPacket(
                    controlFragmentBytes, controlFragmentBytes.length, peerAddress, peerPort);
            JSONObject controlFinalAck = LanP2pProtocol.create(
                    "chat.ack", peerId, "android", "android-main");
            controlFinalAck.put("message_id", controlFinalMessageId);
            controlFinalAck.put("target_peer_id", localPeerId);
            controlFinalAck.put("status", "stored");
            byte[] controlFinalBytes = LanP2pProtocol.encode(controlFinalAck, secret);
            DatagramPacket controlFinalPacket = new DatagramPacket(
                    controlFinalBytes, controlFinalBytes.length, peerAddress, peerPort);

            service.handleSecondaryLanRealtimePacket(replacementSocket, controlFragmentPacket,
                    SystemClock.elapsedRealtime(), replacementContext);
            service.handleSecondaryLanRealtimePacket(replacementSocket, controlFinalPacket,
                    SystemClock.elapsedRealtime(), replacementContext);
            CountDownLatch controlBarrier = new CountDownLatch(1);
            ackExecutor.execute(controlBarrier::countDown);
            assertTrue("current replacement Context ACKs must finish before the barrier",
                    controlBarrier.await(5L, TimeUnit.SECONDS));
            assertEquals("current-context Fragment ACK is a positive control", "10",
                    store.loadTargetFragmentAckBitmap(controlFragmentMessageId, peerId));
            assertTrue("current-context final Chat ACK is a positive control",
                    store.isTargetAcked(controlFinalMessageId, peerId));

            // Negative control: a packet with a bad HMAC must not enter the ACK executor.
            String invalidMessageId = "ack-queue-invalid-hmac-" + System.nanoTime();
            assertTrue(store.enqueueWithRecipientSnapshot(invalidMessageId, localPeerId,
                    "invalid HMAC must not be admitted", System.currentTimeMillis(), routes));
            JSONObject invalidAck = LanP2pProtocol.create(
                    "chat.ack", peerId, "android", "android-main");
            invalidAck.put("message_id", invalidMessageId);
            invalidAck.put("target_peer_id", localPeerId);
            invalidAck.put("status", "stored");
            byte[] invalidBytes = LanP2pProtocol.encode(invalidAck, "wrong-test-secret");
            DatagramPacket invalidPacket = new DatagramPacket(
                    invalidBytes, invalidBytes.length, peerAddress, peerPort);
            int queuedBeforeInvalid = ackExecutor.getQueue().size();
            service.handleSecondaryLanRealtimePacket(replacementSocket, invalidPacket,
                    SystemClock.elapsedRealtime(), replacementContext);
            assertEquals("bad HMAC must not enqueue a durable ACK task",
                    queuedBeforeInvalid, ackExecutor.getQueue().size());

            assertFalse("bad HMAC must not persist a final ACK",
                    store.isTargetAcked(invalidMessageId, peerId));

            // Endpoint negative control: a correctly authenticated Peer ID cannot move
            // ACK state from an address different from the endpoint pinned to this message.
            String wrongEndpointFragmentId = "ack-queue-wrong-endpoint-fragment-" + System.nanoTime();
            String wrongEndpointFinalId = "ack-queue-wrong-endpoint-final-" + System.nanoTime();
            long wrongEndpointNow = System.currentTimeMillis();
            assertTrue(store.enqueueWithRecipientSnapshot(wrongEndpointFragmentId, localPeerId,
                    "wrong endpoint fragment ACK", wrongEndpointNow, routes));
            assertTrue(store.initializeTargetFragmentProgress(wrongEndpointFragmentId, peerId, 2));
            assertTrue(store.enqueueWithRecipientSnapshot(wrongEndpointFinalId, localPeerId,
                    "wrong endpoint final ACK", wrongEndpointNow + 1L, routes));
            InetAddress wrongPeerAddress = InetAddress.getByName("192.168.52.31");

            JSONObject wrongEndpointFragmentAck = LanP2pProtocol.create(
                    "chat.fragment.ack", peerId, "android", "android-main");
            wrongEndpointFragmentAck.put("message_id", wrongEndpointFragmentId);
            wrongEndpointFragmentAck.put("target_peer_id", localPeerId);
            wrongEndpointFragmentAck.put("fragment_index", 0);
            wrongEndpointFragmentAck.put("status", "received");
            byte[] wrongEndpointFragmentBytes =
                    LanP2pProtocol.encode(wrongEndpointFragmentAck, secret);
            DatagramPacket wrongEndpointFragmentPacket = new DatagramPacket(
                    wrongEndpointFragmentBytes, wrongEndpointFragmentBytes.length,
                    wrongPeerAddress, peerPort);

            JSONObject wrongEndpointFinalAck = LanP2pProtocol.create(
                    "chat.ack", peerId, "android", "android-main");
            wrongEndpointFinalAck.put("message_id", wrongEndpointFinalId);
            wrongEndpointFinalAck.put("target_peer_id", localPeerId);
            wrongEndpointFinalAck.put("status", "stored");
            byte[] wrongEndpointFinalBytes =
                    LanP2pProtocol.encode(wrongEndpointFinalAck, secret);
            DatagramPacket wrongEndpointFinalPacket = new DatagramPacket(
                    wrongEndpointFinalBytes, wrongEndpointFinalBytes.length,
                    wrongPeerAddress, peerPort);

            service.handleSecondaryLanRealtimePacket(replacementSocket,
                    wrongEndpointFragmentPacket, SystemClock.elapsedRealtime(), replacementContext);
            service.handleSecondaryLanRealtimePacket(replacementSocket,
                    wrongEndpointFinalPacket, SystemClock.elapsedRealtime(), replacementContext);
            CountDownLatch wrongEndpointBarrier = new CountDownLatch(1);
            ackExecutor.execute(wrongEndpointBarrier::countDown);
            assertTrue("wrong-endpoint ACK handlers must finish before the barrier",
                    wrongEndpointBarrier.await(5L, TimeUnit.SECONDS));
            assertEquals("wrong endpoint must not change the Fragment ACK bitmap", "00",
                    store.loadTargetFragmentAckBitmap(wrongEndpointFragmentId, peerId));

            assertFalse("wrong endpoint must not persist a final Chat ACK",
                    store.isTargetAcked(wrongEndpointFinalId, peerId));

            // Correct HMAC and endpoint are insufficient when the authenticated Peer ID
            // is not the fixed Outbox recipient and the message discovery window is closed.
            String wrongPeerFragmentId = "ack-queue-wrong-peer-fragment-" + System.nanoTime();
            String wrongPeerFinalId = "ack-queue-wrong-peer-final-" + System.nanoTime();
            String wrongPeerId = "unadmitted-ack-peer-" + System.nanoTime();
            long wrongPeerNow = System.currentTimeMillis();
            assertTrue(store.enqueueWithRecipientSnapshot(wrongPeerFragmentId, localPeerId,
                    "wrong peer must not be admitted", wrongPeerNow, routes));
            assertTrue(store.initializeTargetFragmentProgress(wrongPeerFragmentId, peerId, 2));
            assertTrue(store.enqueueWithRecipientSnapshot(wrongPeerFinalId, localPeerId,
                    "wrong peer final ACK must not be admitted", wrongPeerNow + 1L, routes));
            assertFalse("fixed-recipient test message has no open discovery window",
                    store.isDiscoveryPending(wrongPeerFinalId));

            JSONObject wrongPeerFragmentAck = LanP2pProtocol.create(
                    "chat.fragment.ack", wrongPeerId, "android", "android-main");
            wrongPeerFragmentAck.put("message_id", wrongPeerFragmentId);
            wrongPeerFragmentAck.put("target_peer_id", localPeerId);
            wrongPeerFragmentAck.put("fragment_index", 0);
            wrongPeerFragmentAck.put("status", "received");
            byte[] wrongPeerFragmentBytes = LanP2pProtocol.encode(wrongPeerFragmentAck, secret);
            DatagramPacket wrongPeerFragmentPacket = new DatagramPacket(
                    wrongPeerFragmentBytes, wrongPeerFragmentBytes.length, peerAddress, peerPort);

            JSONObject wrongPeerFinalAck = LanP2pProtocol.create(
                    "chat.ack", wrongPeerId, "android", "android-main");
            wrongPeerFinalAck.put("message_id", wrongPeerFinalId);
            wrongPeerFinalAck.put("target_peer_id", localPeerId);
            wrongPeerFinalAck.put("status", "stored");
            byte[] wrongPeerFinalBytes = LanP2pProtocol.encode(wrongPeerFinalAck, secret);
            DatagramPacket wrongPeerFinalPacket = new DatagramPacket(
                    wrongPeerFinalBytes, wrongPeerFinalBytes.length, peerAddress, peerPort);

            service.handleSecondaryLanRealtimePacket(replacementSocket,
                    wrongPeerFragmentPacket, SystemClock.elapsedRealtime(), replacementContext);
            service.handleSecondaryLanRealtimePacket(replacementSocket,
                    wrongPeerFinalPacket, SystemClock.elapsedRealtime(), replacementContext);
            CountDownLatch wrongPeerBarrier = new CountDownLatch(1);
            ackExecutor.execute(wrongPeerBarrier::countDown);
            assertTrue("wrong-Peer ACK handlers must finish before the barrier",
                    wrongPeerBarrier.await(5L, TimeUnit.SECONDS));
            assertEquals("wrong Peer ID must not mutate the fixed recipient Fragment bitmap", "00",
                    store.loadTargetFragmentAckBitmap(wrongPeerFragmentId, peerId));
            assertFalse("wrong Peer ID with closed discovery window must not ACK the target",
                    store.isTargetAcked(wrongPeerFinalId, peerId));
        } finally {
            releaseBlocker.countDown();
            try {
                if (replacementOwner != null && replacementLease != null) {
                    gateCleanup(service, replacementOwner, replacementLease);
                }
                if (oldOwner != null && oldLease != null) {
                    gateCleanup(service, oldOwner, oldLease);
                }
            } catch (Exception ignored) { }
            if (replacementSocket != null) replacementSocket.close();
            if (oldSocket != null) oldSocket.close();
            controller.destroy();
        }
    }

}
