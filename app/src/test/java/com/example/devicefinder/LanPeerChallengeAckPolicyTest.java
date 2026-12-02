package com.example.devicefinder;

import static org.junit.Assert.assertEquals;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import org.junit.Test;

public class LanPeerChallengeAckPolicyTest {
    private static InetAddress address(String value) throws Exception {
        return InetAddress.getByName(value);
    }

    private static LanPeerChallengeAckPolicy.Rejection evaluate(
            boolean live, boolean pending, boolean ingress, boolean matches, boolean current,
            String peer, int port, String expectedPeer, InetSocketAddress expectedEndpoint,
            InetAddress source) {
        return LanPeerChallengeAckPolicy.evaluate(live, pending, ingress, matches, current,
                peer, "local-peer", port, expectedPeer, expectedEndpoint, source);
    }

    @Test public void acceptsBroadcastChallengeFromAnyValidPeerOnTheCapturedPath() throws Exception {
        assertEquals(LanPeerChallengeAckPolicy.Rejection.ACCEPT,
                evaluate(true, true, true, true, true, "peer-a", 8888,
                        null, null, address("192.168.1.20")));
    }

    @Test public void acceptsOnlyExactDirectedPeerAndEndpoint() throws Exception {
        InetSocketAddress expected = new InetSocketAddress(address("192.168.1.20"), 8889);
        assertEquals(LanPeerChallengeAckPolicy.Rejection.ACCEPT,
                evaluate(true, true, true, true, true, "peer-a", 8889,
                        "peer-a", expected, address("192.168.1.20")));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.DIRECTED_PEER_MISMATCH,
                evaluate(true, true, true, true, true, "peer-b", 8889,
                        "peer-a", expected, address("192.168.1.20")));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.DIRECTED_ENDPOINT_MISMATCH,
                evaluate(true, true, true, true, true, "peer-a", 8889,
                        "peer-a", expected, address("192.168.1.21")));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.DIRECTED_ENDPOINT_MISMATCH,
                evaluate(true, true, true, true, true, "peer-a", 8888,
                        "peer-a", expected, address("192.168.1.20")));
    }

    @Test public void reportsPathAndLifecycleRejectionReasonsInOrder() {
        assertEquals(LanPeerChallengeAckPolicy.Rejection.NO_LIVE_INGRESS,
                evaluate(false, true, true, true, true, "peer-a", 8888, null, null, null));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.UNKNOWN_OR_EXPIRED_NONCE,
                evaluate(true, false, true, true, true, "peer-a", 8888, null, null, null));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.CHALLENGE_INGRESS_MISSING,
                evaluate(true, true, false, false, true, "peer-a", 8888, null, null, null));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.CHALLENGE_PATH_MISMATCH,
                evaluate(true, true, true, false, true, "peer-a", 8888, null, null, null));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.STALE_INGRESS,
                evaluate(true, true, true, true, false, "peer-a", 8888, null, null, null));
    }

    @Test public void rejectsInvalidPeerIdentityAndServicePort() throws Exception {
        assertEquals(LanPeerChallengeAckPolicy.Rejection.EMPTY_PEER_ID,
                evaluate(true, true, true, true, true, "", 8888, null, null, address("192.168.1.20")));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.SELF_PEER,
                evaluate(true, true, true, true, true, "local-peer", 8888, null, null, address("192.168.1.20")));
        assertEquals(LanPeerChallengeAckPolicy.Rejection.INVALID_SOURCE_PORT,
                evaluate(true, true, true, true, true, "peer-a", 9999, null, null, address("192.168.1.20")));
    }
}
