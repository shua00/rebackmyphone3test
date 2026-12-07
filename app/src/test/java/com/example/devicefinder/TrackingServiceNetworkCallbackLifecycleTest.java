package com.example.devicefinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowConnectivityManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Verifies application-side registration ownership and callback entry points.
 * Direct callback invocation does not model Android's real request matching or event delivery.
 */
@RunWith(RobolectricTestRunner.class)
public class TrackingServiceNetworkCallbackLifecycleTest {

    private static Object field(Object target, String name) throws Exception {
        Field field = TrackingService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private void assertCallbacksAreOwnedAndRevoked() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        ConnectivityManager cm = service.getSystemService(ConnectivityManager.class);
        ShadowConnectivityManager shadow = Shadows.shadowOf(cm);
        try {
            // Startup performs location work before callback registration on a worker thread.
            // Invoke the registration seam directly so this test is deterministic and scoped
            // to registration ownership rather than startup scheduling.
            Method register = TrackingService.class.getDeclaredMethod("registerNetworkCallback");
            register.setAccessible(true);
            register.invoke(service);
            ConnectivityManager.NetworkCallback defaultCallback =
                    (ConnectivityManager.NetworkCallback) field(service, "networkCallback");
            ConnectivityManager.NetworkCallback wifiCallback =
                    (ConnectivityManager.NetworkCallback) field(service, "wifiLanNetworkCallback");

            assertNotNull("default-route observer should be registered", defaultCallback);
            assertNotNull("Wi-Fi observer should be registered", wifiCallback);
            assertTrue("pair state is published only after both registrations succeed",
                    (Boolean) field(service, "networkCallbacksRegistered"));
            assertEquals("both independent observers should be registered", 2,
                    shadow.getNetworkCallbacks().size());
            assertTrue(shadow.getNetworkCallbacks().contains(defaultCallback));
            assertTrue(shadow.getNetworkCallbacks().contains(wifiCallback));

            // Exercise each application callback entry point on both observers.
            // These are direct method calls, not simulated framework delivery.
            Network network = null;
            NetworkCapabilities capabilities = new NetworkCapabilities();
            LinkProperties linkProperties = new LinkProperties();

            for (ConnectivityManager.NetworkCallback callback :
                    new ConnectivityManager.NetworkCallback[]{defaultCallback, wifiCallback}) {
                callback.onAvailable(network);
                callback.onCapabilitiesChanged(network, capabilities);
                callback.onLinkPropertiesChanged(network, linkProperties);
                callback.onLost(network);
            }

            controller.destroy();

            assertEquals("destroy must unregister both callback observers", 0,
                    shadow.getNetworkCallbacks().size());
            assertFalse("destroy clears the registered-pair state",
                    (Boolean) field(service, "networkCallbacksRegistered"));
            assertSame("destroy retains the default callback reference after unregistering it",
                    defaultCallback, field(service, "networkCallback"));
            assertSame("destroy retains the Wi-Fi callback reference after unregistering it",
                    wifiCallback, field(service, "wifiLanNetworkCallback"));
        } finally {
            // Safe if an assertion or callback invocation fails before the explicit destroy.
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 23)
    public void api23RegistersDispatchesAndUnregistersBothObservers() throws Exception {
        assertCallbacksAreOwnedAndRevoked();
    }

    @Test
    @Config(sdk = 24)
    public void api24RegistersDispatchesAndUnregistersBothObservers() throws Exception {
        assertCallbacksAreOwnedAndRevoked();
    }

    @Test
    @Config(sdk = 25)
    public void api25RegistersDispatchesAndUnregistersBothObservers() throws Exception {
        assertCallbacksAreOwnedAndRevoked();
    }
}
