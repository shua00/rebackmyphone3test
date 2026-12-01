package com.example.devicefinder;

import static org.junit.Assert.*;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNetwork;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanSocketBindingBroadcastListenerTest {
    private static Inet4Address ip(String value) throws Exception {
        return (Inet4Address) InetAddress.getByName(value);
    }

    @Test public void androidNetworkListenerUsesNetworkBoundWildcardReceiveAddress() throws Exception {
        android.net.Network network = ShadowNetwork.newInstance(4242);
        LanNetworkPath path = LanNetworkPath.fromAndroidNetwork(network, "wlan0",
                ip("192.168.1.20"), 24, ip("192.168.1.255"));
        DatagramSocket socket = new DatagramSocket(null);
        try {
            LanSocketBinding.bindDatagramBroadcastListenerSocket(path, socket, 0x6A32);
            assertTrue(socket.isBound());
            assertTrue("Network-backed broadcast ingress must be wildcard-bound after Network.bindSocket",
                    socket.getLocalAddress().isAnyLocalAddress());
            assertEquals(0x6A32, socket.getLocalPort());
            assertTrue(socket.getReuseAddress());
            assertTrue(socket.getBroadcast());
        } finally {
            socket.close();
        }
    }

    @Test public void unrepresentedApCandidateRetainsExactAddressIsolation() throws Exception {
        Inet4Address loopback = ip("127.0.0.1");
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("ap-test", loopback, 8, null);
        DatagramSocket socket = new DatagramSocket(null);
        try {
            LanSocketBinding.bindDatagramBroadcastListenerSocket(path, socket, 0x6A33);
            assertTrue(socket.isBound());
            assertEquals(loopback, socket.getLocalAddress());
            assertEquals(0x6A33, socket.getLocalPort());
        } finally {
            socket.close();
        }
    }
}
