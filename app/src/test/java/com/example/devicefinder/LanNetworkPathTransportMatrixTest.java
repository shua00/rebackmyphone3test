package com.example.devicefinder;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.net.NetworkCapabilities;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Verifies the transport-only LAN admission contract across supported NetworkCallback APIs.
 * This tests the application's capability predicate, not Android's real network selection
 * or callback delivery on a device.
 */
@RunWith(RobolectricTestRunner.class)
public class LanNetworkPathTransportMatrixTest {

    private void assertTransportMatrix() {
        NetworkCapabilities wifiWithoutInternet = new NetworkCapabilities.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build();
        assertFalse("fixture must represent Wi-Fi without Internet capability",
                wifiWithoutInternet.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
        assertTrue("Wi-Fi LAN admission must not require Internet capability",
                LanNetworkPath.isWifiLanNetwork(wifiWithoutInternet));

        NetworkCapabilities wifiWithInternet = new NetworkCapabilities.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build();
        assertTrue(LanNetworkPath.isWifiLanNetwork(wifiWithInternet));

        NetworkCapabilities cellular = new NetworkCapabilities.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                .build();
        assertFalse(LanNetworkPath.isWifiLanNetwork(cellular));

        NetworkCapabilities vpn = new NetworkCapabilities.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .build();
        assertFalse(LanNetworkPath.isWifiLanNetwork(vpn));

        NetworkCapabilities vpnWithUnderlyingWifi = new NetworkCapabilities.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build();
        assertTrue("fixture must exercise the combined VPN + Wi-Fi transport case",
                vpnWithUnderlyingWifi.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
        assertTrue(vpnWithUnderlyingWifi.hasTransport(NetworkCapabilities.TRANSPORT_VPN));
        assertFalse("VPN must not be admitted as a Wi-Fi LAN path",
                LanNetworkPath.isWifiLanNetwork(vpnWithUnderlyingWifi));

        NetworkCapabilities ethernet = new NetworkCapabilities.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build();
        assertFalse(LanNetworkPath.isWifiLanNetwork(ethernet));
        assertFalse("null capabilities must fail closed",
                LanNetworkPath.isWifiLanNetwork(null));
    }

    @Test
    @Config(sdk = 23)
    public void api23TransportMatrix() {
        assertTransportMatrix();
    }

    @Test
    @Config(sdk = 24)
    public void api24TransportMatrix() {
        assertTransportMatrix();
    }

    @Test
    @Config(sdk = 25)
    public void api25TransportMatrix() {
        assertTransportMatrix();
    }
}
