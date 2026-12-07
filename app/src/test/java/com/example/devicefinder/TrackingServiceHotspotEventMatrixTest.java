package com.example.devicefinder;

import static org.junit.Assert.*;

import android.content.BroadcastReceiver;
import android.content.Intent;
import android.net.ConnectivityManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Exercises the app-owned hotspot receiver and event coalescing seam.
 * Direct onReceive invocation verifies application behavior only; it does not prove
 * Android/OEM firmware actually emits either hidden/best-effort broadcast.
 */
@RunWith(RobolectricTestRunner.class)
public class TrackingServiceHotspotEventMatrixTest {

    private static Object field(Object target, String name) throws Exception {
        Field field = TrackingService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void waitForStartupToStop(TrackingService service) throws Exception {
        Thread startup = (Thread) field(service, "startupThread");
        if (startup != null) {
            startup.interrupt();
            startup.join(1500L);
        }
    }

    private void assertHotspotEventsCoalesce(int sdk) throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        CountDownLatch blockerEntered = new CountDownLatch(1);
        CountDownLatch releaseBlocker = new CountDownLatch(1);
        try {
            waitForStartupToStop(service);
            Method register = TrackingService.class.getDeclaredMethod("registerLanHotspotStateReceiver");
            register.setAccessible(true);
            register.invoke(service);

            BroadcastReceiver receiver =
                    (BroadcastReceiver) field(service, "lanHotspotStateReceiver");
            assertNotNull("hotspot/tether receiver should be owned after registration", receiver);

            ThreadPoolExecutor executor =
                    (ThreadPoolExecutor) field(service, "maintenanceExecutor");
            executor.execute(() -> {
                blockerEntered.countDown();
                try {
                    releaseBlocker.await();
                } catch (InterruptedException expectedOnDestroy) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue("maintenance worker should be held at deterministic barrier",
                    blockerEntered.await(2, TimeUnit.SECONDS));

            receiver.onReceive(service,
                    new Intent("android.net.wifi.WIFI_AP_STATE_CHANGED"));
            receiver.onReceive(service,
                    new Intent("android.net.conn.TETHER_STATE_CHANGED"));
            receiver.onReceive(service,
                    new Intent("android.net.wifi.WIFI_AP_STATE_CHANGED"));

            @SuppressWarnings("unchecked")
            java.util.concurrent.ConcurrentHashMap<String, AtomicInteger> states =
                    (java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>)
                            field(service, "coalescedMaintenanceStates");
            AtomicInteger state = states.get("hotspot-path-refresh");
            assertNotNull("hotspot refresh must use the shared coalescing lane", state);
            assertEquals("a burst collapses to one queued pass plus at most one fresh-snapshot rerun",
                    2, state.get());
            assertEquals("only one coalesced worker is queued behind the blocked maintenance worker",
                    1, executor.getQueue().size());

            controller.destroy();
            receiver.onReceive(service,
                    new Intent("android.net.conn.TETHER_STATE_CHANGED"));
            assertEquals("events delivered after Service destruction must not enqueue work",
                    0, executor.getQueue().size());
        } finally {
            releaseBlocker.countDown();
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 23)
    public void api23HotspotAndTetherBurstsAreCoalescedAndIgnoredAfterDestroy() throws Exception {
        assertHotspotEventsCoalesce(23);
    }

    @Test
    @Config(sdk = 25)
    public void api25HotspotAndTetherBurstsAreCoalescedAndIgnoredAfterDestroy() throws Exception {
        assertHotspotEventsCoalesce(25);
    }

    @Test
    @Config(sdk = 33)
    public void api33NonExportedReceiverRegistrationPathAcceptsAppSideEvents() throws Exception {
        assertHotspotEventsCoalesce(33);
    }
}
