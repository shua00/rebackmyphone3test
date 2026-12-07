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
        assertTrue("Wi-Fi is admitted by transport alone; Internet capability is not an input",
                LanNetworkPath.isWifiLanTransport(true, false));
        assertFalse("cellular-only is not a Wi-Fi LAN transport",
                LanNetworkPath.isWifiLanTransport(false, false));
        assertFalse("VPN-only is not a Wi-Fi LAN transport",
                LanNetworkPath.isWifiLanTransport(false, true));
        assertFalse("VPN must be excluded even if Wi-Fi is also advertised",
                LanNetworkPath.isWifiLanTransport(true, true));

        assertFalse("a pure Wi-Fi Network does not exclude itself from the local candidate filter",
                LanNetworkPath.isExcludedLocalCandidateTransport(true, false, false, false, false));
        assertTrue("Ethernet-only Network interfaces cannot be reclassified as AP candidates",
                LanNetworkPath.isExcludedLocalCandidateTransport(false, false, false, true, false));
        assertTrue("Bluetooth-only Network interfaces cannot be reclassified as AP candidates",
                LanNetworkPath.isExcludedLocalCandidateTransport(false, false, false, false, true));
        assertTrue("cellular interfaces remain excluded",
                LanNetworkPath.isExcludedLocalCandidateTransport(false, true, false, false, false));
        assertTrue("VPN interfaces remain excluded",
                LanNetworkPath.isExcludedLocalCandidateTransport(false, false, true, false, false));
        assertTrue("mixed Wi-Fi/Ethernet Network is not a pure Wi-Fi candidate source",
                LanNetworkPath.isExcludedLocalCandidateTransport(true, false, false, true, false));
        assertTrue("unknown Network transport cannot establish Wi-Fi AP provenance",
                LanNetworkPath.isExcludedLocalCandidateTransport(false, false, false, false, false));

        assertTrue("VPN label must win over an underlying Wi-Fi transport bit",
                "VPN".equals(TrackingService.classifyNetworkTransport(true, true, false, false)));
        assertTrue("Wi-Fi remains the active transport label without VPN",
                "WIFI".equals(TrackingService.classifyNetworkTransport(false, true, false, false)));
        assertTrue("cellular label remains distinct",
                "MOBILE".equals(TrackingService.classifyNetworkTransport(false, false, true, false)));
        assertTrue("Ethernet label remains distinct",
                "ETHERNET".equals(TrackingService.classifyNetworkTransport(false, false, false, true)));
        assertTrue("unknown transport is explicit",
                "OTHER".equals(TrackingService.classifyNetworkTransport(false, false, false, false)));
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
