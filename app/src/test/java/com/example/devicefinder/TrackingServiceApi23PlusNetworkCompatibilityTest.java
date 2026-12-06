package com.example.devicefinder;

import static org.junit.Assert.*;

import android.net.ConnectivityManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Boundary matrix for the first Android release that supports Network-bound sockets.
 * These tests verify API gates only; they do not emulate a real Wi-Fi/cellular stack.
 */
@RunWith(RobolectricTestRunner.class)
public class TrackingServiceApi23PlusNetworkCompatibilityTest {

    private void assertApi23PlusGateIsOpen() throws Exception {
        ServiceController<TrackingService> controller =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = controller.get();
        try {
            Method currentPath = TrackingService.class.getDeclaredMethod("currentLanNetworkPath");
            currentPath.setAccessible(true);
            try {
                currentPath.invoke(service);
            } catch (InvocationTargetException expectedWithoutNetwork) {
                Throwable cause = expectedWithoutNetwork.getCause();
                assertTrue("path selection should fail closed with IOException",
                        cause instanceof IOException);
                assertFalse("API 23+ must not take the pre-M compatibility rejection",
                        cause.getMessage() != null && cause.getMessage().contains("API 23+"));
            }

            Method pathSet = TrackingService.class.getDeclaredMethod(
                    "currentLanTransferPathSet", ConnectivityManager.class);
            pathSet.setAccessible(true);
            try {
                Object result = pathSet.invoke(service,
                        service.getSystemService(ConnectivityManager.class));
                assertNotNull("API 23+ path-set enumeration should be callable", result);
            } catch (InvocationTargetException expectedWithoutNetwork) {
                Throwable cause = expectedWithoutNetwork.getCause();
                assertTrue("path-set enumeration should fail closed with IOException",
                        cause instanceof IOException);
                assertFalse("API 23+ must not take the pre-M compatibility rejection",
                        cause.getMessage() != null && cause.getMessage().contains("API 23+"));
            }
        } finally {
            controller.destroy();
        }
    }

    @Test
    @Config(sdk = 23)
    public void api23OpensNetworkBoundPathAndPathSetGates() throws Exception {
        assertApi23PlusGateIsOpen();
    }

    @Test
    @Config(sdk = 24)
    public void api24OpensNetworkBoundPathAndPathSetGates() throws Exception {
        assertApi23PlusGateIsOpen();
    }

    @Test
    @Config(sdk = 25)
    public void api25OpensNetworkBoundPathAndPathSetGates() throws Exception {
        assertApi23PlusGateIsOpen();
    }
}
