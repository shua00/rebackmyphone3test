package com.example.devicefinder;

import static org.junit.Assert.*;

import android.net.Network;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.DatagramSocket;

/**
 * API 21-22 must retain the single default-route LAN listener fallback and must not
 * attempt Network-bound sockets or API-23-only LAN PathSet enumeration.
 */
@RunWith(RobolectricTestRunner.class)
public class TrackingServicePreMNetworkCompatibilityTest {

    private void assertPreMCompatibility() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        DatagramSocket socket = new DatagramSocket(null);
        try {
            Method bind = TrackingService.class.getDeclaredMethod(
                    "bindSocketToWifi", DatagramSocket.class, int.class);
            bind.setAccessible(true);
            Network selected = (Network) bind.invoke(service, socket, 8888);
            assertNull("pre-M must not bind a DatagramSocket to a secondary Network", selected);
            assertFalse("pre-M fallback leaves socket on the platform default route", socket.isBound());

            Method currentPath = TrackingService.class.getDeclaredMethod("currentLanNetworkPath");
            currentPath.setAccessible(true);
            try {
                currentPath.invoke(service);
                fail("API 21-22 must reject API-23-only Network-bound path selection");
            } catch (InvocationTargetException expected) {
                assertTrue(expected.getCause() instanceof IOException);
                assertTrue(expected.getCause().getMessage().contains("API 23+"));
            }

            Method pathSet = TrackingService.class.getDeclaredMethod(
                    "currentLanTransferPathSet", android.net.ConnectivityManager.class);
            pathSet.setAccessible(true);
            try {
                pathSet.invoke(service, service.getSystemService(android.content.Context.CONNECTIVITY_SERVICE));
                fail("API 21-22 must reject API-23-only multi-path enumeration");
            } catch (InvocationTargetException expected) {
                assertTrue(expected.getCause() instanceof IOException);
                assertTrue(expected.getCause().getMessage().contains("API 23+"));
            }
        } finally {
            socket.close();
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 21)
    public void api21UsesDefaultRouteFallbackAndRejectsNetworkBoundPaths() throws Exception {
        assertPreMCompatibility();
    }

    @Test
    @Config(sdk = 22)
    public void api22UsesDefaultRouteFallbackAndRejectsNetworkBoundPaths() throws Exception {
        assertPreMCompatibility();
    }
}
