package com.example.devicefinder;

/** Shared predicate for deciding whether a primary UDP listener has a path-scoped ingress Lease. */
final class LanChatListenerPathFingerprintPolicy {
    private LanChatListenerPathFingerprintPolicy() {}

    static boolean requiresIngressLease(String fingerprint) {
        return fingerprint != null && !fingerprint.trim().isEmpty()
                && !"NO_WIFI".equals(fingerprint)
                && !"ERROR".equals(fingerprint)
                && !"UNAVAILABLE".equals(fingerprint);
    }
}
