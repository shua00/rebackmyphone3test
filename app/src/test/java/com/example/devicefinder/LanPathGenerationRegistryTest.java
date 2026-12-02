package com.example.devicefinder;

import static org.junit.Assert.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import org.junit.Test;

public class LanPathGenerationRegistryTest {
    private static LanPathIdentity identity(String interfaceName) throws Exception {
        Inet4Address address = (Inet4Address) InetAddress.getByName("192.168.43.1");
        return LanNetworkPath.localInterfaceCandidate(interfaceName, address, 24,
                (Inet4Address) InetAddress.getByName("192.168.43.255")).identity();
    }

    @Test public void pathsAdvanceIndependentlyWithinOneServiceEpoch() throws Exception {
        LanPathGenerationRegistry registry = new LanPathGenerationRegistry("service-A");
        LanPathIdentity wifi = identity("wlan0");
        LanPathIdentity hotspot = identity("ap0");

        LanPathVersion wifi1 = registry.currentOrCreate(wifi);
        LanPathVersion ap1 = registry.currentOrCreate(hotspot);
        LanPathVersion wifi2 = registry.advance(wifi);

        assertEquals(1L, wifi1.pathGeneration);
        assertEquals(1L, ap1.pathGeneration);
        assertEquals(2L, wifi2.pathGeneration);
        assertFalse(registry.isCurrent(wifi1));
        assertTrue(registry.isCurrent(wifi2));
        assertTrue("advancing Wi-Fi must not invalidate hotspot", registry.isCurrent(ap1));
    }

    @Test public void retiredPathCannotBecomeCurrentAgainAtAnOldGeneration() throws Exception {
        LanPathGenerationRegistry registry = new LanPathGenerationRegistry("service-A");
        LanPathIdentity path = identity("wlan0");
        LanPathVersion first = registry.currentOrCreate(path);
        LanPathVersion retired = registry.retire(path);
        LanPathVersion reappeared = registry.currentOrCreate(path);

        assertEquals(1L, first.pathGeneration);
        assertEquals(2L, retired.pathGeneration);
        assertEquals(retired, reappeared);
        assertFalse(registry.isCurrent(first));
        assertTrue(registry.isCurrent(reappeared));
    }

    @Test public void serviceEpochSeparatesServiceRecreation() throws Exception {
        LanPathIdentity path = identity("wlan0");
        LanPathGenerationRegistry firstService = new LanPathGenerationRegistry("service-A");
        LanPathGenerationRegistry recreatedService = new LanPathGenerationRegistry("service-B");
        LanPathVersion oldVersion = firstService.currentOrCreate(path);
        LanPathVersion newVersion = recreatedService.currentOrCreate(path);

        assertEquals(oldVersion.pathIdentity, newVersion.pathIdentity);
        assertEquals(oldVersion.pathGeneration, newVersion.pathGeneration);
        assertNotEquals(oldVersion.serviceEpoch, newVersion.serviceEpoch);
        assertFalse(recreatedService.isCurrent(oldVersion));
        assertTrue(recreatedService.isCurrent(newVersion));
    }

    @Test public void retainedPathIdentityTombstonesAreHardBounded() throws Exception {
        LanPathGenerationRegistry registry = new LanPathGenerationRegistry("service-A");
        for (int i = 0; i < LanPathGenerationRegistry.MAX_TRACKED_PATHS; i++) {
            registry.currentOrCreate(identity("if" + i));
        }
        assertEquals(LanPathGenerationRegistry.MAX_TRACKED_PATHS,
                registry.trackedPathCount());
        try {
            registry.currentOrCreate(identity("if-overflow"));
            fail("new identities must fail closed after the per-Service bound");
        } catch (IllegalStateException expected) { }
        assertEquals(LanPathGenerationRegistry.MAX_TRACKED_PATHS,
                registry.trackedPathCount());
    }

    @Test public void rejectsMissingEpochIdentityAndNonPositiveGeneration() throws Exception {
        LanPathIdentity path = identity("wlan0");
        try {
            new LanPathGenerationRegistry(" ");
            fail("blank service epoch must be rejected");
        } catch (IllegalArgumentException expected) { }
        try {
            new LanPathVersion("service-A", null, 1L);
            fail("null identity must be rejected");
        } catch (IllegalArgumentException expected) { }
        try {
            new LanPathVersion("service-A", path, 0L);
            fail("zero generation must be rejected");
        } catch (IllegalArgumentException expected) { }
    }
}
