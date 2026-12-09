package com.example.devicefinder.diagnostics;

import org.junit.Test;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class DiagnosticExecutorTest {
    private DiagnosticRun.Metadata metadata() {
        return DiagnosticRun.Metadata.create(1000, "1.0", "abc123",
                "TestDevice", 34, "wifi", "SECURE", "sender");
    }

    /**
     * A Probe signals its own exit just before returning to DiagnosticExecutor's wrapper.
     * The process-wide worker slot is released only after that return, so wait for an actual
     * successful follow-up Probe rather than treating the inner latch as the release barrier.
     */
    private void awaitProbeWorkerSlotReleased() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3L);
        while (System.nanoTime() < deadline) {
            DiagnosticExecutor.TestCase sentinel = new DiagnosticExecutor.TestCase(
                    "slot_release_barrier", new DiagnosticExecutor.Probe() {
                public boolean isSupported() { return true; }
                public Map<String, Long> execute() { return Collections.emptyMap(); }
            }, 500L);
            DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                    Collections.singletonList(sentinel), 1, null, null);
            if (!"WORKER_BUSY".equals(run.cases.get(0).failureCode)) {
                assertTrue("sentinel Probe must pass once the prior worker slot is released",
                        run.isCompleteAndPassing());
                return;
            }
            Thread.sleep(5L);
        }
        fail("timed-out Probe worker exited but its process-wide slot was not released");
    }
    @Test public void executesSupportedProbeAndCollectsProgressAndMetrics() {
        AtomicInteger progress = new AtomicInteger();
        DiagnosticExecutor.TestCase probe = new DiagnosticExecutor.TestCase(
                "round_trip", new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() {
                LinkedHashMap<String, Long> metrics = new LinkedHashMap<>();
                metrics.put("rttMs", 15L);
                return metrics;
            }
        });
        DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                Collections.singletonList(probe), 1, () -> false,
                (result, completed, total) -> progress.set(completed));
        assertTrue(run.isCompleteAndPassing());
        assertEquals(1, progress.get());
        assertEquals(15L, (long) run.cases.get(0).metrics.get("rttMs"));
    }
    @Test public void unsupportedProbeIsSkippedNotPassed() {
        DiagnosticExecutor.TestCase unsupported = new DiagnosticExecutor.TestCase(
                "network", new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return false; }
            public Map<String, Long> execute() { fail("unsupported probe must not run"); return null; }
        });
        DiagnosticRun skipped = DiagnosticExecutor.execute(metadata(),
                Collections.singletonList(unsupported), 1, null, null);
        assertEquals(DiagnosticRun.Status.SKIPPED, skipped.cases.get(0).status);
        assertFalse(skipped.isCompleteAndPassing());
    }
    @Test public void cancellationHasItsOwnStatusAndIsNotSkipped() {
        DiagnosticRun cancelled = DiagnosticExecutor.execute(metadata(),
                Collections.singletonList(new DiagnosticExecutor.TestCase("cancelled",
                        new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() { fail("cancelled probe must not run"); return null; }
        })), 1, () -> true, null);
        assertEquals(DiagnosticRun.Status.CANCELLED, cancelled.cases.get(0).status);
        assertEquals(1, cancelled.count(DiagnosticRun.Status.CANCELLED));
        assertFalse(cancelled.isCompleteAndPassing());
    }
    @Test public void executionTimeoutIsEnforcedAndReportedSeparately() {
        DiagnosticExecutor.TestCase slow = new DiagnosticExecutor.TestCase("slow",
                new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() throws Exception {
                Thread.sleep(1000L);
                return Collections.emptyMap();
            }
        }, 30L);
        long started = System.nanoTime();
        DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                Collections.singletonList(slow), 1, null, null);
        long elapsed = (System.nanoTime() - started) / 1000000L;
        assertEquals(DiagnosticRun.Status.TIMEOUT, run.cases.get(0).status);
        assertTrue(elapsed < 500L);
        assertFalse(run.isCompleteAndPassing());
    }
    @Test public void timeoutReturnsBeforeProbeWorkerThatIgnoresInterruptExits() throws Exception {
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        CountDownLatch workerExited = new CountDownLatch(1);
        DiagnosticExecutor.TestCase ignoringInterrupt = new DiagnosticExecutor.TestCase(
                "ignores_interrupt", new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() {
                workerStarted.countDown();
                try {
                    while (true) {
                        try {
                            releaseWorker.await();
                            break;
                        } catch (InterruptedException ignored) {
                            // Deliberately model a Probe that does not cooperate with cancellation.
                        }
                    }
                    return Collections.emptyMap();
                } finally {
                    workerExited.countDown();
                }
            }
        }, 30L);
        try {
            DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                    Collections.singletonList(ignoringInterrupt), 1, null, null);
            assertEquals(DiagnosticRun.Status.TIMEOUT, run.cases.get(0).status);
            assertTrue(workerStarted.await(1, TimeUnit.SECONDS));
            assertEquals("caller returned while daemon Probe worker was still active",
                    1L, workerExited.getCount());
        } finally {
            // Always release the deliberately non-cooperative worker, even on assertion failure.
            releaseWorker.countDown();
            assertTrue("Probe worker did not exit after release",
                    workerExited.await(2, TimeUnit.SECONDS));
            awaitProbeWorkerSlotReleased();
        }
    }


    @Test public void nextProbeIsSkippedWhileTimedOutProbeWorkerIsStillRunning() throws Exception {
        CountDownLatch firstWorkerStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstWorker = new CountDownLatch(1);
        CountDownLatch firstWorkerExited = new CountDownLatch(1);
        AtomicInteger secondProbeExecutions = new AtomicInteger();
        DiagnosticExecutor.TestCase first = new DiagnosticExecutor.TestCase(
                "non_cooperative_first", new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() {
                firstWorkerStarted.countDown();
                try {
                    while (true) {
                        try {
                            releaseFirstWorker.await();
                            break;
                        } catch (InterruptedException ignored) {
                            // Deliberately keep running after the executor times out.
                        }
                    }
                    return Collections.emptyMap();
                } finally {
                    firstWorkerExited.countDown();
                }
            }
        }, 30L);
        DiagnosticExecutor.TestCase second = new DiagnosticExecutor.TestCase(
                "second", new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() {
                secondProbeExecutions.incrementAndGet();
                return Collections.emptyMap();
            }
        }, 1000L);
        try {
            DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                    Arrays.asList(first, second), 2, null, null);
            assertTrue(firstWorkerStarted.await(1, TimeUnit.SECONDS));
            assertEquals(DiagnosticRun.Status.TIMEOUT, run.cases.get(0).status);
            assertEquals(DiagnosticRun.Status.SKIPPED, run.cases.get(1).status);
            assertEquals("a still-running timed-out worker must block later Probe starts",
                    "WORKER_BUSY", run.cases.get(1).failureCode);
            assertEquals("second Probe must not start while the first worker remains alive",
                    0, secondProbeExecutions.get());
            assertEquals("only one non-cooperative worker may remain active",
                    1L, firstWorkerExited.getCount());
        } finally {
            releaseFirstWorker.countDown();
            assertTrue("first Probe worker did not exit after release",
                    firstWorkerExited.await(2, TimeUnit.SECONDS));
            awaitProbeWorkerSlotReleased();
        }
    }

    @Test public void exceptionsBecomeStableCodesWithoutLeakingExceptionMessages() {
        DiagnosticExecutor.TestCase timeout = new DiagnosticExecutor.TestCase(
                "socket", new DiagnosticExecutor.Probe() {
            public boolean isSupported() { return true; }
            public Map<String, Long> execute() throws Exception {
                throw new TimeoutException("contains private address 10.0.0.1");
            }
        });
        DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                Collections.singletonList(timeout), 1, null, null);
        assertEquals(DiagnosticRun.Status.TIMEOUT, run.cases.get(0).status);
        assertFalse(DiagnosticJsonReport.toJson(run).contains("10.0.0.1"));
    }
    @Test public void ioAndSecurityFailuresHaveDifferentStableCodes() {
        for (Exception failure : Arrays.asList(new IOException("socket"), new SecurityException("auth"))) {
            DiagnosticExecutor.TestCase probe = new DiagnosticExecutor.TestCase(
                    "case_" + failure.getClass().getSimpleName(),
                    new DiagnosticExecutor.Probe() {
                public boolean isSupported() { return true; }
                public Map<String, Long> execute() throws Exception { throw failure; }
            });
            DiagnosticRun run = DiagnosticExecutor.execute(metadata(),
                    Collections.singletonList(probe), 1, null, null);
            assertEquals(failure instanceof IOException ? "IO_FAILURE" : "SECURITY_REJECTED",
                    run.cases.get(0).failureCode);
        }
    }
}
