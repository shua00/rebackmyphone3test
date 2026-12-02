package com.example.devicefinder;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import android.location.LocationListener;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import java.net.DatagramSocket;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceLifecycleTest {
    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static boolean booleanField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getBoolean(target);
    }


    private static void invokePrivate(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        method.invoke(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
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
    public void destroyClearsOneShotLocationListenerAndTimeoutOwnership() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        LocationListener listener = new LocationListener() {
            @Override public void onLocationChanged(android.location.Location location) {}
            @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {}
        };
        setField(service, "singleLocationListener", listener);
        setField(service, "singleLocationTimeoutHandler", new Handler(Looper.getMainLooper()));
        setField(service, "singleLocationTimeoutRunnable", (Runnable) () -> {});

        controller.destroy();

        assertNull("one-shot listener reference must be revoked",
                field(service, "singleLocationListener"));
        assertNull("one-shot timeout handler reference must be revoked",
                field(service, "singleLocationTimeoutHandler"));
        assertNull("one-shot timeout callback reference must be revoked",
                field(service, "singleLocationTimeoutRunnable"));
        assertNull("battery receiver reference must be revoked",
                field(service, "batteryMonitor"));
        assertNull("default network callback reference must be revoked",
                field(service, "networkCallback"));
        assertNull("Wi-Fi network callback reference must be revoked",
                field(service, "wifiLanNetworkCallback"));
    }

    @Test
    public void destroyWaitsForAnInFlightRegistrationCriticalSection() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        Object registrationLock = field(service, "registrationLock");
        CountDownLatch registrationEntered = new CountDownLatch(1);
        CountDownLatch allowRegistrationToFinish = new CountDownLatch(1);
        CountDownLatch destroyFinished = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();

        Thread registration = new Thread(() -> {
            synchronized (registrationLock) {
                registrationEntered.countDown();
                try {
                    if (!allowRegistrationToFinish.await(5, TimeUnit.SECONDS)) {
                        failure.set(new AssertionError("registration release timed out"));
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    failure.set(e);
                }
            }
        }, "test-registration-critical-section");
        registration.start();
        assertTrue("registration critical section must be entered",
                registrationEntered.await(5, TimeUnit.SECONDS));

        Thread destroy = new Thread(() -> {
            try {
                controller.destroy();
            } catch (Throwable t) {
                failure.set(t);
            } finally {
                destroyFinished.countDown();
            }
        }, "test-service-destroy");
        destroy.start();

        assertFalse("destroy must wait while registration owns the lifecycle lock",
                destroyFinished.await(100, TimeUnit.MILLISECONDS));
        allowRegistrationToFinish.countDown();
        assertTrue("destroy must finish after registration releases the lock",
                destroyFinished.await(5, TimeUnit.SECONDS));
        registration.join(5000);
        destroy.join(5000);

        if (failure.get() != null) throw new AssertionError("lifecycle race test failed", failure.get());
        assertTrue(booleanField(service, "serviceDestroyed"));
    }

    @Test
    public void registrationEntryPointsCannotRegisterAfterDestroy() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        controller.destroy();

        invokePrivate(service, "registerBatteryMonitor");
        invokePrivate(service, "registerNetworkCallback");
        invokePrivate(service, "startLocationUpdates");
        invokePrivate(service, "requestSingleLocationAndReport");

        assertTrue(booleanField(service, "serviceDestroyed"));
        assertNull(field(service, "batteryMonitor"));
        assertNull(field(service, "networkCallback"));
        assertNull(field(service, "wifiLanNetworkCallback"));
        assertNull(field(service, "singleLocationListener"));
        assertNull(field(service, "singleLocationTimeoutHandler"));
        assertNull(field(service, "singleLocationTimeoutRunnable"));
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
}
