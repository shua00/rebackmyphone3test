package com.example.devicefinder;

import static org.junit.Assert.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.SocketException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanNetworkInterfaceEnumerationTest {
    private static Inet4Address ip(String value) throws Exception {
        return (Inet4Address) InetAddress.getByName(value);
    }

    private static LanNetworkPath.InterfaceAddressSnapshot address(String ip, int prefix,
            String broadcast) throws Exception {
        return new LanNetworkPath.InterfaceAddressSnapshot(ip(ip), prefix,
                broadcast == null ? null : ip(broadcast));
    }

    private static LanNetworkPath.InterfaceSnapshot iface(String name, boolean up,
            boolean loopback, LanNetworkPath.InterfaceAddressSnapshot... addresses) {
        return new LanNetworkPath.InterfaceSnapshot(name, up, loopback,
                Arrays.asList(addresses));
    }

    private static LanNetworkPath.InterfaceSnapshotSource source(
            List<LanNetworkPath.InterfaceSnapshot> snapshots) {
        return () -> snapshots;
    }

    @Test public void collectsOnlyActiveNonLoopbackUsableIpv4Candidates() throws Exception {
        List<LanNetworkPath> paths = LanNetworkPath.enumerateLocalInterfaceCandidates(source(
                Arrays.asList(
                        iface("wlan_sta", true, false, address("192.168.1.20", 24, "192.168.1.255")),
                        iface("down0", false, false, address("192.168.2.1", 24, "192.168.2.255")),
                        iface("lo", true, true, address("192.168.3.1", 24, "192.168.3.255")),
                        iface("empty0", true, false),
                        iface("link0", true, false, address("169.254.1.2", 16, null)),
                        iface("badprefix0", true, false, address("192.168.4.1", 0, null)))));
        assertEquals(1, paths.size());
        assertEquals("wlan_sta", paths.get(0).interfaceName);
    }

    @Test public void propagatesPerInterfaceInspectionFailureInsteadOfPublishingPartialList() {
        try {
            LanNetworkPath.enumerateLocalInterfaceCandidates(() -> {
                throw new SocketException("interface state temporarily unavailable");
            });
            fail("an incomplete enumeration must fail closed");
        } catch (SocketException expected) {
            assertTrue(expected.getMessage().contains("temporarily unavailable"));
        }
    }

    @Test public void rejectsNullSnapshotAsIncomplete() {
        try {
            LanNetworkPath.enumerateLocalInterfaceCandidates(() -> null);
            fail("null is not a complete empty snapshot");
        } catch (SocketException expected) {
            assertTrue(expected.getMessage().contains("incomplete"));
        }
    }

    @Test public void acceptsExplicitlyCompleteEmptySnapshot() throws Exception {
        assertTrue(LanNetworkPath.enumerateLocalInterfaceCandidates(
                source(Collections.<LanNetworkPath.InterfaceSnapshot>emptyList())).isEmpty());
    }

    @Test public void rejectsUnidentifiedInterfaceRatherThanSilentlySkippingIt() {
        try {
            LanNetworkPath.enumerateLocalInterfaceCandidates(source(
                    Collections.singletonList(iface("", true, false))));
            fail("an unidentified interface makes the snapshot ambiguous");
        } catch (SocketException expected) {
            assertTrue(expected.getMessage().contains("unidentified"));
        }
    }

    @Test public void returnedCandidateListIsImmutable() throws Exception {
        List<LanNetworkPath> paths = LanNetworkPath.enumerateLocalInterfaceCandidates(source(
                Collections.singletonList(iface("ap_vendor0", true, false,
                        address("192.168.43.1", 24, "192.168.43.255")))));
        try {
            paths.clear();
            fail("candidate snapshot must be immutable");
        } catch (UnsupportedOperationException expected) { }
    }
}
