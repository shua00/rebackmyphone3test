package com.example.devicefinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.net.ConnectivityManager;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

// Assertions observe the registrar's system-side callback set, not Java fields alone.
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceNetworkCallbackRegistrationRaceTest {

    private static final class RecordingRegistrar
            implements TrackingService.NetworkCallbackRegistrar {
        final Set<ConnectivityManager.NetworkCallback> registered =
                Collections.newSetFromMap(new IdentityHashMap<>());
        final CountDownLatch registrationAttempts;
        final CountDownLatch registrationFinished;
        final CountDownLatch destroyAttempted = new CountDownLatch(1);
        final CountDownLatch firstDefaultEntered = new CountDownLatch(1);
        final CountDownLatch allowFirstDefault = new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicInteger defaultAttempts =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger wifiAttempts =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger unregisterAttempts =
                new java.util.concurrent.atomic.AtomicInteger();
        volatile int failUnregisterAt;

        RecordingRegistrar() {
            this(2);
        }

        RecordingRegistrar(int expectedRegistrationCalls) {
            registrationAttempts = new CountDownLatch(expectedRegistrationCalls);
            registrationFinished = new CountDownLatch(expectedRegistrationCalls);
        }

        @Override public void onRegistrationAttempt() {
            registrationAttempts.countDown();
        }

        @Override public void onRegistrationFinished() {
            registrationFinished.countDown();
        }

        @Override public void onDestroyAttempt() {
            destroyAttempted.countDown();
        }

        @Override public void registerDefault(ConnectivityManager manager,
                ConnectivityManager.NetworkCallback callback,
                android.net.NetworkRequest legacyFallbackRequest) {
            int attempt = defaultAttempts.incrementAndGet();
            if (attempt == 1) {
                firstDefaultEntered.countDown();
                awaitRelease();
            }
            synchronized (registered) {
                registered.add(callback);
            }
        }

        @Override public void register(ConnectivityManager manager,
                android.net.NetworkRequest request,
                ConnectivityManager.NetworkCallback callback) {
            wifiAttempts.incrementAndGet();
            synchronized (registered) {
                registered.add(callback);
            }
        }

        @Override public void unregister(ConnectivityManager manager,
                ConnectivityManager.NetworkCallback callback) {
            int attempt = unregisterAttempts.incrementAndGet();
            if (attempt == failUnregisterAt) {
                throw new IllegalStateException("injected unregister failure " + attempt);
            }
            synchronized (registered) {
                registered.remove(callback);
            }
        }

        private void awaitRelease() {
            // Model a synchronous system registration IPC: interrupting the Service startup
            // thread must not cancel the in-flight registration before the test releases it.
            boolean interrupted = false;
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (allowFirstDefault.getCount() != 0) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    throw new IllegalStateException("test did not release first default registration");
                }
                try {
                    allowFirstDefault.await(remaining, TimeUnit.NANOSECONDS);
                } catch (InterruptedException ignored) {
                    interrupted = true;
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
        }

        int registeredCount() {
            synchronized (registered) {
                return registered.size();
            }
        }

        void clear() {
            synchronized (registered) {
                registered.clear();
            }
            allowFirstDefault.countDown();
        }
    }

    public static class StartupInjectedService extends TrackingService {
        static volatile NetworkCallbackRegistrar registrar;

        @Override public void onCreate() {
            setNetworkCallbackRegistrarForTest(registrar);
            super.onCreate();
        }
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = TrackingService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void invokeSelfHeal(TrackingService service) throws Exception {
        Method method = TrackingService.class.getDeclaredMethod("selfHeal");
        method.setAccessible(true);
        method.invoke(service);
    }

    @After
    public void resetInjectedRegistrar() {
        StartupInjectedService.registrar = null;
    }

    @Test
    public void startupAndSelfHealConcurrentRegistrationMustPublishExactlyOnePair()
            throws Exception {
        RecordingRegistrar registrar = new RecordingRegistrar();
        StartupInjectedService.registrar = registrar;
        ServiceController<StartupInjectedService> controller = null;
        Thread selfHealThread = null;
        CountDownLatch selfHealStarted = new CountDownLatch(1);
        CountDownLatch selfHealFinished = new CountDownLatch(1);
        AtomicReference<Throwable> selfHealFailure = new AtomicReference<>();
        try {
            controller = Robolectric.buildService(StartupInjectedService.class).create();
            StartupInjectedService service = controller.get();

            assertTrue("startup must enter the real default callback registration path",
                    registrar.firstDefaultEntered.await(5, TimeUnit.SECONDS));

            selfHealThread = new Thread(() -> {
                selfHealStarted.countDown();
                try {
                    invokeSelfHeal(service);
                } catch (Throwable failure) {
                    selfHealFailure.set(failure);
                } finally {
                    selfHealFinished.countDown();
                }
            }, "test-self-heal-registration");
            selfHealThread.start();

            assertTrue("selfHeal worker must start", selfHealStarted.await(5, TimeUnit.SECONDS));
            assertTrue("startup and selfHeal must both reach registerNetworkCallback",
                    registrar.registrationAttempts.await(5, TimeUnit.SECONDS));

            // The first ConnectivityManager registration is still blocked here. The second
            // production entry point has already reached the same registration method.
            registrar.allowFirstDefault.countDown();

            assertTrue("both registration calls must leave the production method",
                    registrar.registrationFinished.await(5, TimeUnit.SECONDS));
            assertTrue("selfHeal must finish", selfHealFinished.await(5, TimeUnit.SECONDS));
            if (selfHealFailure.get() != null) {
                throw new AssertionError("selfHeal path failed unexpectedly", selfHealFailure.get());
            }

            assertEquals("only one default-route callback may be registered",
                    1, registrar.defaultAttempts.get());
            assertEquals("only one Wi-Fi callback may be registered",
                    1, registrar.wifiAttempts.get());
            assertEquals("the registrar's system-side set must contain exactly one pair",
                    2, registrar.registeredCount());
            assertNotNull("default callback field must reference the registered callback",
                    field(service, "networkCallback"));
            assertNotNull("Wi-Fi callback field must reference the registered callback",
                    field(service, "wifiLanNetworkCallback"));
        } finally {
            registrar.clear();
            if (selfHealThread != null) selfHealThread.join(5000);
            if (controller != null) controller.destroy();
        }
    }

    @Test
    public void destroyInterleavedWithRegistrationMustWaitAndLeaveNoCallbacks() throws Exception {
        RecordingRegistrar registrar = new RecordingRegistrar(1);
        StartupInjectedService.registrar = registrar;
        ServiceController<StartupInjectedService> controller = null;
        boolean destroyInvoked = false;
        Thread releaseThread = null;
        CountDownLatch releaseAfterDestroyReturns = new CountDownLatch(1);
        try {
            controller = Robolectric.buildService(StartupInjectedService.class).create();
            StartupInjectedService service = controller.get();
            assertTrue("startup must enter the blocked registration IPC",
                    registrar.firstDefaultEntered.await(5, TimeUnit.SECONDS));

            releaseThread = new Thread(() -> {
                try {
                    if (registrar.destroyAttempted.await(5, TimeUnit.SECONDS)) {
                        releaseAfterDestroyReturns.await(5, TimeUnit.SECONDS);
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    registrar.allowFirstDefault.countDown();
                }
            }, "test-release-register-after-destroy-boundary");
            releaseThread.start();

            // Candidate onDestroy waits on the registration lock. The helper releases the
            // blocked IPC only after destroy returns, or after a bounded timeout to avoid hangs.
            controller.destroy();
            destroyInvoked = true;
            boolean destroyReturnedBeforeRegistrationFinished =
                    registrar.registrationFinished.getCount() > 0;
            assertFalse("Destroy must not return while the registration IPC is still in flight",
                    destroyReturnedBeforeRegistrationFinished);

            releaseAfterDestroyReturns.countDown();
            assertTrue("the in-flight registration must finish",
                    registrar.registrationFinished.await(5, TimeUnit.SECONDS));
            releaseThread.join(5000);

            assertEquals("Destroy return must imply an empty system-side callback set",
                    0, registrar.registeredCount());
            assertNull("default callback handle must be cleared after successful unregister",
                    field(service, "networkCallback"));
            assertNull("Wi-Fi callback handle must be cleared after successful unregister",
                    field(service, "wifiLanNetworkCallback"));
        } finally {
            releaseAfterDestroyReturns.countDown();
            registrar.allowFirstDefault.countDown();
            if (releaseThread != null) releaseThread.join(5000);
            if (controller != null && !destroyInvoked) controller.destroy();
            registrar.clear();
        }
    }

    @Test
    public void defaultUnregisterFailureMustNotSkipWifiCallbackCleanup() throws Exception {
        assertIndependentUnregisterFailure(true);
    }

    @Test
    public void wifiUnregisterFailureMustNotUndoDefaultCallbackCleanup() throws Exception {
        assertIndependentUnregisterFailure(false);
    }

    private void assertIndependentUnregisterFailure(boolean failDefault) throws Exception {
        RecordingRegistrar registrar = new RecordingRegistrar(1);
        StartupInjectedService.registrar = registrar;
        ServiceController<StartupInjectedService> controller = null;
        try {
            controller = Robolectric.buildService(StartupInjectedService.class).create();
            StartupInjectedService service = controller.get();
            registrar.allowFirstDefault.countDown();
            assertTrue("startup must register both callback observers",
                    registrar.registrationFinished.await(5, TimeUnit.SECONDS));
            assertEquals(2, registrar.registeredCount());
            registrar.failUnregisterAt = failDefault ? 1 : 2;

            controller.destroy();

            assertEquals("each callback unregister must be attempted independently",
                    2, registrar.unregisterAttempts.get());
            assertEquals("only the callback whose unregister failed may remain registered",
                    1, registrar.registeredCount());
            if (failDefault) {
                assertNotNull("failed default callback handle must be retained",
                        field(service, "networkCallback"));
                assertNull("successful Wi-Fi callback unregister must clear its handle",
                        field(service, "wifiLanNetworkCallback"));
            } else {
                assertNull("successful default callback unregister must clear its handle",
                        field(service, "networkCallback"));
                assertNotNull("failed Wi-Fi callback handle must be retained",
                        field(service, "wifiLanNetworkCallback"));
            }
        } finally {
            if (controller != null) controller.destroy();
            registrar.clear();
        }
    }

}
