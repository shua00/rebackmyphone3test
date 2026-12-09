package com.example.devicefinder;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.shadows.ShadowConnectivityManager;
import org.robolectric.shadows.ShadowApplication;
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
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceLifecycleTest {
    public static class BlockingNetworkRegistrationService extends TrackingService {
        static volatile CountDownLatch wifiRegistrationEntered;
        static volatile CountDownLatch allowWifiRegistration;

        @Override
        void beforeWifiLanNetworkCallbackRegistration(
                android.net.ConnectivityManager cm,
                android.net.NetworkRequest request,
                android.net.ConnectivityManager.NetworkCallback callback) {
            CountDownLatch entered = wifiRegistrationEntered;
            CountDownLatch release = allowWifiRegistration;
            if (entered != null) entered.countDown();
            try {
                if (release != null && !release.await(3, TimeUnit.SECONDS)) {
                    throw new AssertionError("Wi-Fi registration barrier timed out");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }
    }

    public static class BlockingSecondaryListenerService extends TrackingService {
        static volatile CountDownLatch packetEntered;
        static volatile CountDownLatch allowPacketProcessing;
        static volatile CountDownLatch interruptObserved;

        @Override
        void handleSecondaryLanRealtimePacket(DatagramSocket socket, DatagramPacket packet,
                long packetReceivedAtElapsedMs, LanChatDispatchContext ingressContext) {
            CountDownLatch entered = packetEntered;
            CountDownLatch release = allowPacketProcessing;
            CountDownLatch interrupted = interruptObserved;
            if (entered != null) entered.countDown();
            while (release != null && release.getCount() > 0L) {
                try {
                    release.await();
                } catch (InterruptedException expectedDuringDestroy) {
                    if (interrupted != null) interrupted.countDown();
                }
            }
            super.handleSecondaryLanRealtimePacket(
                    socket, packet, packetReceivedAtElapsedMs, ingressContext);
        }
    }


    public static class BlockingPersistSecondaryListenerService extends TrackingService {
        static volatile CountDownLatch persistEntered;
        static volatile CountDownLatch allowPersist;
        static volatile CountDownLatch persistCompleted;
        static volatile boolean persisted;

        @Override
        boolean persistIncomingLanChat(String senderId, String messageId, String body,
                String displayName) {
            CountDownLatch entered = persistEntered;
            CountDownLatch release = allowPersist;
            CountDownLatch completed = persistCompleted;
            if (entered != null) entered.countDown();
            while (release != null && release.getCount() > 0L) {
                try {
                    release.await();
                } catch (InterruptedException unexpected) {
                    Thread.currentThread().interrupt();
                    if (completed != null) completed.countDown();
                    return false;
                }
            }
            boolean stored = super.persistIncomingLanChat(senderId, messageId, body, displayName);
            persisted = stored;
            if (completed != null) completed.countDown();
            return stored;
        }
    }

    public static class BlockingFragmentAdvanceService extends TrackingService {
        static volatile CountDownLatch continuationExecuteEntered;
        static volatile CountDownLatch allowContinuationExecute;
        static volatile CountDownLatch continuationRejected;

        @Override
        void executeLanChatFragmentAdvance(Runnable task) {
            CountDownLatch entered = continuationExecuteEntered;
            CountDownLatch release = allowContinuationExecute;
            CountDownLatch rejectedLatch = continuationRejected;
            if (entered != null) entered.countDown();
            if (release != null) {
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("test continuation barrier interrupted", interrupted);
                }
            }
            try {
                super.executeLanChatFragmentAdvance(task);
            } catch (java.util.concurrent.RejectedExecutionException rejected) {
                if (rejectedLatch != null) rejectedLatch.countDown();
                throw rejected;
            }
        }
    }

    public static class FailOnceRegistrationService extends TrackingService {
        volatile boolean failWifiRegistration;
        volatile boolean failBatteryRegistration;
        volatile android.content.BroadcastReceiver failedBatteryReceiver;

        @Override
        void beforeWifiLanNetworkCallbackRegistration(android.net.ConnectivityManager cm,
                android.net.NetworkRequest request,
                android.net.ConnectivityManager.NetworkCallback callback) {
            if (failWifiRegistration) {
                failWifiRegistration = false;
                throw new IllegalStateException("injected Wi-Fi callback registration failure");
            }
            super.beforeWifiLanNetworkCallbackRegistration(cm, request, callback);
        }

        @Override
        void registerBatteryReceiver(android.content.BroadcastReceiver receiver,
                android.content.IntentFilter filter) {
            if (failBatteryRegistration) {
                failBatteryRegistration = false;
                failedBatteryReceiver = receiver;
                throw new IllegalStateException("injected battery receiver registration failure");
            }
            super.registerBatteryReceiver(receiver, filter);
        }
    }

    private static Field declaredField(Object target, String name) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException notDeclaredHere) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object field(Object target, String name) throws Exception {
        return declaredField(target, name).get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Class<?> type = target.getClass();
        while (type != null) {
            try {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                field.set(target, value);
                return;
            } catch (NoSuchFieldException notDeclaredHere) {
                type = type.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static boolean booleanField(Object target, String name) throws Exception {
        return declaredField(target, name).getBoolean(target);
    }

    private static boolean isThreadAliveNamed(String name) {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (name.equals(thread.getName()) && thread.isAlive()) return true;
        }
        return false;
    }

    @Test
    public void recoveredCompletePathPlanUpgradesLegacyPrimaryListenerOwnership() {
        LanChatListenerInstance legacy =
                new LanChatListenerInstance("wifi:legacy-primary", 1L);
        assertTrue(TrackingService.requiresPathOwnedPrimaryListenerRestart(legacy, true));
        assertFalse(TrackingService.requiresPathOwnedPrimaryListenerRestart(legacy, false));
        assertFalse(TrackingService.requiresPathOwnedPrimaryListenerRestart(null, true));

        LanPathIdentity identity = new LanPathIdentity(
                LanNetworkPath.Kind.LOCAL_INTERFACE_CANDIDATE, null, "wlan0");
        LanPathVersion version = new LanPathVersion("epoch-A", identity, 1L);
        LanChatListenerInstance pathOwned =
                new LanChatListenerInstance("LOCAL_INTERFACE_CANDIDATE|wlan0", version);
        assertFalse(TrackingService.requiresPathOwnedPrimaryListenerRestart(pathOwned, true));
    }

    @Test
    public void destroyClosesIngressAndInterruptsOwnedWorkers() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        Thread startup = (Thread) field(service, "startupThread");
        Thread listener = (Thread) field(service, "rescueListenerThread");
        DatagramSocket ingress = (DatagramSocket) field(service, "rescueSocketRef");

        controller.destroy();

        // Startup cancellation is asynchronous; give the worker a bounded opportunity
        // to observe serviceDestroyed and unwind before asserting its terminal state.
        if (startup != null && startup != Thread.currentThread()) {
            startup.join(1000L);
        }

        assertTrue("service must publish teardown before returning",
                booleanField(service, "serviceDestroyed"));
        assertNull("UDP ingress reference must be revoked", field(service, "rescueSocketRef"));
        if (ingress != null) {
            assertTrue("published UDP ingress must be closed", ingress.isClosed());
        }
        if (startup != null) {
            assertTrue("startup worker must be interrupted or already terminated",
                    startup.isInterrupted() || !startup.isAlive());
        }
        if (listener != null) {
            assertTrue("listener worker must be interrupted or already terminated",
                    listener.isInterrupted() || !listener.isAlive());
        }
    }

    @Test
    public void destroyRevokesAndStopsSecondaryListenerWorker() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
        LanChatListenerRuntime runtime =
                (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");

        // Add a deterministic synthetic secondary path without replacing any path already
        // published by this Service. The test does not depend on host Wi-Fi topology.
        LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                "test-secondary-destroy",
                (Inet4Address) InetAddress.getByName("192.168.44.2"),
                24,
                (Inet4Address) InetAddress.getByName("192.168.44.255"));
        List<LanNetworkPath> completePlan = new ArrayList<>();
        LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
        if (current != null) completePlan.addAll(current.paths());
        completePlan.add(secondaryPath);
        lifecycle.reconcileCompletePlan(completePlan);
        LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
        assertNotNull("synthetic secondary path must receive a current generation", version);

        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance instance =
                new LanChatListenerInstance(secondaryPath.diagnosticFingerprint(), version, owner);
        DatagramSocket socket = new DatagramSocket(null);
        socket.bind(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
        assertTrue("secondary instance must attach its socket", instance.attachSocket(socket));
        assertTrue("secondary instance must be installed", runtime.installInstance(instance));
        runtime.register(instance.pathFingerprint, socket, version, owner);

        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch workerExited = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            workerStarted.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expectedDuringDestroy) {
                Thread.currentThread().interrupt();
            } finally {
                workerExited.countDown();
            }
        }, "test-secondary-listener-worker");
        assertTrue("secondary instance must attach its worker", instance.attachThread(worker));
        worker.start();
        assertTrue("secondary worker must enter its receive-loop stand-in",
                workerStarted.await(1L, TimeUnit.SECONDS));

        controller.destroy();

        assertTrue("Service Destroy must revoke the secondary instance",
                instance.isStopRequested());
        assertFalse("Service Destroy must revoke the secondary Path Owner", owner.isActive());
        assertTrue("secondary UDP socket must close", socket.isClosed());
        assertNull("secondary Lease must be removed", runtime.get(instance.pathFingerprint));
        assertNull("secondary Instance must be removed", runtime.getInstance(instance.pathFingerprint));
        assertTrue("secondary worker must observe interruption and exit",
                workerExited.await(1L, TimeUnit.SECONDS));
        worker.join(1000L);
        assertFalse("secondary worker must be terminated", worker.isAlive());
    }

    @Test
    public void destroyRejectsLateAuthenticatedPacketFromInFlightSecondaryReceiveLoop() throws Exception {
        CountDownLatch packetEntered = new CountDownLatch(1);
        CountDownLatch allowPacketProcessing = new CountDownLatch(1);
        CountDownLatch interruptObserved = new CountDownLatch(1);
        BlockingSecondaryListenerService.packetEntered = packetEntered;
        BlockingSecondaryListenerService.allowPacketProcessing = allowPacketProcessing;
        BlockingSecondaryListenerService.interruptObserved = interruptObserved;
        ServiceController<BlockingSecondaryListenerService> controller =
                Robolectric.buildService(BlockingSecondaryListenerService.class).create();
        DatagramSocket sender = null;
        boolean destroyed = false;
        Thread worker = null;
        try {
            BlockingSecondaryListenerService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime =
                    (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-secondary-loopback",
                    (Inet4Address) InetAddress.getByName("127.0.0.1"),
                    8,
                    null);
            List<LanNetworkPath> completePlan = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) completePlan.addAll(current.paths());
            completePlan.add(secondaryPath);
            lifecycle.reconcileCompletePlan(completePlan);
            LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull("loopback secondary path must receive a current generation", version);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(
                            LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            LanChatListenerPathPlan plan = planConstructor.newInstance(
                    secondaryPath, Collections.singletonList(secondaryPath));
            setField(service, "lanChatListenerPathPlan", plan);

            Method startListener = TrackingService.class.getDeclaredMethod(
                    "startSecondaryLanChatListener", LanNetworkPath.class, LanPathVersion.class);
            startListener.setAccessible(true);
            startListener.invoke(service, secondaryPath, version);

            String fingerprint = secondaryPath.diagnosticFingerprint();
            LanChatListenerInstance instance = null;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < deadline) {
                instance = runtime.getInstance(fingerprint);
                if (instance != null && instance.socket() != null
                        && runtime.get(fingerprint) != null) break;
                Thread.sleep(10L);
            }
            assertNotNull("production secondary listener instance must be installed", instance);
            assertNotNull("production secondary listener must publish its socket", instance.socket());
            assertNotNull("production secondary listener must publish its Lease",
                    runtime.get(fingerprint));
            worker = instance.thread();
            assertNotNull("production secondary listener must own its receive worker", worker);

            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            java.lang.reflect.Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            JSONObject envelope = LanP2pProtocol.create(
                    "chat.message", "late-lifecycle-peer", "android", "android-main");
            envelope.put("target_peer_id", localPeerId);
            envelope.put("message_id", "late-destroy-" + System.nanoTime());
            envelope.put("body", "must-not-be-accepted-after-destroy");
            envelope.put("display_name", "Late Lifecycle Test");
            envelope.put("created_at_ms", System.currentTimeMillis());
            byte[] payload = LanP2pProtocol.encode(envelope, secret);

            sender = new DatagramSocket();
            sender.setSoTimeout(350);
            sender.send(new DatagramPacket(payload, payload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));
            assertTrue("real UDP receive loop must enter packet processing",
                    packetEntered.await(2L, TimeUnit.SECONDS));

            controller.destroy();
            destroyed = true;

            assertTrue("Destroy must revoke the active secondary instance",
                    instance.isStopRequested());
            assertFalse("Destroy must revoke the secondary Path Owner", instance.resourceOwner.isActive());
            assertTrue("Destroy must close the production receive socket", instance.socket().isClosed());
            assertNull("Destroy must remove the secondary Lease", runtime.get(fingerprint));
            assertNull("Destroy must remove the secondary Instance", runtime.getInstance(fingerprint));
            assertTrue("in-flight packet processing must observe Worker interruption",
                    interruptObserved.await(1L, TimeUnit.SECONDS));
            assertTrue("the deliberately blocked in-flight handler remains owned until released",
                    worker.isAlive());

            allowPacketProcessing.countDown();
            worker.join(1500L);
            assertFalse("production secondary receive worker must exit after packet handling unwinds",
                    worker.isAlive());

            java.util.concurrent.ExecutorService ioExecutor =
                    (java.util.concurrent.ExecutorService) field(service, "lanChatIoExecutor");
            assertTrue("Destroy must shut down the LAN IO executor before the held packet resumes",
                    ioExecutor.isShutdown());
            java.util.concurrent.ConcurrentHashMap<?, ?> pendingReceives =
                    (java.util.concurrent.ConcurrentHashMap<?, ?>)
                            field(service, "pendingLanChatV2Receives");
            assertTrue("late authenticated packet must remove its receive reservation after rejection",
                    pendingReceives.isEmpty());
            try {
                DatagramPacket ack = new DatagramPacket(new byte[LanP2pProtocol.MAX_DATAGRAM_BYTES],
                        LanP2pProtocol.MAX_DATAGRAM_BYTES);
                sender.receive(ack);
                assertTrue("late authenticated packet must not receive a stored ACK after executor shutdown",
                        false);
            } catch (SocketTimeoutException expectedNoAckAfterDestroy) {
                // The authenticated packet reached the real handler only after its executor was shut down.
            }
        } finally {
            allowPacketProcessing.countDown();
            if (sender != null) sender.close();
            if (!destroyed) controller.destroy();
            BlockingSecondaryListenerService.packetEntered = null;
            BlockingSecondaryListenerService.allowPacketProcessing = null;
            BlockingSecondaryListenerService.interruptObserved = null;
        }
    }

    @Test
    public void destroyDrainsAcceptedAuthenticatedMessageBeforeClosingStoreAndSuppressesAck()
            throws Exception {
        CountDownLatch persistEntered = new CountDownLatch(1);
        CountDownLatch allowPersist = new CountDownLatch(1);
        CountDownLatch persistCompleted = new CountDownLatch(1);
        BlockingPersistSecondaryListenerService.persistEntered = persistEntered;
        BlockingPersistSecondaryListenerService.allowPersist = allowPersist;
        BlockingPersistSecondaryListenerService.persistCompleted = persistCompleted;
        BlockingPersistSecondaryListenerService.persisted = false;

        ServiceController<BlockingPersistSecondaryListenerService> controller =
                Robolectric.buildService(BlockingPersistSecondaryListenerService.class).create();
        DatagramSocket sender = null;
        boolean destroyed = false;
        try {
            BlockingPersistSecondaryListenerService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime =
                    (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-authenticated-destroy", (Inet4Address) InetAddress.getByName("127.0.0.1"),
                    8, null);
            List<LanNetworkPath> completePlan = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) completePlan.addAll(current.paths());
            completePlan.add(secondaryPath);
            lifecycle.reconcileCompletePlan(completePlan);
            LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull("authenticated test path must have a current generation", version);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(
                            LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            setField(service, "lanChatListenerPathPlan", planConstructor.newInstance(
                    secondaryPath, Collections.singletonList(secondaryPath)));

            Method startListener = TrackingService.class.getDeclaredMethod(
                    "startSecondaryLanChatListener", LanNetworkPath.class, LanPathVersion.class);
            startListener.setAccessible(true);
            startListener.invoke(service, secondaryPath, version);

            String fingerprint = secondaryPath.diagnosticFingerprint();
            LanChatListenerInstance instance = null;
            long listenerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < listenerDeadline) {
                instance = runtime.getInstance(fingerprint);
                if (instance != null && instance.socket() != null
                        && runtime.get(fingerprint) != null) break;
                Thread.sleep(10L);
            }
            assertNotNull("production secondary listener must be installed", instance);
            assertNotNull("production secondary listener socket must be published", instance.socket());
            assertNotNull("production secondary listener Lease must be published",
                    runtime.get(fingerprint));

            LanChatStore storeBeforeDestroy = (LanChatStore) field(service, "lanChatStore");
            java.util.concurrent.ExecutorService ioExecutor =
                    (java.util.concurrent.ExecutorService) field(service, "lanChatIoExecutor");
            assertNotNull("LAN Store must be initialized", storeBeforeDestroy);
            assertNotNull("LAN IO executor must be initialized", ioExecutor);

            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            java.lang.reflect.Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);

            JSONObject envelope = LanP2pProtocol.create(
                    "chat.message", "lifecycle-authenticated-peer", "android", "android-main");
            envelope.put("target_peer_id", localPeerId);
            envelope.put("message_id", "destroy-drain-" + System.nanoTime());
            envelope.put("body", "accepted-before-service-destroy");
            envelope.put("display_name", "Lifecycle Test");
            envelope.put("created_at_ms", System.currentTimeMillis());
            byte[] payload = LanP2pProtocol.encode(envelope, secret);

            sender = new DatagramSocket();
            sender.setSoTimeout(350);
            sender.send(new DatagramPacket(payload, payload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));

            assertTrue("valid authenticated chat.message must enter the accepted IO task",
                    persistEntered.await(2L, TimeUnit.SECONDS));

            // The message task is now running inside the production IO executor and is
            // deliberately held immediately before its SQLite inbox commit.
            controller.destroy();
            destroyed = true;
            assertTrue("Service Destroy must publish the closed epoch",
                    booleanField(service, "serviceDestroyed"));
            assertSame("Store reference must remain available while accepted IO is draining",
                    storeBeforeDestroy, field(service, "lanChatStore"));
            assertTrue("the accepted IO task must still be running during teardown",
                    !ioExecutor.isTerminated());

            allowPersist.countDown();
            assertTrue("accepted message persistence must finish after Destroy",
                    persistCompleted.await(3L, TimeUnit.SECONDS));
            assertTrue("accepted message must commit successfully before Store close",
                    BlockingPersistSecondaryListenerService.persisted);

            long closeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
            while (System.nanoTime() < closeDeadline && field(service, "lanChatStore") != null) {
                Thread.sleep(10L);
            }
            assertNull("Store reference is cleared only after all communication executors drain",
                    field(service, "lanChatStore"));
            assertTrue("IO executor must be terminated before Store reference is cleared",
                    ioExecutor.isTerminated());

            try {
                DatagramPacket ack = new DatagramPacket(new byte[LanP2pProtocol.MAX_DATAGRAM_BYTES],
                        LanP2pProtocol.MAX_DATAGRAM_BYTES);
                sender.receive(ack);
                assertTrue("chat.ack must not be sent after the Service Epoch and ingress Lease close",
                        false);
            } catch (SocketTimeoutException expectedNoAckAfterDestroy) {
                // Durable storage completed, but the revoked ingress context cannot ACK.
            }
        } finally {
            allowPersist.countDown();
            if (sender != null) sender.close();
            if (!destroyed) controller.destroy();
            BlockingPersistSecondaryListenerService.persistEntered = null;
            BlockingPersistSecondaryListenerService.allowPersist = null;
            BlockingPersistSecondaryListenerService.persistCompleted = null;
        }
    }

    @Test
    public void destroyDrainsAcceptedAuthenticatedFragmentBeforeClosingStoreAndSuppressesFinalAck()
            throws Exception {
        CountDownLatch persistEntered = new CountDownLatch(1);
        CountDownLatch allowPersist = new CountDownLatch(1);
        CountDownLatch persistCompleted = new CountDownLatch(1);
        BlockingPersistSecondaryListenerService.persistEntered = persistEntered;
        BlockingPersistSecondaryListenerService.allowPersist = allowPersist;
        BlockingPersistSecondaryListenerService.persistCompleted = persistCompleted;
        BlockingPersistSecondaryListenerService.persisted = false;

        ServiceController<BlockingPersistSecondaryListenerService> controller =
                Robolectric.buildService(BlockingPersistSecondaryListenerService.class).create();
        DatagramSocket sender = null;
        boolean destroyed = false;
        try {
            BlockingPersistSecondaryListenerService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime = (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-fragment-authenticated-destroy",
                    (Inet4Address) InetAddress.getByName("127.0.0.1"), 8, null);
            List<LanNetworkPath> completePlan = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) completePlan.addAll(current.paths());
            completePlan.add(secondaryPath);
            lifecycle.reconcileCompletePlan(completePlan);
            LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull("fragment test path must have a current generation", version);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            setField(service, "lanChatListenerPathPlan",
                    planConstructor.newInstance(secondaryPath, Collections.singletonList(secondaryPath)));
            Method startListener = TrackingService.class.getDeclaredMethod(
                    "startSecondaryLanChatListener", LanNetworkPath.class, LanPathVersion.class);
            startListener.setAccessible(true);
            startListener.invoke(service, secondaryPath, version);

            String fingerprint = secondaryPath.diagnosticFingerprint();
            LanChatListenerInstance instance = null;
            long listenerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < listenerDeadline) {
                instance = runtime.getInstance(fingerprint);
                if (instance != null && instance.socket() != null
                        && runtime.get(fingerprint) != null) break;
                Thread.sleep(10L);
            }
            assertNotNull("production secondary fragment listener must be installed", instance);
            assertNotNull("production secondary fragment listener socket must be published", instance.socket());
            assertNotNull("production secondary fragment listener Lease must be published",
                    runtime.get(fingerprint));

            LanChatStore storeBeforeDestroy = (LanChatStore) field(service, "lanChatStore");
            java.util.concurrent.ExecutorService ioExecutor =
                    (java.util.concurrent.ExecutorService) field(service, "lanChatIoExecutor");
            assertNotNull("LAN Store must be initialized", storeBeforeDestroy);
            assertNotNull("LAN IO executor must be initialized", ioExecutor);

            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            String senderId = "fragment-lifecycle-peer";
            String messageId = "fragment-destroy-" + System.nanoTime();
            long createdAtMs = System.currentTimeMillis();
            String body = new String(new char[601]).replace('\0', 'f');
            List<LanP2pFragments.Fragment> fragments = LanP2pFragments.split(body);
            assertTrue("test body must exercise multi-fragment receive", fragments.size() > 1);

            sender = new DatagramSocket(8887, InetAddress.getByName("127.0.0.1"));
            sender.setSoTimeout(2000);
            for (int i = 0; i < fragments.size() - 1; i++) {
                LanP2pFragments.Fragment fragment = fragments.get(i);
                JSONObject envelope = LanP2pProtocol.create(
                        "chat.fragment", senderId, "android", "android-main");
                envelope.put("target_peer_id", localPeerId);
                envelope.put("message_id", messageId);
                envelope.put("fragment_index", fragment.index);
                envelope.put("fragment_count", fragment.count);
                envelope.put("total_bytes", fragment.totalBytes);
                envelope.put("sha256", fragment.sha256);
                envelope.put("created_at_ms", createdAtMs);
                envelope.put("fragment_data", fragment.base64Data);
                envelope.put("display_name", "Fragment Lifecycle Test");
                byte[] payload = LanP2pProtocol.encode(envelope, secret);
                sender.send(new DatagramPacket(payload, payload.length,
                        InetAddress.getByName("127.0.0.1"), 8888));

                DatagramPacket fragmentAck = new DatagramPacket(
                        new byte[LanP2pProtocol.MAX_DATAGRAM_BYTES],
                        LanP2pProtocol.MAX_DATAGRAM_BYTES);
                sender.receive(fragmentAck);
                JSONObject ack = new JSONObject(new String(fragmentAck.getData(),
                        fragmentAck.getOffset(), fragmentAck.getLength(), StandardCharsets.UTF_8));
                assertTrue("each durably cached fragment must receive only its fragment ACK",
                        "chat.fragment.ack".equals(ack.optString("type", "")));
                assertTrue("fragment ACK must identify the acknowledged index",
                        ack.optInt("fragment_index", -1) == fragment.index);
            }

            LanP2pFragments.Fragment finalFragment = fragments.get(fragments.size() - 1);
            JSONObject finalEnvelope = LanP2pProtocol.create(
                    "chat.fragment", senderId, "android", "android-main");
            finalEnvelope.put("target_peer_id", localPeerId);
            finalEnvelope.put("message_id", messageId);
            finalEnvelope.put("fragment_index", finalFragment.index);
            finalEnvelope.put("fragment_count", finalFragment.count);
            finalEnvelope.put("total_bytes", finalFragment.totalBytes);
            finalEnvelope.put("sha256", finalFragment.sha256);
            finalEnvelope.put("created_at_ms", createdAtMs);
            finalEnvelope.put("fragment_data", finalFragment.base64Data);
            finalEnvelope.put("display_name", "Fragment Lifecycle Test");
            byte[] finalPayload = LanP2pProtocol.encode(finalEnvelope, secret);
            sender.send(new DatagramPacket(finalPayload, finalPayload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));

            DatagramPacket finalFragmentAck = new DatagramPacket(
                    new byte[LanP2pProtocol.MAX_DATAGRAM_BYTES],
                    LanP2pProtocol.MAX_DATAGRAM_BYTES);
            sender.receive(finalFragmentAck);
            JSONObject fragmentAckEnvelope = new JSONObject(new String(finalFragmentAck.getData(),
                    finalFragmentAck.getOffset(), finalFragmentAck.getLength(), StandardCharsets.UTF_8));
            assertTrue("final fragment cache admission must be ACKed before inbox assembly completes",
                    "chat.fragment.ack".equals(fragmentAckEnvelope.optString("type", "")));
            assertTrue("final fragment ACK must identify the final fragment",
                    fragmentAckEnvelope.optInt("fragment_index", -1) == finalFragment.index);

            assertTrue("complete authenticated fragment set must enter the accepted Inbox commit",
                    persistEntered.await(2L, TimeUnit.SECONDS));

            // The accepted fragment task is held inside the production IO executor,
            // after fragment ACK but before the durable whole-message Inbox commit.
            controller.destroy();
            destroyed = true;
            assertTrue("Destroy must publish the closed Service Epoch",
                    booleanField(service, "serviceDestroyed"));
            assertSame("Store must remain available while accepted fragment IO drains",
                    storeBeforeDestroy, field(service, "lanChatStore"));
            assertTrue("accepted fragment IO must still be running during teardown",
                    !ioExecutor.isTerminated());

            allowPersist.countDown();
            assertTrue("accepted fragment Inbox commit must finish after Destroy",
                    persistCompleted.await(3L, TimeUnit.SECONDS));
            assertTrue("complete message must commit before Store close",
                    BlockingPersistSecondaryListenerService.persisted);

            long closeDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
            while (System.nanoTime() < closeDeadline && field(service, "lanChatStore") != null) {
                Thread.sleep(10L);
            }
            assertNull("Store reference clears only after accepted fragment IO drains",
                    field(service, "lanChatStore"));
            assertTrue("IO executor must terminate before Store reference is cleared",
                    ioExecutor.isTerminated());

            sender.setSoTimeout(350);
            try {
                DatagramPacket finalAck = new DatagramPacket(
                        new byte[LanP2pProtocol.MAX_DATAGRAM_BYTES],
                        LanP2pProtocol.MAX_DATAGRAM_BYTES);
                sender.receive(finalAck);
                assertTrue("final chat.ack must be suppressed after the Service Epoch and ingress Lease close",
                        false);
            } catch (SocketTimeoutException expectedNoFinalAckAfterDestroy) {
                // The fragments and Inbox are durable, but the revoked ingress cannot send final delivery ACK.
            }
        } finally {
            allowPersist.countDown();
            if (sender != null) sender.close();
            if (!destroyed) controller.destroy();
            BlockingPersistSecondaryListenerService.persistEntered = null;
            BlockingPersistSecondaryListenerService.allowPersist = null;
            BlockingPersistSecondaryListenerService.persistCompleted = null;
        }
    }

    @Test
    public void destroyRejectsFragmentWindowContinuationAfterPersistingAuthenticatedAckBitmap()
            throws Exception {
        CountDownLatch continuationExecuteEntered = new CountDownLatch(1);
        CountDownLatch allowContinuationExecute = new CountDownLatch(1);
        CountDownLatch continuationRejected = new CountDownLatch(1);
        BlockingFragmentAdvanceService.continuationExecuteEntered = continuationExecuteEntered;
        BlockingFragmentAdvanceService.allowContinuationExecute = allowContinuationExecute;
        BlockingFragmentAdvanceService.continuationRejected = continuationRejected;

        ServiceController<BlockingFragmentAdvanceService> controller =
                Robolectric.buildService(BlockingFragmentAdvanceService.class).create();
        DatagramSocket sender = null;
        boolean destroyed = false;
        try {
            BlockingFragmentAdvanceService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime = (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-fragment-ack-destroy",
                    (Inet4Address) InetAddress.getByName("127.0.0.1"), 8, null);
            List<LanNetworkPath> completePlan = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) completePlan.addAll(current.paths());
            completePlan.add(secondaryPath);
            lifecycle.reconcileCompletePlan(completePlan);
            LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull("fragment ACK test path must receive a current generation", version);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            setField(service, "lanChatListenerPathPlan",
                    planConstructor.newInstance(secondaryPath, Collections.singletonList(secondaryPath)));
            Method startListener = TrackingService.class.getDeclaredMethod(
                    "startSecondaryLanChatListener", LanNetworkPath.class, LanPathVersion.class);
            startListener.setAccessible(true);
            startListener.invoke(service, secondaryPath, version);

            String fingerprint = secondaryPath.diagnosticFingerprint();
            LanChatListenerInstance instance = null;
            long listenerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < listenerDeadline) {
                instance = runtime.getInstance(fingerprint);
                if (instance != null && instance.socket() != null
                        && runtime.get(fingerprint) != null) break;
                Thread.sleep(10L);
            }
            assertNotNull("production secondary ACK listener must be installed", instance);
            assertNotNull("production secondary ACK listener socket must be published", instance.socket());
            assertNotNull("production secondary ACK listener Lease must be published",
                    runtime.get(fingerprint));

            LanChatStore store = (LanChatStore) field(service, "lanChatStore");
            assertNotNull("LAN Store must be initialized", store);
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            String senderId = "fragment-ack-peer";
            String messageId = "fragment-ack-destroy-" + System.nanoTime();
            long createdAtMs = System.currentTimeMillis();
            String body = new String(new char[601]).replace('\0', 'a');
            List<LanP2pFragments.Fragment> fragments = LanP2pFragments.split(body);
            assertTrue("ACK test message must exercise multiple fragments", fragments.size() > 1);
            assertTrue("empty recipient snapshot must create the discovery-pending Outbox row",
                    store.enqueueWithRecipientSnapshot(messageId, localPeerId, body,
                            createdAtMs, Collections.emptyMap()));

            android.content.ContentValues deadline = new android.content.ContentValues();
            deadline.put("delivery_deadline_ms", System.currentTimeMillis() + 60000L);
            assertTrue("test must open the bounded discovery ACK window",
                    store.getWritableDatabase().update("lan_outbox", deadline,
                            "message_id=?", new String[]{messageId}) == 1);

            sender = new DatagramSocket(8887, InetAddress.getByName("127.0.0.1"));
            JSONObject ack = LanP2pProtocol.create(
                    "chat.fragment.ack", senderId, "android", "android-main");
            ack.put("target_peer_id", localPeerId);
            ack.put("message_id", messageId);
            ack.put("fragment_index", 0);
            ack.put("status", "received");
            byte[] payload = LanP2pProtocol.encode(ack, secret);
            sender.send(new DatagramPacket(payload, payload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));

            assertTrue("authenticated fragment ACK must persist and reach continuation submission",
                    continuationExecuteEntered.await(3L, TimeUnit.SECONDS));
            String persistedBitmap = store.loadTargetFragmentAckBitmap(messageId, senderId);
            assertNotNull("authenticated broadcast fragment ACK must create a durable target bitmap",
                    persistedBitmap);
            assertTrue("first ACK bit must be durable before continuation submission",
                    persistedBitmap.charAt(0) == '1');
            assertTrue("all remaining fragment bits must remain pending",
                    persistedBitmap.substring(1).matches("0+"));

            // The ACK executor has committed the bitmap and passed the schedule guard,
            // but the Fragment Send executor submission has not happened yet.
            controller.destroy();
            destroyed = true;
            assertTrue("Destroy must close the Service Epoch before continuation submission",
                    booleanField(service, "serviceDestroyed"));
            allowContinuationExecute.countDown();
            assertTrue("closed Fragment Send executor must reject the late continuation",
                    continuationRejected.await(2L, TimeUnit.SECONDS));

            long cleanupDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2L);
            java.util.Set<?> active = (java.util.Set<?>) field(service, "activeLanChatFragmentAdvances");
            java.util.Set<?> pending = (java.util.Set<?>) field(service, "pendingLanChatFragmentAdvances");
            while (System.nanoTime() < cleanupDeadline && (!active.isEmpty() || !pending.isEmpty())) {
                Thread.sleep(10L);
            }
            assertTrue("rejected continuation must release its active coalescing key", active.isEmpty());
            assertTrue("rejected continuation must clear its pending coalescing key", pending.isEmpty());
            // The old helper is owned by the Service and is closed asynchronously only
            // after every accepted executor task drains. Never query it after teardown;
            // wait for its dedicated closer, then verify durability through a fresh helper.
            long storeCloseDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8L);
            while (System.nanoTime() < storeCloseDeadline
                    && (field(service, "lanChatStore") != null
                        || isThreadAliveNamed("LanChat-Store-Close"))) {
                Thread.sleep(10L);
            }
            assertNull("Service-owned Store reference must clear after executor drain",
                    field(service, "lanChatStore"));
            assertFalse("Store closer must finish before persistence is verified",
                    isThreadAliveNamed("LanChat-Store-Close"));
            LanChatStore reopenedStore = new LanChatStore(service);
            try {
                assertTrue("durable ACK bitmap must survive Store close and reopen",
                        persistedBitmap.equals(
                                reopenedStore.loadTargetFragmentAckBitmap(messageId, senderId)));
            } finally {
                reopenedStore.closeStore();
            }
        } finally {
            allowContinuationExecute.countDown();
            if (sender != null) sender.close();
            if (!destroyed) controller.destroy();
            BlockingFragmentAdvanceService.continuationExecuteEntered = null;
            BlockingFragmentAdvanceService.allowContinuationExecute = null;
            BlockingFragmentAdvanceService.continuationRejected = null;
        }
    }

    @Test
    public void recreatedServiceGetsFreshInstanceIdentityAndLiveLifecycleState() throws Exception {
        ServiceController<TrackingService> firstController =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService first = firstController.get();
        String firstId = (String) field(first, "serviceInstanceId");
        firstController.destroy();

        ServiceController<TrackingService> secondController =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService second = secondController.get();
        try {
            String secondId = (String) field(second, "serviceInstanceId");
            assertNotNull(firstId);
            assertNotNull(secondId);
            assertNotEquals("a recreated service must own a new instance identity",
                    firstId, secondId);
            assertFalse("new service must not inherit destroyed state",
                    booleanField(second, "serviceDestroyed"));
        } finally {
            secondController.destroy();
        }
    }


    @Test
    public void ordinaryChatAckUsesProductionSecondaryListenerAndRespectsDiscoveryWindow()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        DatagramSocket sender = null;
        try {
            TrackingService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime =
                    (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-ordinary-chat-ack",
                    (Inet4Address) InetAddress.getByName("127.0.0.1"), 8, null);
            List<LanNetworkPath> completePlan = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) completePlan.addAll(current.paths());
            completePlan.add(secondaryPath);
            lifecycle.reconcileCompletePlan(completePlan);
            LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull("ordinary ACK test path must receive a current generation", version);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            setField(service, "lanChatListenerPathPlan",
                    planConstructor.newInstance(secondaryPath, Collections.singletonList(secondaryPath)));
            Method startListener = TrackingService.class.getDeclaredMethod(
                    "startSecondaryLanChatListener", LanNetworkPath.class, LanPathVersion.class);
            startListener.setAccessible(true);
            startListener.invoke(service, secondaryPath, version);

            String fingerprint = secondaryPath.diagnosticFingerprint();
            LanChatListenerInstance instance = null;
            long listenerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < listenerDeadline) {
                instance = runtime.getInstance(fingerprint);
                if (instance != null && instance.socket() != null
                        && runtime.get(fingerprint) != null) break;
                Thread.sleep(10L);
            }
            assertNotNull("production secondary listener must be installed", instance);
            assertNotNull("production secondary listener socket must be published", instance.socket());
            assertNotNull("production secondary listener Lease must be published",
                    runtime.get(fingerprint));

            LanChatStore store = (LanChatStore) field(service, "lanChatStore");
            assertNotNull("LAN Store must be initialized", store);
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            Field secretField = TrackingService.class.getDeclaredField("RESCUE_SECRET");
            secretField.setAccessible(true);
            String secret = (String) secretField.get(null);
            String senderId = "ordinary-chat-ack-peer";
            sender = new DatagramSocket(8887, InetAddress.getByName("127.0.0.1"));

            String openMessageId = "ordinary-chat-ack-open-" + System.nanoTime();
            assertTrue("empty recipient snapshot must enqueue a discovery-pending message",
                    store.enqueueWithRecipientSnapshot(openMessageId, localPeerId, "open-window",
                            System.currentTimeMillis(), Collections.emptyMap()));
            assertTrue("test must open the first-discovery window",
                    store.beginOrReadDiscoveryWindow(openMessageId)
                            == LanChatStore.DISCOVERY_WINDOW_STARTED);

            JSONObject openAck = LanP2pProtocol.create(
                    "chat.ack", senderId, "android", "android-main");
            openAck.put("target_peer_id", localPeerId);
            openAck.put("message_id", openMessageId);
            openAck.put("status", "stored");
            byte[] openPayload = LanP2pProtocol.encode(openAck, secret);
            sender.send(new DatagramPacket(openPayload, openPayload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));

            long ackDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            List<LanChatStore.Target> openTargets = Collections.emptyList();
            while (System.nanoTime() < ackDeadline) {
                openTargets = store.loadTargets(openMessageId);
                if (!openTargets.isEmpty()) break;
                Thread.sleep(10L);
            }
            assertTrue("authenticated ordinary chat.ack must create a message-scoped target",
                    openTargets.size() == 1);
            assertTrue("the newly admitted target must be durably ACKed",
                    "acked".equals(openTargets.get(0).status));
            assertTrue("ordinary chat.ack must not promote a reusable peer route",
                    !((java.util.Map<?, ?>) field(service, "verifiedChatPeers")).containsKey(senderId));

            String fixedMessageId = "ordinary-chat-ack-fixed-" + System.nanoTime();
            assertTrue("known-recipient snapshot must enqueue its frozen target set",
                    store.enqueueWithRecipientSnapshot(fixedMessageId, localPeerId, "fixed-window",
                            System.currentTimeMillis(), Collections.singletonMap(
                                    "ordinary-chat-fixed-peer",
                                    new java.net.InetSocketAddress("192.0.2.12", 8888))));
            List<LanChatStore.Target> fixedBefore = store.loadTargets(fixedMessageId);
            assertTrue("fixed snapshot must contain exactly its original recipient",
                    fixedBefore.size() == 1
                            && "ordinary-chat-fixed-peer".equals(fixedBefore.get(0).peerId));

            JSONObject outsiderAck = LanP2pProtocol.create(
                    "chat.ack", senderId, "android", "android-main");
            outsiderAck.put("target_peer_id", localPeerId);
            outsiderAck.put("message_id", fixedMessageId);
            outsiderAck.put("status", "stored");
            byte[] outsiderPayload = LanP2pProtocol.encode(outsiderAck, secret);
            sender.send(new DatagramPacket(outsiderPayload, outsiderPayload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));

            Thread.sleep(500L);
            List<LanChatStore.Target> fixedAfter = store.loadTargets(fixedMessageId);
            assertTrue("an authenticated ACK from an unknown peer must not expand a fixed snapshot",
                    fixedAfter.size() == 1
                            && "ordinary-chat-fixed-peer".equals(fixedAfter.get(0).peerId)
                            && "pending".equals(fixedAfter.get(0).status));

            String closedMessageId = "ordinary-chat-ack-closed-" + System.nanoTime();
            assertTrue("second empty recipient snapshot must enqueue",
                    store.enqueueWithRecipientSnapshot(closedMessageId, localPeerId, "closed-window",
                            System.currentTimeMillis(), Collections.emptyMap()));
            assertTrue("second message must open its own discovery window",
                    store.beginOrReadDiscoveryWindow(closedMessageId)
                            == LanChatStore.DISCOVERY_WINDOW_STARTED);
            store.getWritableDatabase().execSQL(
                    "UPDATE lan_outbox SET delivery_deadline_ms=1 WHERE message_id=?",
                    new Object[]{closedMessageId});

            JSONObject lateAck = LanP2pProtocol.create(
                    "chat.ack", senderId, "android", "android-main");
            lateAck.put("target_peer_id", localPeerId);
            lateAck.put("message_id", closedMessageId);
            lateAck.put("status", "stored");
            byte[] latePayload = LanP2pProtocol.encode(lateAck, secret);
            sender.send(new DatagramPacket(latePayload, latePayload.length,
                    InetAddress.getByName("127.0.0.1"), 8888));

            Thread.sleep(500L);
            assertTrue("late authenticated chat.ack must not create a target after window close",
                    store.loadTargets(closedMessageId).isEmpty());
        } finally {
            if (sender != null) sender.close();
            controller.destroy();
        }
    }

    @Test
    public void repeatedLocateOnceTriggersKeepOneServiceOwnedRequestAndDestroyClearsIt()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }
            if (field(service, "locationManager") == null) {
                setField(service, "locationManager",
                        service.getSystemService(android.content.Context.LOCATION_SERVICE));
            }

            Method request = TrackingService.class.getDeclaredMethod(
                    "requestSingleLocationAndReport");
            request.setAccessible(true);
            request.invoke(service);

            Object listener = field(service, "singleLocationListener");
            Object timeoutHandler = field(service, "singleLocationTimeoutHandler");
            Object timeoutRunnable = field(service, "singleLocationTimeoutRunnable");
            assertNotNull("first locate-once trigger must publish its Listener", listener);
            assertNotNull("first locate-once trigger must publish its timeout Handler", timeoutHandler);
            assertNotNull("first locate-once trigger must publish its timeout Runnable", timeoutRunnable);

            // Manual, UDP and HTTP commands may converge here while one request is active.
            request.invoke(service);
            assertSame("a duplicate trigger must not orphan the first Listener",
                    listener, field(service, "singleLocationListener"));
            assertSame("a duplicate trigger must not orphan the first timeout Handler",
                    timeoutHandler, field(service, "singleLocationTimeoutHandler"));
            assertSame("a duplicate trigger must not orphan the first timeout Runnable",
                    timeoutRunnable, field(service, "singleLocationTimeoutRunnable"));
        } finally {
            controller.destroy();
        }

        assertNull("destroy must clear the one-shot Listener",
                field(service, "singleLocationListener"));
        assertNull("destroy must clear the one-shot timeout Handler",
                field(service, "singleLocationTimeoutHandler"));
        assertNull("destroy must clear the one-shot timeout Runnable",
                field(service, "singleLocationTimeoutRunnable"));
    }

    @Test
    public void networkCallbackPairUsesPlatformRegistrationAndIsUnregisteredOnDestroy()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        android.net.ConnectivityManager connectivityManager =
                (android.net.ConnectivityManager) service.getSystemService(
                        android.content.Context.CONNECTIVITY_SERVICE);
        ShadowConnectivityManager shadow = Shadows.shadowOf(connectivityManager);
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);

            Object defaultCallback = field(service, "networkCallback");
            Object wifiCallback = field(service, "wifiLanNetworkCallback");
            assertNotNull("default-network callback must be published", defaultCallback);
            assertNotNull("Wi-Fi LAN callback must be published", wifiCallback);
            assertTrue("default-network callback must be registered with ConnectivityManager",
                    shadow.getNetworkCallbacks().contains(defaultCallback));
            assertTrue("Wi-Fi LAN callback must be registered with ConnectivityManager",
                    shadow.getNetworkCallbacks().contains(wifiCallback));
            assertTrue("both observers must be registered as one pair",
                    shadow.getNetworkCallbacks().size() == 2);
        } finally {
            controller.destroy();
        }

        assertTrue("Service Destroy must unregister both platform callbacks",
                shadow.getNetworkCallbacks().isEmpty());
    }

    @Test
    public void batteryReceiverIsRegisteredAndUnregisteredWithServiceLifecycle()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        ShadowApplication shadowApplication = Shadows.shadowOf(service.getApplication());
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            if (field(service, "batteryMonitor") == null) {
                Method register = TrackingService.class.getDeclaredMethod("registerBatteryMonitor");
                register.setAccessible(true);
                register.invoke(service);
            }
            Object receiver = field(service, "batteryMonitor");
            assertNotNull("battery receiver must be published", receiver);
            assertTrue("battery receiver must be registered with the application context",
                    shadowApplication.getRegisteredReceivers().stream()
                            .anyMatch(wrapper -> wrapper.getBroadcastReceiver() == receiver));
        } finally {
            controller.destroy();
        }

        final Object expectedReceiver = field(service, "batteryMonitor");
        assertFalse("Service Destroy must unregister the battery receiver",
                shadowApplication.getRegisteredReceivers().stream()
                        .anyMatch(wrapper -> wrapper.getBroadcastReceiver() == expectedReceiver));
    }


    @Test
    public void secondNetworkCallbackRegistrationFailureRollsBackFirstAndAllowsRetry()
            throws Exception {
        ServiceController<FailOnceRegistrationService> controller =
                Robolectric.buildService(FailOnceRegistrationService.class).create();
        FailOnceRegistrationService service = controller.get();
        android.net.ConnectivityManager connectivityManager =
                (android.net.ConnectivityManager) service.getSystemService(
                        android.content.Context.CONNECTIVITY_SERVICE);
        ShadowConnectivityManager shadow = Shadows.shadowOf(connectivityManager);
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }
            service.failWifiRegistration = true;
            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);

            assertNull("failed pair must clear the default callback field",
                    field(service, "networkCallback"));
            assertNull("failed pair must clear the Wi-Fi callback field",
                    field(service, "wifiLanNetworkCallback"));
            assertTrue("first platform registration must be rolled back",
                    shadow.getNetworkCallbacks().isEmpty());

            register.invoke(service);
            assertNotNull("retry must publish the default callback", field(service, "networkCallback"));
            assertNotNull("retry must publish the Wi-Fi callback", field(service, "wifiLanNetworkCallback"));
            assertTrue("retry must register both callbacks",
                    shadow.getNetworkCallbacks().size() == 2);
        } finally {
            controller.destroy();
        }
        assertTrue("destroy must unregister callbacks after successful retry",
                shadow.getNetworkCallbacks().isEmpty());
    }

    @Test
    public void batteryReceiverRegistrationFailureClearsStateAndAllowsRetry()
            throws Exception {
        ServiceController<FailOnceRegistrationService> controller =
                Robolectric.buildService(FailOnceRegistrationService.class).create();
        FailOnceRegistrationService service = controller.get();
        ShadowApplication shadowApplication = Shadows.shadowOf(service.getApplication());
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }
            Object existing = field(service, "batteryMonitor");
            if (existing != null) {
                service.unregisterReceiver((android.content.BroadcastReceiver) existing);
                setField(service, "batteryMonitor", null);
            }
            service.failBatteryRegistration = true;
            Method register = TrackingService.class.getDeclaredMethod("registerBatteryMonitor");
            register.setAccessible(true);
            register.invoke(service);

            assertNull("failed registration must not retain an unregistered receiver",
                    field(service, "batteryMonitor"));
            final Object failedReceiver = service.failedBatteryReceiver;
            assertNotNull("failure injection must capture the attempted receiver", failedReceiver);
            assertFalse("failed receiver must not appear in platform registrations",
                    shadowApplication.getRegisteredReceivers().stream()
                            .anyMatch(wrapper -> wrapper.getBroadcastReceiver() == failedReceiver));

            register.invoke(service);
            Object receiver = field(service, "batteryMonitor");
            assertNotNull("retry must publish a new battery receiver", receiver);
            assertTrue("retry must register the receiver with the platform",
                    shadowApplication.getRegisteredReceivers().stream()
                            .anyMatch(wrapper -> wrapper.getBroadcastReceiver() == receiver));
        } finally {
            controller.destroy();
        }
    }


    @Test
    public void serviceDestroyWaitsForInFlightPlatformRegistrationAndThenUnregistersBoth()
            throws Exception {
        BlockingNetworkRegistrationService.wifiRegistrationEntered = new CountDownLatch(1);
        BlockingNetworkRegistrationService.allowWifiRegistration = new CountDownLatch(1);
        ServiceController<BlockingNetworkRegistrationService> controller =
                Robolectric.buildService(BlockingNetworkRegistrationService.class).create();
        BlockingNetworkRegistrationService service = controller.get();
        android.net.ConnectivityManager cm =
                (android.net.ConnectivityManager) service.getSystemService(
                        android.content.Context.CONNECTIVITY_SERVICE);
        ShadowConnectivityManager shadow = Shadows.shadowOf(cm);
        java.util.concurrent.atomic.AtomicReference<Throwable> registrationFailure =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread registration = null;
        Thread releaseRegistration = null;
        boolean destroyed = false;
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }
            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            registration = new Thread(() -> {
                try {
                    register.invoke(service);
                } catch (Throwable failure) {
                    registrationFailure.set(failure);
                }
            }, "test-network-registration");
            registration.start();
            assertTrue("registration must reach the second platform registration boundary",
                    BlockingNetworkRegistrationService.wifiRegistrationEntered.await(
                            2, TimeUnit.SECONDS));
            assertEquals("first platform callback must already be registered", 1,
                    shadow.getNetworkCallbacks().size());

            // Keep the test thread as the Robolectric lifecycle caller. A separate releaser
            // opens the registration barrier after a bounded delay while destroy() waits
            // synchronously for ServiceRegistrationGate.close() to acquire the same lock.
            releaseRegistration = new Thread(() -> {
                try {
                    Thread.sleep(150L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    BlockingNetworkRegistrationService.allowWifiRegistration.countDown();
                }
            }, "test-release-network-registration");
            releaseRegistration.start();

            long destroyStartedAt = System.nanoTime();
            controller.destroy();
            destroyed = true;
            long destroyElapsedMs = TimeUnit.NANOSECONDS.toMillis(
                    System.nanoTime() - destroyStartedAt);

            assertTrue("Service destroy must wait for the in-flight platform registration",
                    destroyElapsedMs >= 100L);
            releaseRegistration.join(2000L);
            registration.join(2000L);
            assertFalse("registration thread must finish", registration.isAlive());
            assertNull("registration must not throw", registrationFailure.get());
            assertTrue("destroy must unregister both platform callbacks",
                    shadow.getNetworkCallbacks().isEmpty());
            assertTrue("registration gate must be closed",
                    ((ServiceRegistrationGate) field(service, "registrationGate")).isClosed());
        } finally {
            BlockingNetworkRegistrationService.allowWifiRegistration.countDown();
            if (releaseRegistration != null) releaseRegistration.join(1000L);
            if (registration != null) registration.join(2000L);
            if (!destroyed) controller.destroy();
            BlockingNetworkRegistrationService.wifiRegistrationEntered = null;
            BlockingNetworkRegistrationService.allowWifiRegistration = null;
        }
    }

    @Test
    public void actualRegistrationEntrypointsRejectCallsAfterServiceDestroy() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        android.net.ConnectivityManager connectivityManager =
                (android.net.ConnectivityManager) service.getSystemService(
                        android.content.Context.CONNECTIVITY_SERVICE);
        ShadowConnectivityManager shadowConnectivity = Shadows.shadowOf(connectivityManager);
        ShadowApplication shadowApplication = Shadows.shadowOf(service.getApplication());
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            Method registerNetwork = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            registerNetwork.setAccessible(true);
            registerNetwork.invoke(service);
            Method registerBattery = TrackingService.class.getDeclaredMethod("registerBatteryMonitor");
            registerBattery.setAccessible(true);
            if (field(service, "batteryMonitor") == null) {
                registerBattery.invoke(service);
            }

            Object defaultCallback = field(service, "networkCallback");
            Object wifiCallback = field(service, "wifiLanNetworkCallback");
            Object batteryReceiver = field(service, "batteryMonitor");
            assertNotNull(defaultCallback);
            assertNotNull(wifiCallback);
            assertNotNull(batteryReceiver);
            assertTrue(shadowConnectivity.getNetworkCallbacks().size() == 2);
            final Object expectedBatteryReceiver = batteryReceiver;
            assertTrue(shadowApplication.getRegisteredReceivers().stream()
                    .anyMatch(wrapper -> wrapper.getBroadcastReceiver() == expectedBatteryReceiver));
        } finally {
            controller.destroy();
        }

        assertTrue("destroy must close the actual Service registration gate",
                ((ServiceRegistrationGate) field(service, "registrationGate")).isClosed());

        Method registerNetwork = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
        registerNetwork.setAccessible(true);
        registerNetwork.invoke(service);
        Method registerBattery = TrackingService.class.getDeclaredMethod("registerBatteryMonitor");
        registerBattery.setAccessible(true);
        registerBattery.invoke(service);
        Method startLocation = TrackingService.class.getDeclaredMethod("startLocationUpdates");
        startLocation.setAccessible(true);
        startLocation.invoke(service);
        Method locateOnce = TrackingService.class.getDeclaredMethod("requestSingleLocationAndReport");
        locateOnce.setAccessible(true);
        locateOnce.invoke(service);

        assertTrue("post-destroy calls must not re-register either platform callback",
                shadowConnectivity.getNetworkCallbacks().isEmpty());
        final Object expectedBatteryReceiver = field(service, "batteryMonitor");
        assertFalse("post-destroy calls must not re-register the battery receiver",
                shadowApplication.getRegisteredReceivers().stream()
                        .anyMatch(wrapper -> wrapper.getBroadcastReceiver() == expectedBatteryReceiver));
        assertNull("post-destroy locate-once call must not publish a Listener",
                field(service, "singleLocationListener"));
        assertNull("post-destroy locate-once call must not publish a timeout Handler",
                field(service, "singleLocationTimeoutHandler"));
        assertNull("post-destroy locate-once call must not publish a timeout Runnable",
                field(service, "singleLocationTimeoutRunnable"));
    }


    @Test
    public void locateOnceSuccessAndTimeoutCallbacksAreIdempotentInEitherOrder() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }
            if (field(service, "locationManager") == null) {
                setField(service, "locationManager",
                        service.getSystemService(android.content.Context.LOCATION_SERVICE));
            }
            // Keep this test focused on the one-shot state machine, not report I/O.
            ((java.util.concurrent.atomic.AtomicBoolean) field(service, "reportInFlight")).set(true);

            Method request = TrackingService.class.getDeclaredMethod(
                    "requestSingleLocationAndReport");
            request.setAccessible(true);

            // Success wins: a subsequently delivered/stale timeout must be a no-op.
            request.invoke(service);
            Object successListener = field(service, "singleLocationListener");
            Object successTimeout = field(service, "singleLocationTimeoutRunnable");
            assertNotNull(successListener);
            assertNotNull(successTimeout);
            android.location.Location freshLocation = new android.location.Location("gps");
            freshLocation.setLatitude(35.0);
            freshLocation.setLongitude(139.0);
            freshLocation.setAccuracy(12.0f);
            successListener.getClass().getMethod("onLocationChanged",
                    android.location.Location.class).invoke(successListener, freshLocation);
            assertSame("success callback must publish the fresh location",
                    freshLocation, field(service, "lastLocation"));
            ((Runnable) successTimeout).run();
            assertNull("success must retire the active Listener",
                    field(service, "singleLocationListener"));
            assertNull("success must retire the timeout Handler",
                    field(service, "singleLocationTimeoutHandler"));
            assertNull("success must retire the timeout Runnable",
                    field(service, "singleLocationTimeoutRunnable"));

            // Timeout wins: a subsequently delivered/stale location callback must be a no-op.
            request.invoke(service);
            Object timeoutListener = field(service, "singleLocationListener");
            Object timeoutRunnable = field(service, "singleLocationTimeoutRunnable");
            assertNotNull(timeoutListener);
            assertNotNull(timeoutRunnable);
            ((Runnable) timeoutRunnable).run();
            timeoutListener.getClass().getMethod("onLocationChanged",
                    android.location.Location.class).invoke(timeoutListener, new Object[]{null});
            assertNull("timeout must retire the active Listener",
                    field(service, "singleLocationListener"));
            assertNull("timeout must retire the timeout Handler",
                    field(service, "singleLocationTimeoutHandler"));
            assertNull("timeout must retire the timeout Runnable",
                    field(service, "singleLocationTimeoutRunnable"));
        } finally {
            controller.destroy();
        }
    }


    @Test
    // Guards the no-LAN early return before any socket/Listener allocation.
    public void noUsablePrimaryPathDoesNotCreateListenerOrSocket() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        try {
            TrackingService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }
            setField(service, "lanChatListenerPathPlan", null);
            setField(service, "wifiLanFingerprint", "NO_WIFI");
            setField(service, "isListeningForRescue", false);
            setField(service, "activeLanChatListenerInstance", null);
            setField(service, "rescueSocketRef", null);

            Method start = TrackingService.class.getDeclaredMethod("startRescueListener");
            start.setAccessible(true);
            start.invoke(service);

            assertFalse("no usable path must not mark Primary Listener active",
                    booleanField(service, "isListeningForRescue"));
            assertNull("no usable path must not publish a Listener instance",
                    field(service, "activeLanChatListenerInstance"));
            assertNull("no usable path must not publish a UDP ingress Socket",
                    field(service, "rescueSocketRef"));
        } finally {
            controller.destroy();
        }
    }


}
