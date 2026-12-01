package com.example.devicefinder;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanChatBroadcastIngressPolicyTest {
    private static Inet4Address ipv4(String value) throws Exception {
        return (Inet4Address) InetAddress.getByName(value);
    }

    private static LanNetworkPath candidate(String address, int prefix) throws Exception {
        return LanNetworkPath.localInterfaceCandidate("vendor_ap",
                ipv4(address), prefix,
                LanTransferIpv4Subnet.directedBroadcast(ipv4(address), prefix));
    }

    @Test public void allowsOnlyCandidateWithUniqueNonOverlappingSubnet() throws Exception {
        LanNetworkPath ap = candidate("192.168.210.67", 24);
        LanNetworkPath sta = LanNetworkPath.localInterfaceCandidate("wlan0",
                ipv4("192.168.1.8"), 24, ipv4("192.168.1.255"));
        assertTrue(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                ap, Arrays.asList(sta, ap)));
    }

    @Test public void rejectsSameAndNestedOverlappingSubnets() throws Exception {
        LanNetworkPath ap = candidate("192.168.1.8", 24);
        LanNetworkPath same = LanNetworkPath.localInterfaceCandidate("wlan0",
                ipv4("192.168.1.71"), 24, ipv4("192.168.1.255"));
        LanNetworkPath supernet = LanNetworkPath.localInterfaceCandidate("wlan0",
                ipv4("192.168.0.1"), 16, ipv4("192.168.255.255"));
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                ap, Arrays.asList(ap, same)));
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                ap, Arrays.asList(ap, supernet)));
    }

    @Test public void rejectsIncompleteOrMismatchedPathSnapshot() throws Exception {
        LanNetworkPath ap = candidate("192.168.210.67", 24);
        LanNetworkPath changedSnapshot = candidate("192.168.210.68", 24);
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                ap, Collections.singletonList(changedSnapshot)));
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                ap, Collections.singletonList(null)));
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(ap,
                Collections.<LanNetworkPath>emptyList()));
    }

    @Test public void rejectsCandidateWithoutDirectedBroadcastOrAndroidNetworkPath() throws Exception {
        LanNetworkPath noBroadcast = LanNetworkPath.localInterfaceCandidate(
                "vendor_ap", ipv4("10.1.2.3"), 32, null);
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                noBroadcast, Collections.singletonList(noBroadcast)));
        LanNetworkPath networkPath = LanNetworkPath.fromAndroidNetwork(
                org.robolectric.shadows.ShadowNetwork.newInstance(42), "wlan0", ipv4("192.168.1.8"), 24,
                ipv4("192.168.1.255"));
        assertFalse(LanChatBroadcastIngressPolicy.canOpenWildcardIngress(
                networkPath, Collections.singletonList(networkPath)));
    }
    @Test public void sourceAndProtocolPolicyAreNarrowlyAllowlisted() throws Exception {
        LanNetworkPath ap = candidate("192.168.210.67", 24);
        assertTrue(LanChatBroadcastIngressPolicy.acceptsSource(ap, ipv4("192.168.210.99")));
        assertFalse(LanChatBroadcastIngressPolicy.acceptsSource(ap, ipv4("192.168.1.8")));
        assertFalse(LanChatBroadcastIngressPolicy.acceptsSource(ap, null));
        assertTrue(LanChatBroadcastIngressPolicy.allowsFrameType("peer.hello"));
        assertFalse(LanChatBroadcastIngressPolicy.allowsFrameType("peer.ack"));
        assertFalse(LanChatBroadcastIngressPolicy.allowsFrameType("chat.message"));
        assertFalse(LanChatBroadcastIngressPolicy.allowsFrameType(null));
    }

    @Test public void apWildcardBinderRequiresPolicyAndBindsOnlyAfterAdmission() throws Exception {
        LanNetworkPath ap = candidate("192.168.210.67", 24);
        LanNetworkPath sta = LanNetworkPath.localInterfaceCandidate("wlan0",
                ipv4("192.168.1.8"), 24, ipv4("192.168.1.255"));
        java.net.DatagramSocket socket = new java.net.DatagramSocket(null);
        int port;
        try (java.net.DatagramSocket probe = new java.net.DatagramSocket(0)) {
            port = probe.getLocalPort();
        }
        try {
            LanSocketBinding.bindDatagramApBroadcastIngressSocket(ap, socket, port,
                    Arrays.asList(ap, sta));
            assertTrue(socket.getLocalAddress().isAnyLocalAddress());
            assertEquals(port, socket.getLocalPort());
        } finally { socket.close(); }

        java.net.DatagramSocket rejected = new java.net.DatagramSocket(null);
        try {
            LanNetworkPath overlapping = LanNetworkPath.localInterfaceCandidate("wlan0",
                    ipv4("192.168.210.10"), 24, ipv4("192.168.210.255"));
            LanSocketBinding.bindDatagramApBroadcastIngressSocket(ap, rejected, port,
                    Arrays.asList(ap, overlapping));
            fail("overlapping subnet must fail before wildcard bind");
        } catch (java.io.IOException expected) {
            assertFalse(rejected.isBound());
            assertFalse(rejected.isClosed());
        } finally { rejected.close(); }
    }

}
