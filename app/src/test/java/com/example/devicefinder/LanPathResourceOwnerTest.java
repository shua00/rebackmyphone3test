package com.example.devicefinder;

import static org.junit.Assert.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import org.junit.Test;

public class LanPathResourceOwnerTest {
    @Test public void resourceOwnersAreIndependentEvenForTheSamePathVersion() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (Inet4Address) InetAddress.getByName("192.168.50.2"), 24,
                (Inet4Address) InetAddress.getByName("192.168.50.255"));
        LanPathVersion version = new LanPathVersion("service-A", path.identity(), 7L);
        LanPathResourceOwner tcpOwner = new LanPathResourceOwner(version);
        LanPathResourceOwner discoveryOwner = new LanPathResourceOwner(version);

        assertEquals(version, tcpOwner.pathVersion());
        assertEquals(version, discoveryOwner.pathVersion());
        assertTrue(tcpOwner.matches(path.identity()));
        assertTrue(discoveryOwner.matches(path.identity()));
        assertTrue(tcpOwner.revoke());
        assertFalse(tcpOwner.isActive());
        assertTrue(discoveryOwner.isActive());
        assertFalse(tcpOwner.revoke());
    }

    @Test public void lifecycleRetirementInvalidatesEveryResourceOwnerForThatPathVersion()
            throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (Inet4Address) InetAddress.getByName("192.168.50.2"), 24,
                (Inet4Address) InetAddress.getByName("192.168.50.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        assertTrue(owner.isActive());

        lifecycle.reconcileCompletePlan(java.util.Collections.<LanNetworkPath>emptyList());
        assertFalse(owner.isActive());
    }

    @Test(expected = IllegalArgumentException.class)
    public void ownerRequiresAPathVersion() {
        new LanPathResourceOwner(null);
    }
}
