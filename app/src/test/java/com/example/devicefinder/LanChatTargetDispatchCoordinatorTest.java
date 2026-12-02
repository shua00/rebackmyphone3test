package com.example.devicefinder;

import org.junit.Test;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.Assert.*;

public class LanChatTargetDispatchCoordinatorTest {
    private static final class State implements LanChatTargetDispatchCoordinator.TargetState {
        final AtomicBoolean finalAck = new AtomicBoolean();
        final AtomicBoolean fragmentZeroAck = new AtomicBoolean();
        public boolean isTargetAcked(String m, String p) { return finalAck.get(); }
        public boolean isTargetFragmentAcked(String m, String p, int i) { return i == 0 && fragmentZeroAck.get(); }
    }
    @Test public void finalAckSuppressesTheProductionDispatchSeam() throws Exception {
        State s = new State(); LanChatTargetDispatchCoordinator c = new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(), s);
        AtomicInteger sent = new AtomicInteger();
        c.runExclusive("m1", "p1", () -> { s.finalAck.set(true); return null; });
        assertFalse(c.dispatchIfPending("m1", "p1", -1, false, () -> { sent.incrementAndGet(); return true; }));
        assertEquals(0, sent.get());
    }
    @Test public void ackWaitsForOnlyCurrentDatagramThenBlocksNext() throws Exception {
        State s = new State(); LanChatTargetDispatchGate g = new LanChatTargetDispatchGate();
        LanChatTargetDispatchCoordinator c = new LanChatTargetDispatchCoordinator(g, s);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), ackStarted = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2); AtomicInteger sent = new AtomicInteger();
        try {
            Future<Boolean> send = pool.submit(() -> c.dispatchIfPending("m2","p1",-1,false,() -> {
                entered.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)); sent.incrementAndGet(); return true;
            }));
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            Future<?> ack = pool.submit(() -> { ackStarted.countDown(); return c.runExclusive("m2","p1",() -> { s.finalAck.set(true); return null; }); });
            assertTrue(ackStarted.await(5,TimeUnit.SECONDS));
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!g.hasQueuedWaitersForTest("m2","p1") && System.nanoTime()<deadline) Thread.yield();
            assertTrue(g.hasQueuedWaitersForTest("m2","p1"));
            release.countDown(); assertTrue(send.get(5,TimeUnit.SECONDS)); ack.get(5,TimeUnit.SECONDS);
            assertFalse(c.dispatchIfPending("m2","p1",-1,false,() -> { sent.incrementAndGet(); return true; }));
            assertEquals(1,sent.get());
        } finally { release.countDown(); pool.shutdownNow(); }
    }
    @Test public void fragmentAckSkipsOnlyThatFragmentAndAllowsCompletionProbe() throws Exception {
        State s=new State(); s.fragmentZeroAck.set(true);
        LanChatTargetDispatchCoordinator c=new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(),s);
        AtomicInteger sent=new AtomicInteger();
        assertFalse(c.dispatchIfPending("m3","p1",0,false,() -> { sent.incrementAndGet(); return true; }));
        assertTrue(c.dispatchIfPending("m3","p1",1,false,() -> { sent.incrementAndGet(); return true; }));
        assertTrue(c.dispatchIfPending("m3","p1",-1,true,() -> { sent.incrementAndGet(); return true; }));
        assertEquals(2,sent.get());
    }
    @Test public void finalAckStillBlocksCompletionProbe() throws Exception {
        State s = new State();
        s.finalAck.set(true);
        LanChatTargetDispatchCoordinator c =
                new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(), s);
        AtomicInteger sent = new AtomicInteger();
        assertFalse(c.dispatchIfPending("m5", "p1", -1, true,
                () -> { sent.incrementAndGet(); return true; }));
        assertEquals(0, sent.get());
    }

    @Test public void unreadableFragmentStateFailsClosedForThatFragment() throws Exception {
        LanChatTargetDispatchCoordinator.TargetState unreadable =
                new LanChatTargetDispatchCoordinator.TargetState() {
                    @Override public boolean isTargetAcked(String messageId, String peerId) {
                        return false;
                    }
                    @Override public boolean isTargetFragmentAcked(
                            String messageId, String peerId, int fragmentIndex) {
                        return true; // LanChatStore uses true for missing/malformed/unreadable state.
                    }
                };
        LanChatTargetDispatchCoordinator c =
                new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(), unreadable);
        AtomicInteger sent = new AtomicInteger();
        assertFalse(c.dispatchIfPending("m6", "p1", 3, false,
                () -> { sent.incrementAndGet(); return true; }));
        assertEquals(0, sent.get());
    }

    @Test public void unrelatedTargetsRemainIndependent() throws Exception {
        LanChatTargetDispatchCoordinator c=new LanChatTargetDispatchCoordinator(new LanChatTargetDispatchGate(),new State());
        CountDownLatch both=new CountDownLatch(2), release=new CountDownLatch(1);
        ExecutorService pool=Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> a=pool.submit(() -> c.dispatchIfPending("m4","a",-1,false,() -> { both.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)); return true; }));
            Future<Boolean> b=pool.submit(() -> c.dispatchIfPending("m4","b",-1,false,() -> { both.countDown(); assertTrue(release.await(5,TimeUnit.SECONDS)); return true; }));
            assertTrue(both.await(5,TimeUnit.SECONDS)); release.countDown(); assertTrue(a.get(5,TimeUnit.SECONDS)); assertTrue(b.get(5,TimeUnit.SECONDS));
        } finally { release.countDown(); pool.shutdownNow(); }
    }
}
