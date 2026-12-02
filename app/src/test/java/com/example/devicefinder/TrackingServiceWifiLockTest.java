package com.example.devicefinder;

import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Looper;
import android.os.PowerManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34)
// Cross-check fixture: run unchanged W10/W11 against the verified TS-RES-01 service candidate.
public class TrackingServiceWifiLockTest {

    private static Field field(String name) throws Exception {
        Field field = TrackingService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void stopStartupWorker(TrackingService service) throws Exception {
        Thread startup = (Thread) field("startupThread").get(service);
        if (startup != null) {
            startup.interrupt();
            startup.join(1000L);
        }
    }

    // lastAlarmTriggerTime is static in production. Reset it so one test's alarm
    // cannot suppress another test through the production 2-second debounce.
    private static void resetAlarmTriggerThrottle() throws Exception {
        Field throttle = field("lastAlarmTriggerTime");
        throttle.setLong(null, 0L);
    }

    /**
     * Hold the service's shared WifiLock from a real background worker thread.
     * reportInFlight is set to model sendReport's admission gate: the alarm's
     * duplicate sendReport call must be rejected while this worker owns the lock.
     *
     * This deliberately isolates lock ownership/concurrency from HTTP and location
     * dependencies; it is not an end-to-end HTTP report integration test.
     */
    private static InFlightWorker startInFlightWorker(TrackingService service)
            throws Exception {
        WifiManager manager =
                (WifiManager) service.getSystemService(Context.WIFI_SERVICE);
        WifiManager.WifiLock lock = manager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TrackingServiceWifiLockTest");
        lock.setReferenceCounted(false);
        field("wifiLock").set(service, lock);
        return startInFlightWorker(service, lock);
    }

    private static InFlightWorker startInFlightWorker(
            TrackingService service, WifiManager.WifiLock lock) throws Exception {
        ((AtomicBoolean) field("reportInFlight").get(service)).set(true);

        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch allowExit = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                lock.acquire();
                entered.countDown();
                if (!allowExit.await(60, TimeUnit.SECONDS)) {
                    throw new AssertionError("test did not release the in-flight worker");
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            } finally {
                if (lock.isHeld()) lock.release();
                finished.countDown();
            }
        }, "TrackingServiceWifiLockTest-worker");
        worker.setDaemon(true);
        worker.start();
        assertTrue("background report worker should acquire the lock",
                entered.await(2, TimeUnit.SECONDS));
        return new InFlightWorker(lock, allowExit, finished, worker);
    }

    private static final class InFlightWorker {
        final WifiManager.WifiLock lock;
        final CountDownLatch allowExit;
        final CountDownLatch finished;
        final Thread worker;

        InFlightWorker(WifiManager.WifiLock lock, CountDownLatch allowExit,
                       CountDownLatch finished, Thread worker) {
            this.lock = lock;
            this.allowExit = allowExit;
            this.finished = finished;
            this.worker = worker;
        }

        void finish() throws Exception {
            allowExit.countDown();
            assertTrue("background worker should finish during test cleanup",
                    finished.await(2, TimeUnit.SECONDS));
            worker.join(2000L);
            assertTrue("background worker thread should terminate", !worker.isAlive());
        }
    }


    /**
     * A dependency-free loopback HTTP endpoint. It pauses after receiving request
     * headers so tests can inspect the real report worker while its HTTP call is active.
     */
    private static final class LocalHttpEndpoint implements AutoCloseable {
        final ServerSocket server;
        final CountDownLatch requestReceived = new CountDownLatch(1);
        final CountDownLatch allowResponse = new CountDownLatch(1);
        final CountDownLatch responseFinished = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final int statusCode;
        final String responseBody;
        volatile Socket acceptedSocket;
        final Thread thread;

        LocalHttpEndpoint(int statusCode, String responseBody) throws Exception {
            this.statusCode = statusCode;
            this.responseBody = responseBody;
            server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            thread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    acceptedSocket = socket;
                    socket.setSoTimeout(10000);
                    InputStream input = socket.getInputStream();
                    int a = -1, b = -1, c = -1, d;
                    while ((d = input.read()) != -1) {
                        if (a == '\r' && b == '\n' && c == '\r' && d == '\n') break;
                        a = b;
                        b = c;
                        c = d;
                    }
                    if (d == -1) throw new IllegalStateException("HTTP request ended before headers completed");
                    requestReceived.countDown();
                    if (!allowResponse.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test did not release the HTTP response");
                    }
                    byte[] body = responseBody.getBytes(StandardCharsets.UTF_8);
                    String reason = statusCode == 200 ? "OK" : "Test Failure";
                    String headers = "HTTP/1.1 " + statusCode + " " + reason + "\r\n"
                            + "Content-Type: application/json; charset=utf-8\r\n"
                            + "Content-Length: " + body.length + "\r\n"
                            + "Connection: close\r\n\r\n";
                    OutputStream output = socket.getOutputStream();
                    output.write(headers.getBytes(StandardCharsets.ISO_8859_1));
                    output.write(body);
                    output.flush();
                } catch (Throwable t) {
                    failure.set(t);
                } finally {
                    requestReceived.countDown();
                    responseFinished.countDown();
                }
            }, "TrackingServiceWifiLockTest-http");
            thread.setDaemon(true);
            thread.start();
        }

        String url() {
            return "http://127.0.0.1:" + server.getLocalPort() + "/report";
        }

        void awaitRequest() throws Exception {
            assertTrue("real report worker should reach the local HTTP endpoint",
                    requestReceived.await(5, TimeUnit.SECONDS));
            Throwable error = failure.get();
            if (error != null) throw new AssertionError("local HTTP endpoint failed", error);
        }

        void sendResponse() throws Exception {
            allowResponse.countDown();
            assertTrue("local HTTP response should complete",
                    responseFinished.await(5, TimeUnit.SECONDS));
            Throwable error = failure.get();
            if (error != null) throw new AssertionError("local HTTP endpoint failed", error);
        }

        @Override
        public void close() throws Exception {
            allowResponse.countDown();
            try { server.close(); } catch (Exception ignored) {}
            Socket socket = acceptedSocket;
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) {}
            }
            thread.join(2000L);
        }
    }

    private static WifiManager.WifiLock installServiceWifiLock(TrackingService service)
            throws Exception {
        WifiManager manager =
                (WifiManager) service.getSystemService(Context.WIFI_SERVICE);
        WifiManager.WifiLock lock = manager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TrackingServiceWifiLockIntegrationTest");
        lock.setReferenceCounted(false);
        field("wifiLock").set(service, lock);
        field("enableWifiLock").setBoolean(service, true);
        return lock;
    }

    private static void invokeReportWithUrl(TrackingService service, String url)
            throws Exception {
        field("lastReportTime").setLong(null, 0L);
        Method sendReport = TrackingService.class.getDeclaredMethod(
                "sendReport", boolean.class, boolean.class, String.class);
        sendReport.setAccessible(true);
        sendReport.invoke(service, false, true, url);
    }


    private static void invokeReportUsingConfiguredServer(TrackingService service, String url)
            throws Exception {
        service.getSharedPreferences("device_finder_prefs", Context.MODE_PRIVATE)
                .edit().putString("saved_server_url", url).commit();
        field("lastReportTime").setLong(null, 0L);
        Method sendReport = TrackingService.class.getDeclaredMethod(
                "sendReport", boolean.class, boolean.class);
        sendReport.setAccessible(true);
        sendReport.invoke(service, false, true);
    }

    private static void awaitReportFinished(TrackingService service) throws Exception {
        AtomicBoolean inFlight = (AtomicBoolean) field("reportInFlight").get(service);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (inFlight.get() && System.nanoTime() < deadline) {
            Thread.sleep(10L);
        }
        assertFalse("real report worker should leave the in-flight state", inFlight.get());
    }


    @Test
    public void realReportCompletionReleasesItsWifiLock() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try (LocalHttpEndpoint endpoint = new LocalHttpEndpoint(200, "{}")) {
            stopStartupWorker(service);
            WifiManager.WifiLock lock = installServiceWifiLock(service);
            invokeReportWithUrl(service, endpoint.url());

            endpoint.awaitRequest();
            assertTrue("real report worker must hold WifiLock during its HTTP request",
                    lock.isHeld());

            endpoint.sendResponse();
            awaitReportFinished(service);

            Field successKeyField = TrackingService.class.getDeclaredField(
                    "PREF_LAST_SUCCESS_REPORT_TIME");
            successKeyField.setAccessible(true);
            String successKey = (String) successKeyField.get(null);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            long successTime = 0L;
            while (successTime == 0L && System.nanoTime() < deadline) {
                successTime = service.getSharedPreferences(
                        "device_finder_prefs", Context.MODE_PRIVATE).getLong(successKey, 0L);
                if (successTime == 0L) Thread.sleep(10L);
            }

            assertTrue("HTTP 200 should complete the real report success path", successTime > 0L);
            assertFalse("completed report must release the WifiLock it acquired", lock.isHeld());
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void remoteWifiLockDisableDuringReportStillReleasesHeldLock() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try (LocalHttpEndpoint endpoint = new LocalHttpEndpoint(
                200, "{\"config\":{\"enable_wifi_lock\":false}}")) {
            stopStartupWorker(service);
            WifiManager.WifiLock lock = installServiceWifiLock(service);
            invokeReportUsingConfiguredServer(service, endpoint.url());

            endpoint.awaitRequest();
            assertTrue("report must hold WifiLock before receiving remote configuration",
                    lock.isHeld());
            assertTrue("WifiLock configuration should initially be enabled",
                    field("enableWifiLock").getBoolean(service));

            endpoint.sendResponse();
            awaitReportFinished(service);

            assertFalse("real report response should apply remote WifiLock disable",
                    field("enableWifiLock").getBoolean(service));
            assertFalse("disabling WifiLock remotely during a report must not leak its held lock",
                    lock.isHeld());
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void destroyingServiceDuringRealReportKeepsLockUntilWorkerFinishes()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        LocalHttpEndpoint endpoint = new LocalHttpEndpoint(500, "");
        WifiManager.WifiLock lock = null;
        boolean lockRetainedAtDestroy = false;
        try {
            stopStartupWorker(service);
            lock = installServiceWifiLock(service);
            invokeReportWithUrl(service, endpoint.url());

            endpoint.awaitRequest();
            assertTrue("real report worker must hold WifiLock before service destruction",
                    lock.isHeld());

            controller.destroy();
            assertTrue("service should enter destroyed state", field("serviceDestroyed").getBoolean(service));
            lockRetainedAtDestroy = lock.isHeld();

            endpoint.sendResponse();
            awaitReportFinished(service);
            assertFalse("real report worker should release its lock after its HTTP request finishes",
                    lock.isHeld());
        } finally {
            try { endpoint.close(); } finally {
                if (!field("serviceDestroyed").getBoolean(service)) controller.destroy();
            }
        }
        assertTrue("destroying the service must not release WifiLock while its real report worker is active",
                lockRetainedAtDestroy);
    }

    @Test
    public void queuedReportDoesNotRunAfterServiceDestroy() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        CountDownLatch workersEntered = new CountDownLatch(5);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        try {
            stopStartupWorker(service);
            ThreadPoolExecutor executor =
                    (ThreadPoolExecutor) field("reportExecutor").get(service);

            // Occupy all five report workers so sendReport is definitely queued.
            for (int i = 0; i < 5; i++) {
                executor.execute(() -> {
                    workersEntered.countDown();
                    try {
                        releaseWorkers.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertTrue("all report workers must be blocked before queuing the report",
                    workersEntered.await(2, TimeUnit.SECONDS));

            field("lastReportTime").setLong(null, 0L);
            AtomicBoolean inFlight = (AtomicBoolean) field("reportInFlight").get(service);
            java.util.concurrent.atomic.AtomicInteger reportCount =
                    (java.util.concurrent.atomic.AtomicInteger) field("reportCount").get(service);
            int countBefore = reportCount.get();

            Method sendReport = TrackingService.class.getDeclaredMethod(
                    "sendReport", boolean.class, boolean.class);
            sendReport.setAccessible(true);
            sendReport.invoke(service, false, true);
            assertTrue("report should be queued behind the five blocked workers", inFlight.get());

            controller.destroy();
            assertTrue("service must be marked destroyed before queued work is released",
                    field("serviceDestroyed").getBoolean(service));

            releaseWorkers.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (inFlight.get() && System.nanoTime() < deadline) {
                Thread.sleep(10L);
            }

            assertFalse("queued report must leave the in-flight gate after destroy", inFlight.get());
            assertTrue("queued report must not run its report completion path after destroy",
                    reportCount.get() == countBefore);
        } finally {
            releaseWorkers.countDown();
            if (!((ExecutorService) field("reportExecutor").get(service)).isTerminated()) {
                ((ExecutorService) field("reportExecutor").get(service)).shutdownNow();
            }
        }
    }

    @Test
    public void rejectedReportSubmissionClearsInFlightAndDoesNotAcquireWifiLock()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            stopStartupWorker(service);

            WifiManager manager =
                    (WifiManager) service.getSystemService(Context.WIFI_SERVICE);
            WifiManager.WifiLock lock = manager.createWifiLock(
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TrackingServiceWifiLockRejectedTest");
            lock.setReferenceCounted(false);
            field("wifiLock").set(service, lock);

            // Force the real sendReport path through RejectedExecutionException.
            // This exercises the production admission/rollback logic without a fake executor.
            ExecutorService executor = (ExecutorService) field("reportExecutor").get(service);
            executor.shutdown();
            field("lastReportTime").setLong(null, 0L);

            Method sendReport = TrackingService.class.getDeclaredMethod(
                    "sendReport", boolean.class, boolean.class);
            sendReport.setAccessible(true);
            sendReport.invoke(service, true, true);

            assertFalse("a rejected report must clear reportInFlight",
                    ((AtomicBoolean) field("reportInFlight").get(service)).get());
            assertFalse("a rejected report must not acquire the WifiLock", lock.isHeld());
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void alarmWhileReportIsInFlightDoesNotSubmitDuplicateReport()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try (LocalHttpEndpoint endpoint = new LocalHttpEndpoint(500, "")) {
            try {
                stopStartupWorker(service);
                WifiManager.WifiLock lock = installServiceWifiLock(service);
                invokeReportWithUrl(service, endpoint.url());
                endpoint.awaitRequest();

                assertTrue("real report must be active and hold WifiLock",
                        lock.isHeld());
                ThreadPoolExecutor executor =
                        (ThreadPoolExecutor) field("reportExecutor").get(service);
                long taskCountBefore = executor.getTaskCount();
                int queueSizeBefore = executor.getQueue().size();
                int reportCountBefore =
                        ((java.util.concurrent.atomic.AtomicInteger)
                                field("reportCount").get(service)).get();

                resetAlarmTriggerThrottle();
                field("lastReportTime").setLong(null, 0L);
                Intent alarm = new Intent(service, TrackingService.class);
                alarm.setAction("ACTION_ALARM_TRIGGER");
                service.onStartCommand(alarm, 0, 1);

                assertTrue("the original real report must remain marked in flight",
                        ((AtomicBoolean) field("reportInFlight").get(service)).get());
                assertTrue("alarm must not submit a duplicate report task",
                        executor.getTaskCount() == taskCountBefore);
                assertTrue("alarm must not add a duplicate queued task",
                        executor.getQueue().size() == queueSizeBefore);
                assertTrue("alarm must not complete an additional report",
                        ((java.util.concurrent.atomic.AtomicInteger)
                                field("reportCount").get(service)).get() == reportCountBefore);

                endpoint.sendResponse();
                awaitReportFinished(service);
                assertFalse("real report should release WifiLock after completion",
                        lock.isHeld());
            } finally {
                controller.destroy();
            }
        }
    }

    @Test
    public void delayedAlarmCleanupDoesNotReleaseLockWhenReportIsAlreadyInFlight()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try (LocalHttpEndpoint endpoint = new LocalHttpEndpoint(500, "")) {
            try {
                stopStartupWorker(service);
                WifiManager.WifiLock lock = installServiceWifiLock(service);
                invokeReportWithUrl(service, endpoint.url());

                endpoint.awaitRequest();
                assertTrue("real report worker must hold WifiLock during its HTTP request",
                        lock.isHeld());

                resetAlarmTriggerThrottle();
                field("lastReportTime").setLong(null, 0L);
                Intent alarm = new Intent(service, TrackingService.class);
                alarm.setAction("ACTION_ALARM_TRIGGER");
                service.onStartCommand(alarm, 0, 1);

                assertTrue("alarm must not clear the active report admission state",
                        ((AtomicBoolean) field("reportInFlight").get(service)).get());
                ShadowLooper shadowMainLooper =
                        org.robolectric.Shadows.shadowOf(Looper.getMainLooper());
                shadowMainLooper.idleFor(15, TimeUnit.SECONDS);

                assertTrue("delayed alarm cleanup must not release the lock used by a real report",
                        lock.isHeld());

                endpoint.sendResponse();
                awaitReportFinished(service);
                assertFalse("the real report worker must release its lock after completion",
                        lock.isHeld());
            } finally {
                controller.destroy();
            }
        }
    }

    @Test
    public void staleAlarmCleanupMustNotReleaseLockForSubsequentReport()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try (LocalHttpEndpoint firstEndpoint = new LocalHttpEndpoint(500, "");
             LocalHttpEndpoint secondEndpoint = new LocalHttpEndpoint(500, "")) {
            try {
                stopStartupWorker(service);
                WifiManager.WifiLock lock = installServiceWifiLock(service);
                invokeReportWithUrl(service, firstEndpoint.url());

                firstEndpoint.awaitRequest();
                assertTrue("first real report must hold WifiLock",
                        lock.isHeld());

                resetAlarmTriggerThrottle();
                field("lastReportTime").setLong(null, 0L);
                Intent alarm = new Intent(service, TrackingService.class);
                alarm.setAction("ACTION_ALARM_TRIGGER");
                service.onStartCommand(alarm, 0, 1);

                firstEndpoint.sendResponse();
                awaitReportFinished(service);

                invokeReportWithUrl(service, secondEndpoint.url());
                secondEndpoint.awaitRequest();
                assertTrue("subsequent real report must acquire the shared WifiLock",
                        lock.isHeld());

                ShadowLooper shadowMainLooper =
                        org.robolectric.Shadows.shadowOf(Looper.getMainLooper());
                shadowMainLooper.idleFor(15, TimeUnit.SECONDS);

                assertTrue("stale cleanup from the first alarm must not release the "
                                + "WifiLock held by the subsequent real report",
                        lock.isHeld());

                secondEndpoint.sendResponse();
                awaitReportFinished(service);
                assertFalse("second real report must release WifiLock after completion",
                        lock.isHeld());
            } finally {
                controller.destroy();
            }
        }
    }

    @Test
    public void serviceDestroyDoesNotReleaseLockWhileReportIsInFlight() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        InFlightWorker worker = null;
        try {
            stopStartupWorker(service);
            worker = startInFlightWorker(service);

            controller.destroy();

            assertTrue("Service destroy must not release a WifiLock still used by an in-flight report",
                    worker.lock.isHeld());
            assertTrue("the simulated report worker must still be blocked at assertion time",
                    worker.finished.getCount() == 1);
        } finally {
            if (worker != null) worker.finish();
        }
    }
    private static PowerManager.WakeLock installServiceWakeLock(TrackingService service)
            throws Exception {
        PowerManager manager =
                (PowerManager) service.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock lock = manager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "TrackingServiceWakeLockTest");
        lock.setReferenceCounted(false);
        field("wakeLock").set(service, lock);
        return lock;
    }

    private static void awaitReportGateClear(TrackingService service, long timeoutSeconds)
            throws Exception {
        AtomicBoolean inFlight = (AtomicBoolean) field("reportInFlight").get(service);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (inFlight.get() && System.nanoTime() < deadline) Thread.sleep(10L);
        assertFalse("report task must clear its in-flight gate", inFlight.get());
    }

    @Test
    public void destroyingServiceDuringRealReportKeepsWakeLockUntilWorkerFinishes()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        LocalHttpEndpoint endpoint = new LocalHttpEndpoint(500, "");
        PowerManager.WakeLock lock = null;
        boolean wakeLockRetainedAtDestroy = false;
        try {
            stopStartupWorker(service);
            lock = installServiceWakeLock(service);
            invokeReportWithUrl(service, endpoint.url());

            endpoint.awaitRequest();
            assertTrue("real report worker must hold WakeLock before service destruction",
                    lock.isHeld());

            controller.destroy();
            assertTrue("service should enter destroyed state",
                    field("serviceDestroyed").getBoolean(service));
            wakeLockRetainedAtDestroy = lock.isHeld();

            endpoint.sendResponse();
            awaitReportFinished(service);
            assertFalse("real report worker should release WakeLock after its HTTP request finishes",
                    lock.isHeld());
        } finally {
            try {
                endpoint.close();
            } finally {
                if (!field("serviceDestroyed").getBoolean(service)) controller.destroy();
            }
        }
        assertTrue("destroying Service must not release WakeLock while its real report worker is active",
                wakeLockRetainedAtDestroy);
    }

    @Test
    public void queuedReportDoesNotAcquireWakeLockOrRunAfterServiceDestroy()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        LocalHttpEndpoint endpoint = new LocalHttpEndpoint(500, "");
        CountDownLatch workersEntered = new CountDownLatch(5);
        CountDownLatch releaseWorkers = new CountDownLatch(1);
        PowerManager.WakeLock lock = null;
        ThreadPoolExecutor executor = null;
        boolean wakeLockReacquiredAfterDestroy = false;
        boolean requestStartedAfterDestroy = false;
        try {
            stopStartupWorker(service);
            lock = installServiceWakeLock(service);
            executor = (ThreadPoolExecutor) field("reportExecutor").get(service);

            for (int i = 0; i < 5; i++) {
                executor.execute(() -> {
                    workersEntered.countDown();
                    try {
                        releaseWorkers.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            assertTrue("all report workers must be occupied before queuing report",
                    workersEntered.await(2, TimeUnit.SECONDS));

            invokeReportWithUrl(service, endpoint.url());
            assertTrue("report must be queued behind the blocked workers",
                    executor.getQueue().size() >= 1);

            controller.destroy();
            assertTrue("service must be marked destroyed before queued work is released",
                    field("serviceDestroyed").getBoolean(service));
            assertFalse("queued report must not have acquired WakeLock before it starts",
                    lock.isHeld());

            releaseWorkers.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < deadline) {
                if (lock.isHeld() || endpoint.acceptedSocket != null) break;
                if (!((AtomicBoolean) field("reportInFlight").get(service)).get()) break;
                Thread.sleep(10L);
            }
            wakeLockReacquiredAfterDestroy = lock.isHeld();
            requestStartedAfterDestroy = endpoint.acceptedSocket != null;
        } finally {
            releaseWorkers.countDown();
            try {
                endpoint.close();
            } finally {
                if (!field("serviceDestroyed").getBoolean(service)) controller.destroy();
                if (executor != null) executor.awaitTermination(3, TimeUnit.SECONDS);
            }
        }
        assertFalse("queued report must not reacquire WakeLock after Service destruction",
                wakeLockReacquiredAfterDestroy);
        assertFalse("queued report must not start HTTP work after Service destruction",
                requestStartedAfterDestroy);
        assertFalse("queued report must clear its in-flight gate after Service destruction",
                ((AtomicBoolean) field("reportInFlight").get(service)).get());
    }

}
