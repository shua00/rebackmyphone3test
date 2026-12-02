package com.example.devicefinder;

import static org.junit.Assert.*;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class LanDispatchGateTest {
    private LanNetworkPath path(String iface, String address) throws Exception {
        return LanNetworkPath.localInterfaceCandidate(iface,
                (Inet4Address) InetAddress.getByName(address), 24,
                (Inet4Address) InetAddress.getByName("192.168.50.255"));
    }

    private static void await(CountDownLatch latch) throws Exception {
        assertTrue("timed out waiting for test coordination",
                latch.await(2, TimeUnit.SECONDS));
    }

    @Test public void pathWriteExcludesSamePathDispatchButNotOtherPaths() throws Exception {
        LanNetworkPath a = path("wlan0", "192.168.50.2");
        LanNetworkPath b = path("wlan1", "192.168.60.2");
        LanPathLifecycle lifecycle = new LanPathLifecycle("epoch-A");
        LanPathLifecycle.Reconciliation initial = lifecycle.reconcileCompletePlan(
                java.util.Arrays.asList(a, b));
        LanPathVersion va = initial.current.versionFor(a.identity());
        LanPathVersion vb = initial.current.versionFor(b.identity());
        LanPathResourceOwner oa = new LanPathResourceOwner(va, lifecycle);
        LanPathResourceOwner ob = new LanPathResourceOwner(vb, lifecycle);
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch writerEntered = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        CountDownLatch sameDispatchEntered = new CountDownLatch(1);
        try {
            Future<?> writer = pool.submit(() -> gate.withPathWrite(a.identity(), () -> {
                writerEntered.countDown();
                try { await(releaseWriter); }
                catch (Exception e) { throw new AssertionError(e); }
            }));
            await(writerEntered);

            AtomicBoolean sameDispatched = new AtomicBoolean(false);
            Future<Boolean> same = pool.submit(() -> gate.dispatch(va, oa, lifecycle,
                    () -> { sameDispatched.set(true); sameDispatchEntered.countDown(); }));
            assertFalse("same-path dispatch must remain blocked",
                    sameDispatchEntered.await(150, TimeUnit.MILLISECONDS));

            AtomicBoolean otherDispatched = new AtomicBoolean(false);
            assertTrue(gate.dispatch(vb, ob, lifecycle, () -> otherDispatched.set(true)));
            assertTrue("independent path should not be blocked", otherDispatched.get());

            releaseWriter.countDown();
            writer.get(2, TimeUnit.SECONDS);
            assertTrue(same.get(2, TimeUnit.SECONDS));
            assertTrue(sameDispatched.get());
        } finally {
            releaseWriter.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test public void serviceWriteExcludesDispatchUntilPublicationCompletes() throws Exception {
        LanNetworkPath path = path("wlan0", "192.168.50.2");
        LanPathLifecycle lifecycle = new LanPathLifecycle("epoch-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch writerEntered = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        CountDownLatch dispatchEntered = new CountDownLatch(1);
        try {
            Future<?> writer = pool.submit(() -> gate.closeService(() -> {
                writerEntered.countDown();
                try { await(releaseWriter); }
                catch (Exception e) { throw new AssertionError(e); }
            }));
            await(writerEntered);
            Future<Boolean> dispatch = pool.submit(() -> gate.dispatch(version, owner, lifecycle,
                    dispatchEntered::countDown));
            assertFalse(dispatchEntered.await(150, TimeUnit.MILLISECONDS));
            releaseWriter.countDown();
            writer.get(2, TimeUnit.SECONDS);
            assertFalse("dispatch must be rejected after service teardown publication",
                    dispatch.get(2, TimeUnit.SECONDS));
            assertEquals("closed service must never execute a queued dispatch",
                    1L, dispatchEntered.getCount());
        } finally {
            releaseWriter.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test public void serviceClosePermanentlyRejectsLaterDispatches() throws Exception {
        LanNetworkPath path = path("wlan0", "192.168.50.2");
        LanPathLifecycle lifecycle = new LanPathLifecycle("epoch-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        gate.closeService(() -> { });
        assertTrue(gate.isServiceClosed());
        assertFalse(gate.dispatch(version, owner, lifecycle, () -> fail("must not dispatch")));
    }

    @Test public void closedServiceRejectsLaterPathMutations() throws Exception {
        LanNetworkPath path = path("wlan0", "192.168.50.2");
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        gate.closeService(() -> { });
        AtomicBoolean mutated = new AtomicBoolean(false);
        gate.withPathWrite(path.identity(), () -> mutated.set(true));
        assertFalse("closed service must reject later path mutations", mutated.get());
    }

    @Test public void dispatchRejectsWrongEpochRetiredPathAndRevokedOwner() throws Exception {
        LanNetworkPath path = path("wlan0", "192.168.50.2");
        LanPathLifecycle lifecycle = new LanPathLifecycle("epoch-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        AtomicBoolean invoked = new AtomicBoolean(false);

        assertFalse(gate.dispatch(new LanPathVersion("epoch-B", path.identity(), 1L),
                owner, lifecycle, () -> invoked.set(true)));
        assertTrue(owner.revoke());
        assertFalse(gate.dispatch(version, owner, lifecycle, () -> invoked.set(true)));
        assertFalse(invoked.get());

        LanPathResourceOwner retiredOwner = new LanPathResourceOwner(version, lifecycle);
        lifecycle.reconcileCompletePlan(Collections.<LanNetworkPath>emptyList());
        assertFalse(gate.dispatch(version, retiredOwner, lifecycle, () -> invoked.set(true)));
        assertFalse(invoked.get());
    }

    @Test public void multiPathWriteExcludesEveryAffectedPathButLeavesOthersIndependent()
            throws Exception {
        LanNetworkPath a = path("wlan0", "192.168.50.2");
        LanNetworkPath b = path("wlan1", "192.168.60.2");
        LanNetworkPath c = path("wlan2", "192.168.70.2");
        LanPathLifecycle lifecycle = new LanPathLifecycle("epoch-A");
        LanPathLifecycle.Reconciliation initial = lifecycle.reconcileCompletePlan(
                Arrays.asList(a, b, c));
        LanPathVersion va = initial.current.versionFor(a.identity());
        LanPathVersion vc = initial.current.versionFor(c.identity());
        LanPathResourceOwner oa = new LanPathResourceOwner(va, lifecycle);
        LanPathResourceOwner oc = new LanPathResourceOwner(vc, lifecycle);
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch writerEntered = new CountDownLatch(1);
        CountDownLatch releaseWriter = new CountDownLatch(1);
        CountDownLatch affectedDispatchEntered = new CountDownLatch(1);
        try {
            Future<Boolean> writer = pool.submit(() -> gate.withPathWrites(
                    Arrays.asList(b.identity(), a.identity(), a.identity()), () -> {
                        writerEntered.countDown();
                        try { await(releaseWriter); }
                        catch (Exception e) { throw new AssertionError(e); }
                    }));
            await(writerEntered);

            Future<Boolean> affected = pool.submit(() -> gate.dispatch(va, oa, lifecycle,
                    affectedDispatchEntered::countDown));
            assertFalse("a path in the write set must remain blocked",
                    affectedDispatchEntered.await(150, TimeUnit.MILLISECONDS));

            AtomicBoolean independentDispatched = new AtomicBoolean(false);
            assertTrue(gate.dispatch(vc, oc, lifecycle,
                    () -> independentDispatched.set(true)));
            assertTrue("an unrelated path must remain dispatchable", independentDispatched.get());
            assertEquals("duplicate identities must share one lock", 3,
                    gate.trackedPathLockCountForTest());

            releaseWriter.countDown();
            assertTrue(writer.get(2, TimeUnit.SECONDS));
            assertTrue(affected.get(2, TimeUnit.SECONDS));
        } finally {
            releaseWriter.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test public void reversedMultiPathInputsUseOneLockOrderAndDoNotDeadlock() throws Exception {
        LanNetworkPath a = path("wlan0", "192.168.50.2");
        LanNetworkPath b = path("wlan1", "192.168.60.2");
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        try {
            Future<Boolean> first = pool.submit(() -> gate.withPathWrites(
                    Arrays.asList(a.identity(), b.identity()), () -> {
                        firstEntered.countDown();
                        try { await(releaseFirst); }
                        catch (Exception e) { throw new AssertionError(e); }
                    }));
            await(firstEntered);
            Future<Boolean> second = pool.submit(() -> gate.withPathWrites(
                    Arrays.asList(b.identity(), a.identity()), secondEntered::countDown));
            assertFalse("second writer must wait behind the same globally ordered lock set",
                    secondEntered.await(150, TimeUnit.MILLISECONDS));
            releaseFirst.countDown();
            assertTrue(first.get(2, TimeUnit.SECONDS));
            assertTrue(second.get(2, TimeUnit.SECONDS));
            assertEquals(2, gate.trackedPathLockCountForTest());
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

    @Test public void closedServiceRejectsMultiPathMutationWithoutPartialPublication()
            throws Exception {
        LanNetworkPath a = path("wlan0", "192.168.50.2");
        LanNetworkPath b = path("wlan1", "192.168.60.2");
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        gate.closeService(() -> { });
        AtomicBoolean mutated = new AtomicBoolean(false);
        assertFalse(gate.withPathWrites(Arrays.asList(a.identity(), b.identity()),
                () -> mutated.set(true)));
        assertFalse(mutated.get());
    }


    @Test public void pathRetirementPublicationWaitsForDispatchAndInvalidatesOldOwner()
            throws Exception {
        LanNetworkPath path = path("wlan0", "192.168.50.2");
        LanPathLifecycle lifecycle = new LanPathLifecycle("epoch-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch dispatchEntered = new CountDownLatch(1);
        CountDownLatch releaseDispatch = new CountDownLatch(1);
        AtomicBoolean mutationEntered = new AtomicBoolean(false);
        try {
            Future<Boolean> dispatch = pool.submit(() -> gate.dispatch(version, owner, lifecycle, () -> {
                dispatchEntered.countDown();
                await(releaseDispatch);
            }));
            await(dispatchEntered);
            Future<Boolean> mutation = pool.submit(() -> gate.withPathWrites(
                    Collections.singletonList(path.identity()), () -> {
                        mutationEntered.set(true);
                        lifecycle.reconcileCompletePlan(Collections.<LanNetworkPath>emptyList());
                        owner.revoke();
                    }));
            assertFalse("path retirement must wait for an in-flight dispatch",
                    mutationEntered.get());
            releaseDispatch.countDown();
            assertTrue(dispatch.get(2, TimeUnit.SECONDS));
            assertTrue(mutation.get(2, TimeUnit.SECONDS));
            assertFalse("the retired owner must not authorize a later dispatch",
                    gate.dispatch(version, owner, lifecycle, () -> fail("stale dispatch")));
        } finally {
            releaseDispatch.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }


    @Test public void pathGateLockTableHasTheSameHardLimitAsPathLifecycle() throws Exception {
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        java.util.List<LanPathIdentity> identities = new java.util.ArrayList<>();
        for (int i = 0; i < LanPathGenerationRegistry.MAX_TRACKED_PATHS; i++) {
            identities.add(new LanPathIdentity(
                    LanNetworkPath.Kind.LOCAL_INTERFACE_CANDIDATE, null, "if-" + i));
        }
        assertTrue(gate.withPathWrites(identities, () -> { }));
        assertEquals(LanPathGenerationRegistry.MAX_TRACKED_PATHS,
                gate.trackedPathLockCountForTest());

        LanPathIdentity overflow = new LanPathIdentity(
                LanNetworkPath.Kind.LOCAL_INTERFACE_CANDIDATE, null, "if-overflow");
        try {
            gate.withPathWrites(Collections.singletonList(overflow),
                    () -> fail("mutation must not run after the path lock capacity is exhausted"));
            fail("the gate must reject a 1025th distinct path identity");
        } catch (IllegalStateException expected) {
            assertEquals(LanPathGenerationRegistry.MAX_TRACKED_PATHS,
                    gate.trackedPathLockCountForTest());
        }
    }


    @Test public void serviceDestroyRejectsPathListenerPublicationQueuedBehindServiceGate()
            throws Exception {
        LanNetworkPath path = path("wlan0", "192.168.50.2");
        LanDispatchGate gate = new LanDispatchGate("epoch-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch destroyPublicationEntered = new CountDownLatch(1);
        CountDownLatch releaseDestroyPublication = new CountDownLatch(1);
        CountDownLatch pathPublicationEntered = new CountDownLatch(1);
        AtomicBoolean pathPublished = new AtomicBoolean(false);
        try {
            Future<?> destroy = pool.submit(() -> gate.closeService(() -> {
                destroyPublicationEntered.countDown();
                try { await(releaseDestroyPublication); }
                catch (Exception e) { throw new AssertionError(e); }
            }));
            await(destroyPublicationEntered);

            Future<Boolean> pathMutation = pool.submit(() -> gate.withPathWrites(
                    Collections.singletonList(path.identity()), () -> {
                        pathPublished.set(true);
                        pathPublicationEntered.countDown();
                    }));
            assertFalse("secondary listener publication must wait behind Service Destroy",
                    pathPublicationEntered.await(150, TimeUnit.MILLISECONDS));

            releaseDestroyPublication.countDown();
            destroy.get(2, TimeUnit.SECONDS);
            assertFalse("queued listener publication must be rejected after Service closes",
                    pathMutation.get(2, TimeUnit.SECONDS));
            assertFalse(pathPublished.get());
            assertTrue(gate.isServiceClosed());
        } finally {
            releaseDestroyPublication.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }


}
