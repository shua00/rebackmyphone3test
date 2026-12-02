package com.example.devicefinder;

import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Looper;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@org.robolectric.annotation.Config(sdk = 34)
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
        InFlightWorker worker = null;
        try {
            stopStartupWorker(service);
            worker = startInFlightWorker(service);
            resetAlarmTriggerThrottle();

            ThreadPoolExecutor executor =
                    (ThreadPoolExecutor) field("reportExecutor").get(service);
            long taskCountBefore = executor.getTaskCount();
            int queueSizeBefore = executor.getQueue().size();
            int reportCountBefore =
                    ((java.util.concurrent.atomic.AtomicInteger)
                            field("reportCount").get(service)).get();

            Intent alarm = new Intent(service, TrackingService.class);
            alarm.setAction("ACTION_ALARM_TRIGGER");
            service.onStartCommand(alarm, 0, 1);

            assertTrue("the original report must remain marked in flight",
                    ((AtomicBoolean) field("reportInFlight").get(service)).get());
            assertTrue("an alarm during an in-flight report must not submit another task",
                    executor.getTaskCount() == taskCountBefore);
            assertTrue("an alarm during an in-flight report must not add a queued task",
                    executor.getQueue().size() == queueSizeBefore);
            assertTrue("an alarm during an in-flight report must not complete another report",
                    ((java.util.concurrent.atomic.AtomicInteger)
                            field("reportCount").get(service)).get() == reportCountBefore);
            assertTrue("the original report worker must still be active",
                    worker.finished.getCount() == 1);
        } finally {
            if (worker != null) worker.finish();
            controller.destroy();
        }
    }

    @Test
    public void delayedAlarmCleanupDoesNotReleaseLockWhenReportIsAlreadyInFlight()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        InFlightWorker worker = null;
        try {
            stopStartupWorker(service);
            worker = startInFlightWorker(service);

            resetAlarmTriggerThrottle();
            Intent alarm = new Intent(service, TrackingService.class);
            alarm.setAction("ACTION_ALARM_TRIGGER");
            service.onStartCommand(alarm, 0, 1);

            ShadowLooper shadowMainLooper = org.robolectric.Shadows.shadowOf(Looper.getMainLooper());
            shadowMainLooper.idleFor(15, TimeUnit.SECONDS);

            assertTrue("the delayed alarm cleanup must not release a lock owned by an in-flight report",
                    worker.lock.isHeld());
            assertTrue("the simulated report worker must still be blocked at assertion time",
                    worker.finished.getCount() == 1);
        } finally {
            if (worker != null) worker.finish();
            controller.destroy();
        }
    }

    @Test
    public void staleAlarmCleanupMustNotReleaseLockForSubsequentReport()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        InFlightWorker firstReport = null;
        InFlightWorker secondReport = null;
        try {
            stopStartupWorker(service);
            firstReport = startInFlightWorker(service);

            resetAlarmTriggerThrottle();
            Intent alarm = new Intent(service, TrackingService.class);
            alarm.setAction("ACTION_ALARM_TRIGGER");
            service.onStartCommand(alarm, 0, 1);

            WifiManager.WifiLock sharedLock = firstReport.lock;
            firstReport.finish();
            firstReport = null;

            secondReport = startInFlightWorker(service, sharedLock);
            ShadowLooper shadowMainLooper =
                    org.robolectric.Shadows.shadowOf(Looper.getMainLooper());
            shadowMainLooper.idleFor(15, TimeUnit.SECONDS);

            assertTrue("a delayed cleanup from the previous alarm must not release "
                            + "the WifiLock acquired by a subsequent report",
                    sharedLock.isHeld());
            assertTrue("the subsequent report must still be blocked at assertion time",
                    secondReport.finished.getCount() == 1);
        } finally {
            if (firstReport != null) firstReport.finish();
            if (secondReport != null) secondReport.finish();
            controller.destroy();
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
}
