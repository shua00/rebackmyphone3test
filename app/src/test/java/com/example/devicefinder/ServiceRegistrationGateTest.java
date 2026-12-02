package com.example.devicefinder;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ServiceRegistrationGateTest {
    // Deterministic concurrency contract for TrackingService registration vs teardown.
    @Test
    public void registrationStartedFirstMustFinishBeforeCloseReturns() throws Exception {
        ServiceRegistrationGate gate = new ServiceRegistrationGate();
        CountDownLatch registrationEntered = new CountDownLatch(1);
        CountDownLatch allowRegistrationToFinish = new CountDownLatch(1);
        CountDownLatch closeReturned = new CountDownLatch(1);
        AtomicBoolean registrationCompleted = new AtomicBoolean(false);

        Thread registration = new Thread(() -> gate.runIfOpen(() -> {
            registrationEntered.countDown();
            try {
                if (!allowRegistrationToFinish.await(2, TimeUnit.SECONDS)) {
                    throw new AssertionError("registration barrier timed out");
                }
                registrationCompleted.set(true);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }));
        registration.start();
        assertTrue(registrationEntered.await(2, TimeUnit.SECONDS));

        Thread closer = new Thread(() -> {
            gate.close();
            closeReturned.countDown();
        });
        closer.start();

        assertFalse("close must wait for an in-flight registration",
                closeReturned.await(100, TimeUnit.MILLISECONDS));
        allowRegistrationToFinish.countDown();
        assertTrue(closeReturned.await(2, TimeUnit.SECONDS));
        registration.join(2000);
        closer.join(2000);
        assertTrue(registrationCompleted.get());
        assertTrue(gate.isClosed());
    }

    @Test
    public void registrationAfterCloseIsRejectedWithoutRunning() {
        ServiceRegistrationGate gate = new ServiceRegistrationGate();
        AtomicInteger registrations = new AtomicInteger();

        gate.close();

        assertFalse(gate.runIfOpen(registrations::incrementAndGet));
        assertEquals(0, registrations.get());
    }

    @Test
    public void closeIsIdempotent() {
        ServiceRegistrationGate gate = new ServiceRegistrationGate();
        gate.close();
        gate.close();

        assertTrue(gate.isClosed());
        assertFalse(gate.runIfOpen(() -> { }));
    }
}
