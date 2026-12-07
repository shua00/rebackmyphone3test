package com.example.devicefinder;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/**
 * Verifies the application's Wi-Fi/VPN transport admission predicate across API levels.
 * Boolean transport inputs isolate application policy; this does not simulate Android's
 * real NetworkCapabilities delivery, network selection, or OEM callback behavior.
 */
@RunWith(RobolectricTestRunner.class)
public class LanNetworkPathTransportMatrixTest {

    private void assertTransportMatrix() {
        assertTrue("Wi-Fi without Internet remains an eligible LAN transport",
                LanNetworkPath.isWifiLanTransport(true, false));
        assertTrue("Wi-Fi with Internet remains an eligible LAN transport",
                LanNetworkPath.isWifiLanTransport(true, false));
        assertFalse("cellular-only is not a Wi-Fi LAN transport",
                LanNetworkPath.isWifiLanTransport(false, false));
        assertFalse("VPN-only is not a Wi-Fi LAN transport",
                LanNetworkPath.isWifiLanTransport(false, true));
        assertFalse("VPN must be excluded even if Wi-Fi is also advertised",
                LanNetworkPath.isWifiLanTransport(true, true));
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
