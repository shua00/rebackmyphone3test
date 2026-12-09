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
        final CountDownLatch destroyStatePublished = new CountDownLatch(1);
        final CountDownLatch firstDefaultEntered = new CountDownLatch(1);
        final CountDownLatch allowFirstDefault = new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicInteger defaultAttempts =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger wifiAttempts =
                new java.util.concurrent.atomic.AtomicInteger();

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

        @Override public void onDestroyStatePublished() {
            destroyStatePublished.countDown();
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
            synchronized (registered) {
                registered.remove(callback);
            }
        }

        private void awaitRelease() {
            try {
                if (!allowFirstDefault.await(8, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test did not release first default registration");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("registration barrier interrupted", interrupted);
            }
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
    public void destroyInterleavedWithRegistrationMustLeaveNoSystemCallbacks() throws Exception {
        RecordingRegistrar registrar = new RecordingRegistrar(1);
        StartupInjectedService.registrar = registrar;
        ServiceController<StartupInjectedService> controller = null;
        Thread destroyThread = null;
        CountDownLatch destroyFinished = new CountDownLatch(1);
        AtomicReference<Throwable> destroyFailure = new AtomicReference<>();
        try {
            controller = Robolectric.buildService(StartupInjectedService.class).create();
            StartupInjectedService service = controller.get();
            assertTrue("startup must enter the blocked registration IPC",
                    registrar.firstDefaultEntered.await(5, TimeUnit.SECONDS));

            final ServiceController<StartupInjectedService> activeController = controller;
            destroyThread = new Thread(() -> {
                try {
                    activeController.destroy();
                } catch (Throwable failure) {
                    destroyFailure.set(failure);
                } finally {
                    destroyFinished.countDown();
                }
            }, "test-service-destroy-during-registration");
            destroyThread.start();

            assertTrue("onDestroy must enter while register is still blocked",
                    registrar.destroyAttempted.await(5, TimeUnit.SECONDS));
            boolean destroyedPublishedBeforeRegistrationFinished =
                    registrar.destroyStatePublished.await(500, TimeUnit.MILLISECONDS);
            assertFalse("onDestroy must not publish destroyed state while register IPC is in flight",
                    destroyedPublishedBeforeRegistrationFinished);

            // The Candidate may publish destroyed state only after the registration lock
            // is released and the newly registered pair can be synchronously cleaned up.
            registrar.allowFirstDefault.countDown();
            assertTrue("destroy state must publish after registration settles",
                    registrar.destroyStatePublished.await(5, TimeUnit.SECONDS));

            assertTrue("the in-flight registration must finish",
                    registrar.registrationFinished.await(5, TimeUnit.SECONDS));
            assertTrue("onDestroy must finish after registration settles",
                    destroyFinished.await(5, TimeUnit.SECONDS));
            if (destroyFailure.get() != null) {
                throw new AssertionError("onDestroy path failed unexpectedly", destroyFailure.get());
            }

            assertEquals("Destroy return must imply an empty system-side callback set",
                    0, registrar.registeredCount());
            assertNull("default callback handle must be cleared after successful unregister",
                    field(service, "networkCallback"));
            assertNull("Wi-Fi callback handle must be cleared after successful unregister",
                    field(service, "wifiLanNetworkCallback"));
        } finally {
            registrar.allowFirstDefault.countDown();
            if (destroyThread != null) destroyThread.join(5000);
            if (controller != null && destroyFinished.getCount() != 0) controller.destroy();
            registrar.clear();
        }
    }


}
