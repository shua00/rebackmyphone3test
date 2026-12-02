package com.example.devicefinder;

import static org.junit.Assert.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class LanPathLifecycleTest {
    private static LanNetworkPath path(String iface, String address, String broadcast)
            throws Exception {
        return LanNetworkPath.localInterfaceCandidate(iface,
                (Inet4Address) InetAddress.getByName(address), 24,
                (Inet4Address) InetAddress.getByName(broadcast));
    }

    @Test public void snapshotOnlyChangeKeepsPathGenerationAndAdvancesSnapshotRevision()
            throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanNetworkPath firstPath = path("wlan0", "192.168.50.2", "192.168.50.255");
        LanPathLifecycle.Snapshot first =
                lifecycle.reconcileCompletePlan(Collections.singletonList(firstPath)).current;
        LanPathVersion firstVersion = first.versionFor(firstPath.identity());

        LanNetworkPath changedSnapshot = path("wlan0", "192.168.60.2", "192.168.60.255");
        LanPathLifecycle.Reconciliation update =
                lifecycle.reconcileCompletePlan(Collections.singletonList(changedSnapshot));
        LanPathVersion updatedVersion = update.current.versionFor(changedSnapshot.identity());

        assertEquals(firstVersion, updatedVersion);
        assertEquals(1L, updatedVersion.pathGeneration);
        assertEquals(1L, first.revision());
        assertEquals(2L, update.current.revision());
        assertTrue(update.retiredVersions.isEmpty());
    }

    @Test public void removedPathIsRetiredOnceAndReappearanceGetsHigherGeneration()
            throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanNetworkPath wifi = path("wlan0", "192.168.50.2", "192.168.50.255");
        LanNetworkPath ap = path("ap0", "192.168.43.1", "192.168.43.255");
        LanPathLifecycle.Snapshot both = lifecycle.reconcileCompletePlan(
                Arrays.asList(wifi, ap)).current;
        LanPathVersion oldAp = both.versionFor(ap.identity());

        LanPathLifecycle.Reconciliation removed =
                lifecycle.reconcileCompletePlan(Collections.singletonList(wifi));
        assertEquals(1, removed.retiredVersions.size());
        assertEquals(oldAp, removed.retiredVersions.get(0));
        assertFalse(lifecycle.isCurrent(oldAp));

        LanPathLifecycle.Reconciliation reappeared =
                lifecycle.reconcileCompletePlan(Arrays.asList(wifi, ap));
        LanPathVersion newAp = reappeared.current.versionFor(ap.identity());
        assertEquals(2L, newAp.pathGeneration);
        assertNotEquals(oldAp, newAp);
        assertTrue(lifecycle.isCurrent(newAp));
    }

    @Test public void invalidOrIncompletePlanCannotReplaceLastCompleteSnapshot()
            throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanNetworkPath wifi = path("wlan0", "192.168.50.2", "192.168.50.255");
        LanPathLifecycle.Snapshot original =
                lifecycle.reconcileCompletePlan(Collections.singletonList(wifi)).current;
        LanPathVersion version = original.versionFor(wifi.identity());

        try {
            lifecycle.reconcileCompletePlan(null);
            fail("null plan must be rejected");
        } catch (IllegalArgumentException expected) { }

        assertSame(original, lifecycle.currentSnapshot());
        assertTrue(lifecycle.isCurrent(version));
    }

    @Test public void completeEmptyPlanRetiresAllPathsAndReappearanceGetsNextGeneration()
            throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanNetworkPath wifi = path("wlan0", "192.168.50.2", "192.168.50.255");
        LanPathVersion oldVersion = lifecycle.reconcileCompletePlan(
                Collections.singletonList(wifi)).current.versionFor(wifi.identity());

        LanPathLifecycle.Reconciliation disconnected =
                lifecycle.reconcileCompletePlan(Collections.<LanNetworkPath>emptyList());
        assertEquals(1, disconnected.retiredVersions.size());
        assertEquals(oldVersion, disconnected.retiredVersions.get(0));
        assertFalse(lifecycle.isCurrent(oldVersion));
        assertTrue(disconnected.current.paths().isEmpty());

        LanPathVersion restored = lifecycle.reconcileCompletePlan(
                Collections.singletonList(wifi)).current.versionFor(wifi.identity());
        assertEquals(2L, restored.pathGeneration);
        assertNotEquals(oldVersion, restored);
    }

    @Test public void independentPathsRetainIndependentGenerations() throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanNetworkPath wifi = path("wlan0", "192.168.50.2", "192.168.50.255");
        LanNetworkPath ap = path("ap0", "192.168.43.1", "192.168.43.255");
        LanPathLifecycle.Snapshot first = lifecycle.reconcileCompletePlan(
                Arrays.asList(wifi, ap)).current;
        LanPathVersion wifi1 = first.versionFor(wifi.identity());
        LanPathVersion ap1 = first.versionFor(ap.identity());

        LanPathLifecycle.Snapshot second = lifecycle.reconcileCompletePlan(
                Collections.singletonList(ap)).current;
        assertFalse(lifecycle.isCurrent(wifi1));
        assertTrue(lifecycle.isCurrent(ap1));
        assertEquals(1L, second.versionFor(ap.identity()).pathGeneration);
    }

    @Test public void duplicateIdentityIsRejectedWithoutChangingCurrentPlan() throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        LanNetworkPath wifi = path("wlan0", "192.168.50.2", "192.168.50.255");
        LanPathLifecycle.Snapshot original =
                lifecycle.reconcileCompletePlan(Collections.singletonList(wifi)).current;
        LanNetworkPath conflicting = path("wlan0", "192.168.60.2", "192.168.60.255");

        try {
            lifecycle.reconcileCompletePlan(Arrays.asList(wifi, conflicting));
            fail("duplicate logical identity must be rejected");
        } catch (IllegalArgumentException expected) { }

        assertSame(original, lifecycle.currentSnapshot());
    }

    @Test public void serviceEpochRemainsTheExistingServiceIdentity() throws Exception {
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-A");
        assertEquals("service-A", lifecycle.serviceEpoch());
        assertNull(lifecycle.versionFor(path("wlan0", "192.168.50.2",
                "192.168.50.255").identity()));
    }
}
