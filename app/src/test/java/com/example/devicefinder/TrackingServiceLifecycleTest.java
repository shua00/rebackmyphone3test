package com.example.devicefinder;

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
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceLifecycleTest {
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
    public void fragmentContinuationBlockedAtFinalDispatchGateCannotSendAfterLeaseRevocation()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        DatagramSocket receiver = null;
        try {
            TrackingService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) { startup.interrupt(); startup.join(1000L); }

            Inet4Address siteLocalAddress = null;
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements() && siteLocalAddress == null) {
                NetworkInterface networkInterface = interfaces.nextElement();
                if (!networkInterface.isUp() || networkInterface.isLoopback()) continue;
                Enumeration<InetAddress> addresses = networkInterface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && address.isSiteLocalAddress()
                            && !address.isLoopbackAddress()) {
                        siteLocalAddress = (Inet4Address) address;
                        break;
                    }
                }
            }
            assertNotNull("CI host must expose a site-local IPv4 address", siteLocalAddress);
            final Inet4Address ackAddress = siteLocalAddress;

            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            LanChatListenerRuntime runtime = (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-fragment-continuation-revoke", ackAddress, 24, null);
            List<LanNetworkPath> completePlan = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) completePlan.addAll(current.paths());
            completePlan.add(secondaryPath);
            lifecycle.reconcileCompletePlan(completePlan);
            LanPathVersion version = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull(version);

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
            assertNotNull(instance.socket());
            final LanChatListenerRuntime.Lease lease = runtime.get(fingerprint);
            assertNotNull(lease);
            final LanChatDispatchContext ingressContext = LanChatDispatchContext.capture(
                    runtime, lease.socket, fingerprint, lease.generation);
            assertNotNull(ingressContext);

            final LanChatStore store = (LanChatStore) field(service, "lanChatStore");
            assertNotNull(store);
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            String senderId = "fragment-ack-peer";
            final String messageId = "fragment-revoke-" + System.nanoTime();
            long createdAtMs = System.currentTimeMillis();
            String body = new String(new char[2701]).replace('\0', 'b');
            List<LanP2pFragments.Fragment> fragments = LanP2pFragments.split(body);
            assertTrue("message must contain more than the first eight-fragment window",
                    fragments.size() > 8);
            assertTrue(store.enqueueWithRecipientSnapshot(messageId, localPeerId, body,
                    createdAtMs, Collections.emptyMap()));
            android.content.ContentValues deadline = new android.content.ContentValues();
            deadline.put("delivery_deadline_ms", System.currentTimeMillis() + 60000L);
            assertTrue(store.getWritableDatabase().update("lan_outbox", deadline,
                    "message_id=?", new String[]{messageId}) == 1);

            receiver = new DatagramSocket(8887, ackAddress);
            receiver.setSoTimeout(700);
            final DatagramSocket udpReceiver = receiver;
            final LanDispatchGate gate = (LanDispatchGate) field(service, "lanDispatchGate");
            final Method processFragmentAck = TrackingService.class.getDeclaredMethod(
                    "processAuthenticatedLanChatFragmentAck",
                    String.class, String.class, InetAddress.class, int.class, int.class,
                    LanChatStore.class, LanChatDispatchContext.class, long.class, boolean.class,
                    Class.forName("com.example.devicefinder.TrackingService$AckIngressReceipt"));
            processFragmentAck.setAccessible(true);

            assertTrue("the Path Write gate must be acquired for the race window",
                    gate.withPathWrites(Collections.singleton(version.pathIdentity), () -> {
                        try {
                            // The authenticated packet handler has already validated the frame
                            // in its ingress tests. Invoke its production ACK processor here so
                            // the continuation is queued while this Path Write gate is held.
                            processFragmentAck.invoke(service, messageId, senderId, ackAddress,
                                    8887, 7, store, ingressContext,
                                    android.os.SystemClock.elapsedRealtime(), true, null);
                            String bitmap = store.loadTargetFragmentAckBitmap(messageId, senderId);
                            assertNotNull("authenticated Fragment ACK bitmap must persist", bitmap);
                            assertTrue("eighth Fragment ACK bit must be durable",
                                    bitmap.length() > 8 && bitmap.charAt(7) == '1'
                                            && bitmap.substring(0, 7).matches("0{7}"));

                            boolean reachedFinalGate = false;
                            long gateDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
                            while (System.nanoTime() < gateDeadline && !reachedFinalGate) {
                                for (java.util.Map.Entry<Thread, StackTraceElement[]> entry
                                        : Thread.getAllStackTraces().entrySet()) {
                                    boolean inGate = false;
                                    boolean inContinuation = false;
                                    boolean inProductionSender = false;
                                    for (StackTraceElement frame : entry.getValue()) {
                                        if ("com.example.devicefinder.LanDispatchGate".equals(frame.getClassName())
                                                && "dispatch".equals(frame.getMethodName())) inGate = true;
                                        if ("com.example.devicefinder.TrackingService".equals(frame.getClassName())
                                                && "advanceLanChatFragmentWindow".equals(frame.getMethodName()))
                                            inContinuation = true;
                                        if ("com.example.devicefinder.LanChatPathDatagramSender".equals(frame.getClassName())
                                                && "send".equals(frame.getMethodName())) inProductionSender = true;
                                    }
                                    if (inGate && inContinuation && inProductionSender) {
                                        reachedFinalGate = true;
                                        break;
                                    }
                                }
                                if (!reachedFinalGate) Thread.sleep(10L);
                            }
                            assertTrue("Fragment continuation must reach and block at production final dispatch gate",
                                    reachedFinalGate);
                            assertTrue("the exact Listener Owner must revoke while the final sender is blocked",
                                    lease.resourceOwner.revoke());
                            assertTrue("the old Listener Lease must be removed",
                                    runtime.remove(lease));
                        } catch (Exception failure) {
                            throw new AssertionError("deterministic Fragment dispatch race failed", failure);
                        }
                    }));

            assertNull("old socket must no longer resolve to a current Listener Lease",
                    runtime.getBySocket(lease.socket));
            java.util.Set<?> active = (java.util.Set<?>) field(service, "activeLanChatFragmentAdvances");
            long drainDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < drainDeadline && !active.isEmpty()) Thread.sleep(10L);
            assertTrue("continuation must finish after stale final dispatch is rejected", active.isEmpty());

            try {
                DatagramPacket unexpected = new DatagramPacket(new byte[4096], 4096);
                udpReceiver.receive(unexpected);
                throw new AssertionError("revoked Listener Socket emitted a Fragment after final gate release");
            } catch (SocketTimeoutException expectedNoSend) {
                // No Fragment datagram was emitted by the revoked Listener Socket.
            }
        } finally {
            if (receiver != null) receiver.close();
            controller.destroy();
        }
    }

    @Test
    public void primaryBindFailureLeavesSecondaryHealthyButOutboxDoesNotPromoteIt()
            throws Exception {
        final Inet4Address primaryAddress =
                (Inet4Address) InetAddress.getByName("127.0.0.1");
        final Inet4Address secondaryAddress =
                (Inet4Address) InetAddress.getByName("127.0.0.2");
        DatagramSocket primaryPortBlocker = new DatagramSocket(8888, primaryAddress);
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        try {
            TrackingService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) {
                startup.interrupt();
                startup.join(1000L);
            }

            LanNetworkPath primaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-primary-bind-failure", primaryAddress, 32, primaryAddress);
            LanNetworkPath secondaryPath = LanNetworkPath.localInterfaceCandidate(
                    "test-secondary-survives-primary-bind-failure",
                    secondaryAddress, 32, secondaryAddress);
            LanPathLifecycle lifecycle = (LanPathLifecycle) field(service, "lanPathLifecycle");
            lifecycle.reconcileCompletePlan(java.util.Arrays.asList(primaryPath, secondaryPath));
            LanPathVersion primaryVersion = lifecycle.versionFor(primaryPath.identity());
            LanPathVersion secondaryVersion = lifecycle.versionFor(secondaryPath.identity());
            assertNotNull(primaryVersion);
            assertNotNull(secondaryVersion);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            LanChatListenerPathPlan plan = planConstructor.newInstance(
                    primaryPath, Collections.singletonList(secondaryPath));
            setField(service, "lanChatListenerPathPlan", plan);

            Method startPrimary = TrackingService.class.getDeclaredMethod("startRescueListener");
            startPrimary.setAccessible(true);
            startPrimary.invoke(service);

            LanChatListenerRuntime runtime =
                    (LanChatListenerRuntime) field(service, "lanChatListenerRuntime");
            String secondaryFingerprint = secondaryPath.diagnosticFingerprint();
            LanChatListenerRuntime.Lease secondaryLease = null;
            long secondaryDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
            while (System.nanoTime() < secondaryDeadline) {
                secondaryLease = runtime.get(secondaryFingerprint);
                if (secondaryLease != null && secondaryLease.isSocketUsable()
                        && runtime.getBySocket(secondaryLease.socket) == secondaryLease) break;
                Thread.sleep(10L);
            }
            assertNotNull("secondary Listener must remain available after primary bind failure",
                    secondaryLease);
            assertTrue("secondary Listener Lease must remain current",
                    secondaryLease.isSocketUsable()
                            && runtime.getBySocket(secondaryLease.socket) == secondaryLease);
            assertNull("failed primary bind must not publish rescueSocketRef",
                    field(service, "rescueSocketRef"));
            assertNull("failed primary bind must retire its primary Listener Instance",
                    field(service, "activeLanChatListenerInstance"));

            Method hasUsablePath = TrackingService.class.getDeclaredMethod("hasUsableWifiLanPath");
            hasUsablePath.setAccessible(true);
            assertFalse("secondary-only readiness must not satisfy the primary send gate",
                    (Boolean) hasUsablePath.invoke(service));

            LanChatStore store = (LanChatStore) field(service, "lanChatStore");
            assertNotNull(store);
            Method getPeerId = TrackingService.class.getDeclaredMethod("getUniqueDeviceId");
            getPeerId.setAccessible(true);
            String localPeerId = (String) getPeerId.invoke(service);
            String messageId = "primary-bind-failure-" + System.nanoTime();
            assertTrue(store.enqueueWithRecipientSnapshot(messageId, localPeerId,
                    "secondary-only-outbox-message", System.currentTimeMillis(),
                    Collections.emptyMap()));
            assertTrue("new Outbox message starts with zero charged attempts",
                    store.getOutboxRetryAttemptCount(messageId) == 0);

            Method transmit = TrackingService.class.getDeclaredMethod(
                    "transmitLocalUdpMessage", String.class, String.class);
            transmit.setAccessible(true);
            transmit.invoke(service, "secondary-only-outbox-message", messageId);
            assertTrue("Outbox must remain durable without charging an attempt when primary is absent",
                    store.getOutboxRetryAttemptCount(messageId) == 0);
            assertTrue("no message-scoped recipient may be invented without a message ACK",
                    store.loadTargets(messageId).isEmpty());
        } finally {
            controller.destroy();
            primaryPortBlocker.close();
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
    public void pathOwnerRevocationWhileFinalSenderWaitsOnPathGateSuppressesUdpSend()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        java.net.DatagramSocket receiver = null;
        Thread senderThread = null;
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
            LanNetworkPath path = LanNetworkPath.localInterfaceCandidate(
                    "test-final-sender-revoke",
                    (Inet4Address) InetAddress.getByName("127.0.0.1"), 8, null);
            List<LanNetworkPath> planPaths = new ArrayList<>();
            LanPathLifecycle.Snapshot current = lifecycle.currentSnapshot();
            if (current != null) planPaths.addAll(current.paths());
            planPaths.add(path);
            lifecycle.reconcileCompletePlan(planPaths);
            LanPathVersion version = lifecycle.versionFor(path.identity());
            assertNotNull("test path must have a live Path Generation", version);

            Constructor<LanChatListenerPathPlan> planConstructor =
                    LanChatListenerPathPlan.class.getDeclaredConstructor(LanNetworkPath.class, List.class);
            planConstructor.setAccessible(true);
            setField(service, "lanChatListenerPathPlan",
                    planConstructor.newInstance(path, Collections.singletonList(path)));
            Method startListener = TrackingService.class.getDeclaredMethod(
                    "startSecondaryLanChatListener", LanNetworkPath.class, LanPathVersion.class);
            startListener.setAccessible(true);
            startListener.invoke(service, path, version);

            String fingerprint = path.diagnosticFingerprint();
            LanChatListenerInstance instance = null;
            LanChatListenerRuntime.Lease lease = null;
            long listenerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
            while (System.nanoTime() < listenerDeadline) {
                instance = runtime.getInstance(fingerprint);
                lease = runtime.get(fingerprint);
                if (instance != null && instance.socket() != null && lease != null) break;
                Thread.sleep(10L);
            }
            assertNotNull("production listener instance must be installed", instance);
            assertNotNull("production listener Lease must be installed", lease);
            final LanChatListenerInstance installedInstance = instance;

            LanChatDispatchContext context = LanChatDispatchContext.capture(
                    runtime, installedInstance.socket(), fingerprint, lease.generation);
            assertNotNull("test must capture the exact live listener Lease", context);
            assertTrue("captured context must initially be current", context.isCurrent());

            receiver = new java.net.DatagramSocket(
                    new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            receiver.setSoTimeout(300);
            byte[] payload = "must-not-cross-revoked-path-owner".getBytes(StandardCharsets.UTF_8);
            DatagramPacket packet = new DatagramPacket(payload, payload.length,
                    InetAddress.getByName("127.0.0.1"), receiver.getLocalPort());
            LanChatPathDatagramSender pathSender =
                    (LanChatPathDatagramSender) field(service, "lanChatPathDatagramSender");
            LanDispatchGate gate = (LanDispatchGate) field(service, "lanDispatchGate");
            java.util.concurrent.atomic.AtomicReference<Throwable> sendFailure =
                    new java.util.concurrent.atomic.AtomicReference<>();
            CountDownLatch sendAttempted = new CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<Thread> senderRef =
                    new java.util.concurrent.atomic.AtomicReference<>();

            gate.withPathWrite(version.pathIdentity, () -> {
                        Thread worker = new Thread(() -> {
                            sendAttempted.countDown();
                            try {
                                pathSender.send(context, packet);
                            } catch (Throwable failure) {
                                sendFailure.set(failure);
                            }
                        }, "test-revoked-path-final-udp-send");
                        senderRef.set(worker);
                        worker.start();
                        try {
                            assertTrue("sender must start while the Path write gate is held",
                                    sendAttempted.await(1L, TimeUnit.SECONDS));
                            long waitDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2L);
                            while (System.nanoTime() < waitDeadline
                                    && worker.getState() != Thread.State.WAITING
                                    && worker.getState() != Thread.State.TIMED_WAITING) {
                                Thread.yield();
                            }
                            assertTrue("sender must reach and wait at the final Path read gate",
                                    worker.getState() == Thread.State.WAITING
                                            || worker.getState() == Thread.State.TIMED_WAITING);
                            assertTrue("the exact old resource owner must be revoked before releasing the gate",
                                    installedInstance.resourceOwner.revoke());
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError("sender gate barrier interrupted", interrupted);
                        }
                    });
            senderThread = senderRef.get();
            assertNotNull("sender worker must be captured", senderThread);
            senderThread.join(2000L);
            assertFalse("sender worker must finish after Path gate release", senderThread.isAlive());
            assertFalse("revoked context must no longer be current", context.isCurrent());
            assertTrue("final sender gate must reject the revoked owner",
                    sendFailure.get() instanceof java.net.SocketException);

            try {
                receiver.receive(new DatagramPacket(new byte[256], 256));
                assertTrue("old Socket must emit zero datagrams after owner revocation", false);
            } catch (SocketTimeoutException expectedNoDatagram) {
                // The sender reached the final Path read gate, lost authorization, and emitted nothing.
            }
        } finally {
            if (senderThread != null && senderThread.isAlive()) senderThread.join(1000L);
            if (receiver != null) receiver.close();
            controller.destroy();
        }
    }

}
