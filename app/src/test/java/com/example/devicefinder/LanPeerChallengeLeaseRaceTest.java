package com.example.devicefinder;

import android.content.Context;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanPeerChallengeLeaseRaceTest {
    private static final String SERVICE_INSTANCE = "challenge-race-service-instance";
    private static final String PEER_ID = "challenge-race-peer";
    private static final String PEER_IP = "192.168.50.30";
    private static final int PEER_PORT = 8888;
    private static final String PATH_KEY = "challenge-race-path";
    private static final String DB_NAME = "lan_p2p_delivery.db";

    private Context context;
    private LanChatStore store;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB_NAME);
        store = new LanChatStore(context);
        store.getWritableDatabase();
    }

    @After public void tearDown() {
        if (store != null) store.closeStore();
        context.deleteDatabase(DB_NAME);
    }

    private static LanNetworkPath path() throws Exception {
        return LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.50.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.50.255"));
    }

    private static final class Fixture implements AutoCloseable {
        final LanNetworkPath path;
        final LanPathLifecycle lifecycle;
        final LanPathVersion version;
        final LanPathResourceOwner owner;
        final LanChatPathRegistry registry;
        final LanChatListenerRuntime runtime;
        final LanDispatchGate gate;
        final DatagramSocket socket;
        final LanChatListenerRuntime.Lease lease;
        final LanChatDispatchContext ingress;

        Fixture() throws Exception {
            path = path();
            lifecycle = new LanPathLifecycle("challenge-race-service-epoch");
            version = lifecycle.reconcileCompletePlan(Collections.singletonList(path))
                    .current.versionFor(path.identity());
            owner = new LanPathResourceOwner(version, lifecycle);
            registry = new LanChatPathRegistry();
            runtime = new LanChatListenerRuntime(registry);
            gate = new LanDispatchGate("challenge-race-service-epoch");
            socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
            lease = runtime.register(PATH_KEY, socket, version, owner);
            ingress = LanChatDispatchContext.capture(runtime, socket, PATH_KEY, lease.generation);
            if (ingress == null) throw new AssertionError("could not capture challenge ingress");
        }

        @Override public void close() { socket.close(); }
    }

    private void commitAuthenticatedPeer(Fixture f, long nowWall) {
        assertTrue("durable peer row must commit",
                store.upsertPeer(PEER_ID, "android", "android-main", "test-scope",
                        PEER_IP, PEER_PORT, nowWall, nowWall + 120_000L,
                        PATH_KEY, f.lease.generation, SERVICE_INSTANCE));
        long verifiedAt = android.os.SystemClock.elapsedRealtime();
        f.registry.recordVerifiedPeer(PEER_ID, PATH_KEY,
                new InetSocketAddress(PEER_IP, PEER_PORT),
                verifiedAt, verifiedAt + 120_000L, f.socket, f.lease.generation);
        assertTrue("durable route admission marker must commit",
                store.markPeerRouteRegistryAdmitted(PEER_ID, PEER_IP, PEER_PORT,
                        System.currentTimeMillis(), PATH_KEY, f.lease.generation, SERVICE_INSTANCE));
        assertEquals(1, f.registry.getFreshPeerRouteBindings(PEER_ID,
                android.os.SystemClock.elapsedRealtime() + 1L).size());
    }

    @Test public void revokeAfterFinalContextCheckCanRaceWithCompatibilityPromotionAndWaiterRelease()
            throws Exception {
        final Fixture f = new Fixture();
        final CountDownLatch finalCheckPassed = new CountDownLatch(1);
        final CountDownLatch allowPromotion = new CountDownLatch(1);
        final AtomicBoolean compatibilityCachePromoted = new AtomicBoolean(false);
        final AtomicBoolean waiterReleased = new AtomicBoolean(false);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            commitAuthenticatedPeer(f, System.currentTimeMillis());

            Thread challenge = new Thread(() -> {
                try {
                    // This is the production handler's final check before compatibility-cache
                    // promotion and CountDownLatch release.
                    if (!f.ingress.isCurrent()) return;
                    finalCheckPassed.countDown();
                    if (!allowPromotion.await(3, TimeUnit.SECONDS))
                        throw new AssertionError("promotion gate timed out");
                    compatibilityCachePromoted.set(true);
                    waiterReleased.set(true);
                } catch (Throwable t) { failure.set(t); }
            }, "challenge-final-promotion");
            challenge.start();

            assertTrue("challenge must pass final context check",
                    finalCheckPassed.await(3, TimeUnit.SECONDS));
            f.gate.withPathWrite(f.path.identity(), () -> {
                assertTrue(f.owner.revoke());
                assertTrue(f.runtime.remove(f.lease));
            });

            allowPromotion.countDown();
            challenge.join(3000L);
            assertFalse("challenge thread must terminate", challenge.isAlive());
            if (failure.get() != null) throw new AssertionError("challenge worker failed", failure.get());

            assertFalse(f.ingress.isCurrent());
            assertTrue("the captured final check did not reserve the Lease",
                    compatibilityCachePromoted.get());
            assertTrue("waiter release can occur after Listener retirement", waiterReleased.get());
            assertTrue("retired listener route must no longer be usable",
                    f.registry.getFreshPeerRouteBindings(PEER_ID,
                            android.os.SystemClock.elapsedRealtime() + 1L).isEmpty());
        } finally {
            allowPromotion.countDown();
            f.close();
        }
    }

    @Test public void revocationBeforePostStoreCheckPreventsRegistryAdmission()
            throws Exception {
        final Fixture f = new Fixture();
        try {
            assertTrue(store.upsertPeer(PEER_ID, "android", "android-main", "test-scope",
                    PEER_IP, PEER_PORT, System.currentTimeMillis(),
                    System.currentTimeMillis() + 120_000L, PATH_KEY,
                    f.lease.generation, SERVICE_INSTANCE));

            f.gate.withPathWrite(f.path.identity(), () -> {
                assertTrue(f.owner.revoke());
                assertTrue(f.runtime.remove(f.lease));
            });

            // Mirrors the production post-SQLite-commit ingress check.
            assertFalse(f.ingress.isCurrent());
            assertTrue("stale post-store context must not enter the path registry",
                    f.registry.getFreshPeerRouteBindings(PEER_ID,
                            android.os.SystemClock.elapsedRealtime() + 1L).isEmpty());
            assertFalse("durable row without registry admission is not an authorized cached route",
                    store.hasFreshVerifiedPeerRoute(PEER_ID, PEER_IP, PEER_PORT,
                            System.currentTimeMillis(), PATH_KEY, f.lease.generation, SERVICE_INSTANCE));
        } finally {
            f.close();
        }
    }
}
