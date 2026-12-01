package com.example.devicefinder;

/**
 * Bounded exponential backoff for one primary LAN chat Listener lifecycle.
 *
 * The failure budget is reset only after the exact ingress Lease is captured and
 * validated, not merely when the UDP Socket is published.
 */
final class LanChatListenerRetryBackoff {
    private static final long INITIAL_DELAY_MS = 5_000L;
    private static final long MAX_DELAY_MS = 300_000L;
    private static final int MAX_EXPONENT = 4;
    private static final int MULTIPLIER = 3;

    private int consecutiveFailures;

    synchronized int recordFailure() {
        if (consecutiveFailures < Integer.MAX_VALUE) {
            consecutiveFailures++;
        }
        return consecutiveFailures;
    }

    synchronized void markReady() {
        consecutiveFailures = 0;
    }

    synchronized int failureCount() {
        return consecutiveFailures;
    }

    synchronized long nextDelayMs() {
        long delay = INITIAL_DELAY_MS;
        int exponent = Math.min(consecutiveFailures, MAX_EXPONENT);
        for (int i = 0; i < exponent; i++) {
            delay = Math.min(MAX_DELAY_MS, delay * MULTIPLIER);
        }
        return delay;
    }
}
