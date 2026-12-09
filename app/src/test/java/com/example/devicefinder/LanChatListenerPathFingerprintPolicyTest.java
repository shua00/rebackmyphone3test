package com.example.devicefinder;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LanChatListenerPathFingerprintPolicyTest {
    @Test
    public void unavailablePathSentinelsDoNotRequireIngressLease() {
        assertFalse(LanChatListenerPathFingerprintPolicy.requiresIngressLease(null));
        assertFalse(LanChatListenerPathFingerprintPolicy.requiresIngressLease(""));
        assertFalse(LanChatListenerPathFingerprintPolicy.requiresIngressLease("   "));
        assertFalse(LanChatListenerPathFingerprintPolicy.requiresIngressLease("NO_WIFI"));
        assertFalse(LanChatListenerPathFingerprintPolicy.requiresIngressLease("ERROR"));
        assertFalse(LanChatListenerPathFingerprintPolicy.requiresIngressLease("UNAVAILABLE"));
    }

    @Test
    public void realPathFingerprintRequiresIngressLease() {
        assertTrue(LanChatListenerPathFingerprintPolicy.requiresIngressLease(
                "100|wlan0|192.168.1.83/24"));
    }
}
