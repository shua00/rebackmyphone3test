package com.example.devicefinder;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class LanChatListenerRetryBackoffTest {
    @Test
    public void initialFailureUsesExistingFiveSecondBaseDelay() {
        LanChatListenerRetryBackoff state = new LanChatListenerRetryBackoff();
        assertEquals(0, state.failureCount());
        assertEquals(5_000L, state.nextDelayMs());
    }

    @Test
    public void consecutiveFailuresIncreaseDelayAndRespectFiveMinuteCap() {
        LanChatListenerRetryBackoff state = new LanChatListenerRetryBackoff();

        assertEquals(1, state.recordFailure());
        assertEquals(15_000L, state.nextDelayMs());
        assertEquals(2, state.recordFailure());
        assertEquals(45_000L, state.nextDelayMs());
        assertEquals(3, state.recordFailure());
        assertEquals(135_000L, state.nextDelayMs());
        assertEquals(4, state.recordFailure());
        assertEquals(300_000L, state.nextDelayMs());
        state.recordFailure();
        assertEquals(300_000L, state.nextDelayMs());
    }

    @Test
    public void successfulListenerReadinessResetsFailureBudget() {
        LanChatListenerRetryBackoff state = new LanChatListenerRetryBackoff();
        state.recordFailure();
        state.recordFailure();

        assertEquals(2, state.failureCount());
        assertEquals(45_000L, state.nextDelayMs());

        state.markReady();

        assertEquals(0, state.failureCount());
        assertEquals(5_000L, state.nextDelayMs());
    }
}
