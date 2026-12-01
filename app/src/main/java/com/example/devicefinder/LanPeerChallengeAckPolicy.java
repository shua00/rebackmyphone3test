package com.example.devicefinder;

import java.net.InetAddress;
import java.net.InetSocketAddress;

/** Pure admission decision for a response to an outstanding LAN peer challenge. */
final class LanPeerChallengeAckPolicy {
    enum Rejection {
        ACCEPT,
        NO_LIVE_INGRESS,
        UNKNOWN_OR_EXPIRED_NONCE,
        CHALLENGE_INGRESS_MISSING,
        CHALLENGE_PATH_MISMATCH,
        STALE_INGRESS,
        EMPTY_PEER_ID,
        SELF_PEER,
        INVALID_SOURCE_PORT,
        DIRECTED_PEER_MISMATCH,
        DIRECTED_ENDPOINT_MISMATCH
    }

    private LanPeerChallengeAckPolicy() { }

    static Rejection evaluate(boolean hasLiveIngress, boolean hasPendingChallenge,
            boolean hasChallengeIngress, boolean challengeIngressMatches, boolean ingressCurrent,
            String senderPeerId, String localPeerId, int sourcePort,
            String expectedPeerId, InetSocketAddress expectedEndpoint, InetAddress sourceAddress) {
        if (!hasLiveIngress) return Rejection.NO_LIVE_INGRESS;
        if (!hasPendingChallenge) return Rejection.UNKNOWN_OR_EXPIRED_NONCE;
        if (!hasChallengeIngress) return Rejection.CHALLENGE_INGRESS_MISSING;
        if (!challengeIngressMatches) return Rejection.CHALLENGE_PATH_MISMATCH;
        if (!ingressCurrent) return Rejection.STALE_INGRESS;
        if (senderPeerId == null || senderPeerId.isEmpty()) return Rejection.EMPTY_PEER_ID;
        if (senderPeerId.equals(localPeerId)) return Rejection.SELF_PEER;
        if (!(sourcePort == 8888 || sourcePort == 8887 || sourcePort == 8889 || sourcePort == 8890))
            return Rejection.INVALID_SOURCE_PORT;
        if (expectedPeerId == null) {
            return expectedEndpoint == null ? Rejection.ACCEPT : Rejection.DIRECTED_ENDPOINT_MISMATCH;
        }
        if (!expectedPeerId.equals(senderPeerId)) return Rejection.DIRECTED_PEER_MISMATCH;
        if (expectedEndpoint == null || sourceAddress == null
                || !expectedEndpoint.getAddress().equals(sourceAddress)
                || expectedEndpoint.getPort() != sourcePort)
            return Rejection.DIRECTED_ENDPOINT_MISMATCH;
        return Rejection.ACCEPT;
    }
}
