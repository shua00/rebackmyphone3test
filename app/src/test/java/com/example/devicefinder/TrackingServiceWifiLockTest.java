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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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

    private static WifiManager.WifiLock installHeldWifiLock(TrackingService service)
            throws Exception {
        WifiManager manager =
                (WifiManager) service.getSystemService(Context.WIFI_SERVICE);
        WifiManager.WifiLock lock = manager.createWifiLock(
                WifiManager.WIFI_MODE_FULL_HIGH_PERF, "TrackingServiceWifiLockTest");
        lock.setReferenceCounted(false);
        lock.acquire();
        field("wifiLock").set(service, lock);
        ((AtomicBoolean) field("reportInFlight").get(service)).set(true);
        return lock;
    }

    @Test
    public void delayedAlarmCleanupDoesNotReleaseLockWhenReportIsAlreadyInFlight()
            throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            stopStartupWorker(service);
            WifiManager.WifiLock lock = installHeldWifiLock(service);

            Intent alarm = new Intent(service, TrackingService.class);
            alarm.setAction("ACTION_ALARM_TRIGGER");
            service.onStartCommand(alarm, 0, 1);

            ShadowLooper shadowMainLooper = org.robolectric.Shadows.shadowOf(Looper.getMainLooper());
            shadowMainLooper.idleFor(15, TimeUnit.SECONDS);

            assertTrue("the delayed alarm cleanup must not release a lock owned by an in-flight report",
                    lock.isHeld());
        } finally {
            controller.destroy();
        }
    }

    @Test
    public void serviceDestroyDoesNotReleaseLockWhileReportIsInFlight() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        stopStartupWorker(service);
        WifiManager.WifiLock lock = installHeldWifiLock(service);

        controller.destroy();

        assertTrue("Service destroy must not release a WifiLock still used by an in-flight report",
                lock.isHeld());
        // Test cleanup only; production lifecycle behavior is the assertion above.
        if (lock.isHeld()) lock.release();
    }
}
