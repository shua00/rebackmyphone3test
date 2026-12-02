package com.example.devicefinder;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class LanChatTargetDispatchGateTest {

    @Test
    public void committedAckBeforeDispatchPreventsDatagramInsideSharedTargetGate() throws Exception {
        LanChatTargetDispatchGate gate = new LanChatTargetDispatchGate();
        AtomicBoolean acked = new AtomicBoolean(false);
        AtomicInteger datagrams = new AtomicInteger();

        gate.runExclusive("message-1", "peer-a", () -> {
            acked.set(true); // Same critical section as the production ACK ledger commit.
            return null;
        });

        boolean dispatched = gate.runExclusive("message-1", "peer-a", () -> {
            if (acked.get()) return false; // Production dispatch must recheck after gate entry.
            datagrams.incrementAndGet();
            return true;
        });

        assertFalse(dispatched);
        assertEquals(0, datagrams.get());
        assertEquals(0, gate.activeEntryCountForTest());
    }

    @Test
    public void ackWaitsOnlyForCurrentDatagramAndThenBlocksNextDispatch() throws Exception {
        LanChatTargetDispatchGate gate = new LanChatTargetDispatchGate();
        AtomicBoolean acked = new AtomicBoolean(false);
        AtomicInteger datagrams = new AtomicInteger();
        CountDownLatch firstDatagramEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstDatagram = new CountDownLatch(1);
        CountDownLatch ackThreadStarted = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> firstSend = workers.submit(() -> gate.runExclusive(
                    "message-2", "peer-a", () -> {
                        if (acked.get()) return false;
                        firstDatagramEntered.countDown();
                        assertTrue(releaseFirstDatagram.await(5, TimeUnit.SECONDS));
                        datagrams.incrementAndGet();
                        return true;
                    }));
            assertTrue(firstDatagramEntered.await(5, TimeUnit.SECONDS));

            Future<?> ack = workers.submit(() -> {
                ackThreadStarted.countDown();
                return gate.runExclusive("message-2", "peer-a", () -> {
                    acked.set(true);
                    return null;
                });
            });
            assertTrue(ackThreadStarted.await(5, TimeUnit.SECONDS));
            long queueDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!gate.hasQueuedWaitersForTest("message-2", "peer-a")
                    && System.nanoTime() < queueDeadline) {
                Thread.yield();
            }
            assertTrue("ACK must be queued behind the in-flight datagram",
                    gate.hasQueuedWaitersForTest("message-2", "peer-a"));

            releaseFirstDatagram.countDown();
            assertTrue(firstSend.get(5, TimeUnit.SECONDS));
            ack.get(5, TimeUnit.SECONDS);

            boolean nextSend = gate.runExclusive("message-2", "peer-a", () -> {
                if (acked.get()) return false;
                datagrams.incrementAndGet();
                return true;
            });
            assertFalse(nextSend);
            assertEquals(1, datagrams.get());
            assertEquals(0, gate.activeEntryCountForTest());
        } finally {
            releaseFirstDatagram.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    public void differentTargetsCanDispatchConcurrently() throws Exception {
        LanChatTargetDispatchGate gate = new LanChatTargetDispatchGate();
        CountDownLatch bothEntered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            Future<?> a = workers.submit(() -> gate.runExclusive("message-3", "peer-a", () -> {
                bothEntered.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
                return null;
            }));
            Future<?> b = workers.submit(() -> gate.runExclusive("message-3", "peer-b", () -> {
                bothEntered.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
                return null;
            }));
            assertTrue("unrelated targets must not share a lock",
                    bothEntered.await(5, TimeUnit.SECONDS));
            release.countDown();
            a.get(5, TimeUnit.SECONDS);
            b.get(5, TimeUnit.SECONDS);
            assertEquals(0, gate.activeEntryCountForTest());
        } finally {
            release.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    public void entryIsReclaimedAfterOperationThrows() throws Exception {
        LanChatTargetDispatchGate gate = new LanChatTargetDispatchGate();
        boolean threw = false;
        try {
            gate.runExclusive("message-4", "peer-a", () -> {
                throw new IllegalStateException("expected test failure");
            });
        } catch (IllegalStateException expected) {
            threw = true;
            assertEquals("expected test failure", expected.getMessage());
        }
        assertTrue("operation must actually throw", threw);
        assertEquals(0, gate.activeEntryCountForTest());
    }
}
