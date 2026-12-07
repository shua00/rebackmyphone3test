package com.example.devicefinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.net.ConnectivityManager;
import android.net.NetworkRequest;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowConnectivityManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

/**
 * Injects failures at ConnectivityManager's actual registration entry points.
 * This verifies application rollback behavior, not Android framework/OEM failure behavior.
 */
@RunWith(RobolectricTestRunner.class)
public class TrackingServiceNetworkCallbackRegistrationRollbackTest {

    @Implements(ConnectivityManager.class)
    public static class FailingConnectivityManagerShadow extends ShadowConnectivityManager {
        static final int FAIL_NONE = 0;
        static final int FAIL_DEFAULT = 1;
        static final int FAIL_WIFI = 2;
        static int failure = FAIL_NONE;
        static int requestRegistrationCount = 0;
        static boolean failUnregister = false;
        static int failUnregisterAttempts = 0;
        static final Set<ConnectivityManager.NetworkCallback> callbacks = new HashSet<>();

        @Implementation(minSdk = 21)
        protected void registerNetworkCallback(
                NetworkRequest request, ConnectivityManager.NetworkCallback callback) {
            requestRegistrationCount++;
            int apiLevel = RuntimeEnvironment.getApiLevel();
            if (failure == FAIL_WIFI && (apiLevel >= 24 || requestRegistrationCount == 2)) {
                throw new SecurityException("injected Wi-Fi callback registration failure");
            }
            if (failure == FAIL_DEFAULT && apiLevel == 23 && requestRegistrationCount == 1) {
                throw new SecurityException("injected default request registration failure");
            }
            callbacks.add(callback);
        }

        @Implementation(minSdk = 24)
        protected void registerDefaultNetworkCallback(
                ConnectivityManager.NetworkCallback callback) {
            if (failure == FAIL_DEFAULT) {
                throw new SecurityException("injected default callback registration failure");
            }
            callbacks.add(callback);
        }

        @Implementation(minSdk = 21)
        protected void unregisterNetworkCallback(ConnectivityManager.NetworkCallback callback) {
            if (failUnregister || failUnregisterAttempts > 0) {
                if (failUnregisterAttempts > 0) failUnregisterAttempts--;
                throw new SecurityException("injected callback unregister failure");
            }
            callbacks.remove(callback);
        }
    }

    @After
    public void resetFailureInjection() {
        FailingConnectivityManagerShadow.failure = FailingConnectivityManagerShadow.FAIL_NONE;
        FailingConnectivityManagerShadow.callbacks.clear();
        FailingConnectivityManagerShadow.requestRegistrationCount = 0;
        FailingConnectivityManagerShadow.failUnregister = false;
        FailingConnectivityManagerShadow.failUnregisterAttempts = 0;
        TrackingService.NetworkCallbackCleanupOwner.resetForTest();
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = TrackingService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void disableStartupForDirectRegistrationTest(TrackingService service) throws Exception {
        Field destroyed = TrackingService.class.getDeclaredField("serviceDestroyed");
        destroyed.setAccessible(true);
        destroyed.setBoolean(service, true);
        Thread startup = (Thread) field(service, "startupThread");
        if (startup != null) {
            startup.interrupt();
            startup.join(5000L);
            if (startup.isAlive())
                throw new AssertionError("startup worker did not stop before direct registration test");
        }
    }

    private void assertRegistrationFailureRollsBack(int failure) throws Exception {
        // Let onCreate's asynchronous startup worker run without consuming the injected
        // failure. Stop and join it first, then clear any observer pair it may have created.
        TrackingService.NetworkCallbackCleanupOwner.resetForTest();
        FailingConnectivityManagerShadow.failure = FailingConnectivityManagerShadow.FAIL_NONE;
        FailingConnectivityManagerShadow.requestRegistrationCount = 0;
        FailingConnectivityManagerShadow.callbacks.clear();
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        disableStartupForDirectRegistrationTest(service);
        ConnectivityManager cm = service.getSystemService(ConnectivityManager.class);
        try {
            Method cleanup = TrackingService.class.getDeclaredMethod(
                    "cleanupNetworkCallbacks", ConnectivityManager.class);
            cleanup.setAccessible(true);
            cleanup.invoke(service, cm);
            assertEquals("startup observer pair must be drained before failure injection", 0,
                    FailingConnectivityManagerShadow.callbacks.size());
            FailingConnectivityManagerShadow.requestRegistrationCount = 0;
            FailingConnectivityManagerShadow.failure = failure;

            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);

            assertNull("default observer field must be cleared after pair registration failure",
                    field(service, "networkCallback"));
            assertNull("Wi-Fi observer field must be cleared after pair registration failure",
                    field(service, "wifiLanNetworkCallback"));
            assertEquals("no callback registration may survive pair rollback", 0,
                    FailingConnectivityManagerShadow.callbacks.size());
        } finally {
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 23, shadows = FailingConnectivityManagerShadow.class)
    public void api23DefaultRequestRegistrationFailureLeavesNoObserver() throws Exception {
        assertRegistrationFailureRollsBack(FailingConnectivityManagerShadow.FAIL_DEFAULT);
    }

    @Test
    @Config(sdk = 23, shadows = FailingConnectivityManagerShadow.class)
    public void api23WifiRegistrationFailureUnregistersDefaultObserver() throws Exception {
        assertRegistrationFailureRollsBack(FailingConnectivityManagerShadow.FAIL_WIFI);
    }

    @Test
    @Config(sdk = 24, shadows = FailingConnectivityManagerShadow.class)
    public void api24DefaultCallbackRegistrationFailureLeavesNoObserver() throws Exception {
        assertRegistrationFailureRollsBack(FailingConnectivityManagerShadow.FAIL_DEFAULT);
    }

    @Test
    @Config(sdk = 24, shadows = FailingConnectivityManagerShadow.class)
    public void api24WifiRegistrationFailureUnregistersDefaultObserver() throws Exception {
        assertRegistrationFailureRollsBack(FailingConnectivityManagerShadow.FAIL_WIFI);
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void api25DefaultRegistrationFailureLeavesNoObserver() throws Exception {
        assertRegistrationFailureRollsBack(FailingConnectivityManagerShadow.FAIL_DEFAULT);
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void api25WifiRegistrationFailureUnregistersDefaultObserver() throws Exception {
        assertRegistrationFailureRollsBack(FailingConnectivityManagerShadow.FAIL_WIFI);
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void api25UnregisterFailureRetainsHandleAndBlocksDuplicateRegistration() throws Exception {
        FailingConnectivityManagerShadow.failure = FailingConnectivityManagerShadow.FAIL_WIFI;
        FailingConnectivityManagerShadow.failUnregister = true;
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        disableStartupForDirectRegistrationTest(service);
        try {
            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);

            ConnectivityManager.NetworkCallback retained =
                    (ConnectivityManager.NetworkCallback) field(service, "networkCallback");
            assertNotNull("failed unregister must retain the only default observer handle", retained);
            assertNotNull("uncertain Wi-Fi unregister outcome must also retain its handle",
                    field(service, "wifiLanNetworkCallback"));
            assertEquals("failed unregister leaves one callback registered in system-side model", 1,
                    FailingConnectivityManagerShadow.callbacks.size());

            FailingConnectivityManagerShadow.failure = FailingConnectivityManagerShadow.FAIL_NONE;
            register.invoke(service);
            assertSame("cleanup failure must preserve the original handle", retained,
                    field(service, "networkCallback"));
            assertEquals("new registration must be blocked while stale callback cleanup fails", 1,
                    FailingConnectivityManagerShadow.callbacks.size());
            assertEquals("no second Wi-Fi registration attempt is allowed", 1,
                    FailingConnectivityManagerShadow.requestRegistrationCount);
        } finally {
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void api25RetryCleansRetainedCallbackBeforeRegisteringFreshPair() throws Exception {
        FailingConnectivityManagerShadow.failure = FailingConnectivityManagerShadow.FAIL_WIFI;
        FailingConnectivityManagerShadow.failUnregisterAttempts = 1;
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);

            ConnectivityManager.NetworkCallback stale =
                    (ConnectivityManager.NetworkCallback) field(service, "networkCallback");
            assertNotNull("first unregister failure must preserve the stale callback handle", stale);
            assertEquals("one framework callback remains after injected first unregister failure", 1,
                    FailingConnectivityManagerShadow.callbacks.size());

            FailingConnectivityManagerShadow.failure = FailingConnectivityManagerShadow.FAIL_NONE;
            register.invoke(service);

            ConnectivityManager.NetworkCallback freshDefault =
                    (ConnectivityManager.NetworkCallback) field(service, "networkCallback");
            assertNotNull(freshDefault);
            assertNotSame("retry must replace the stale callback only after successful cleanup",
                    stale, freshDefault);
            assertEquals("retry leaves exactly one complete pair registered", 2,
                    FailingConnectivityManagerShadow.callbacks.size());
            assertTrue(FailingConnectivityManagerShadow.callbacks.contains(freshDefault));
            assertTrue(FailingConnectivityManagerShadow.callbacks.contains(
                    (ConnectivityManager.NetworkCallback) field(service, "wifiLanNetworkCallback")));
            assertEquals("stale callback must not remain registered", false,
                    FailingConnectivityManagerShadow.callbacks.contains(stale));
        } finally {
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void api25DestroyRetainsHandlesWhenFrameworkUnregisterFails() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);
            ConnectivityManager.NetworkCallback defaultCallback =
                    (ConnectivityManager.NetworkCallback) field(service, "networkCallback");
            ConnectivityManager.NetworkCallback wifiCallback =
                    (ConnectivityManager.NetworkCallback) field(service, "wifiLanNetworkCallback");
            assertEquals(2, FailingConnectivityManagerShadow.callbacks.size());

            FailingConnectivityManagerShadow.failUnregister = true;
            controller.destroy();

            assertNull("destroy transfers the default callback handle out of the Service",
                    field(service, "networkCallback"));
            assertNull("destroy transfers the Wi-Fi callback handle out of the Service",
                    field(service, "wifiLanNetworkCallback"));
            assertEquals("process owner retains both uncertain callback handles", 2,
                    TrackingService.NetworkCallbackCleanupOwner.pendingCountForTest());
            assertEquals("persistent framework failure leaves both callbacks in the shadow model", 2,
                    FailingConnectivityManagerShadow.callbacks.size());
            assertTrue(defaultCallback.getClass().getName().contains("DefaultNetworkCallback"));
            assertTrue(wifiCallback.getClass().getName().contains("WifiLanNetworkCallback"));
        } finally {
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void api25NewServiceRetriesProcessOwnedCallbackBeforeRegistering() throws Exception {
        ServiceController<TrackingService> firstController =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService firstService = firstController.get();
        disableStartupForDirectRegistrationTest(firstService);
        Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
        register.setAccessible(true);
        register.invoke(firstService);
        ConnectivityManager.NetworkCallback staleDefault =
                (ConnectivityManager.NetworkCallback) field(firstService, "networkCallback");

        FailingConnectivityManagerShadow.failUnregisterAttempts = 1;
        firstController.destroy();
        assertEquals("one failed callback is transferred to process owner", 1,
                TrackingService.NetworkCallbackCleanupOwner.pendingCountForTest());
        assertNull(field(firstService, "networkCallback"));
        assertTrue(FailingConnectivityManagerShadow.callbacks.contains(staleDefault));

        ServiceController<TrackingService> nextController =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService nextService = nextController.get();
        disableStartupForDirectRegistrationTest(nextService);
        try {
            register.invoke(nextService);
            assertEquals("new Service must clean process-owned callback before registering pair", 0,
                    TrackingService.NetworkCallbackCleanupOwner.pendingCountForTest());
            assertEquals("only the new default and Wi-Fi observers remain registered", 2,
                    FailingConnectivityManagerShadow.callbacks.size());
            assertTrue("stale Wi-Fi observer must be removed before replacement",
                    !FailingConnectivityManagerShadow.callbacks.contains(staleDefault));
            assertNotNull(field(nextService, "networkCallback"));
            assertNotNull(field(nextService, "wifiLanNetworkCallback"));
        } finally {
            nextController.destroy();
        }
    }

    @Test
    @Config(sdk = 25, shadows = FailingConnectivityManagerShadow.class)
    public void processOwnedCallbacksAreStaticAndDoNotCaptureServiceStrongly() throws Exception {
        Class<?> defaultCallback = Class.forName(
                "com.example.devicefinder.TrackingService$DefaultNetworkCallback");
        Class<?> wifiCallback = Class.forName(
                "com.example.devicefinder.TrackingService$WifiLanNetworkCallback");
        assertTrue(java.lang.reflect.Modifier.isStatic(defaultCallback.getModifiers()));
        assertTrue(java.lang.reflect.Modifier.isStatic(wifiCallback.getModifiers()));
        assertEquals("default callback stores only a weak Service reference",
                java.lang.ref.WeakReference.class,
                defaultCallback.getDeclaredField("serviceRef").getType());
        assertEquals("Wi-Fi callback stores only a weak Service reference",
                java.lang.ref.WeakReference.class,
                wifiCallback.getDeclaredField("serviceRef").getType());
        Class<?> owner = Class.forName(
                "com.example.devicefinder.TrackingService$NetworkCallbackCleanupOwner");
        assertTrue("cleanup owner must be process-scoped",
                java.lang.reflect.Modifier.isStatic(owner.getModifiers()));
        assertEquals("cleanup retries use the existing main Looper Handler, not a new thread",
                android.os.Handler.class, owner.getDeclaredField("HANDLER").getType());
        java.lang.reflect.Field retryField = owner.getDeclaredField("RETRY_DELAYS_MS");
        retryField.setAccessible(true);
        long[] retryDelays = (long[]) retryField.get(null);
        assertEquals(5, retryDelays.length);
        assertEquals(1000L, retryDelays[0]);
        assertEquals(600000L, retryDelays[4]);
    }

}
