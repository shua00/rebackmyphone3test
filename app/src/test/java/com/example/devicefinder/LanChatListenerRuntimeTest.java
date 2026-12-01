package com.example.devicefinder;

import org.junit.Test;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.List;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class LanChatListenerRuntimeTest {
    private static DatagramSocket socket() throws Exception {
        return new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
    }

    @Test public void socketLookupUsesExactLeaseIdentityAcrossReplacementAndRemoval() throws Exception {
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        String path = "sta|192.168.1.2/24";
        DatagramSocket oldSocket = socket(), newSocket = socket();
        try {
            LanChatListenerRuntime.Lease oldLease = runtime.register(path, oldSocket, 1L);
            assertSame(oldLease, runtime.getBySocket(oldSocket));
            LanChatListenerRuntime.Lease newLease = runtime.register(path, newSocket, 2L);
            assertNull(runtime.getBySocket(oldSocket));
            assertSame(newLease, runtime.getBySocket(newSocket));
            assertFalse(runtime.isCurrent(oldLease));
            assertTrue(runtime.isCurrent(newLease));
            assertTrue(oldLease.resourceLeaseId != newLease.resourceLeaseId);
            assertFalse(runtime.remove(oldLease));
            assertSame(newLease, runtime.getBySocket(newSocket));
            assertTrue(runtime.remove(newLease));
            assertNull(runtime.getBySocket(newSocket));
        } finally {
            oldSocket.close();
            newSocket.close();
        }
    }

    @Test public void oneSocketCannotBeIndexedAsTwoDifferentPathLeases() throws Exception {
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        DatagramSocket socket = socket();
        try {
            LanChatListenerRuntime.Lease lease = runtime.register("sta|192.168.1.2/24", socket, 3L);
            try {
                runtime.register("ap|192.168.43.1/24", socket, 4L);
                fail("one socket must not ambiguously identify two path leases");
            } catch (IllegalArgumentException expected) { }
            assertSame(lease, runtime.getBySocket(socket));
            assertTrue(runtime.isCurrent(lease));
            assertEquals(1, runtime.listenerCount());
            assertEquals(1, runtime.snapshot().size());
        } finally {
            socket.close();
        }
    }

    @Test public void registrationRejectsUnboundOrInvalidListenerInputs() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket unbound = new DatagramSocket(null);
        try {
            try {
                runtime.register("sta|192.168.1.2/24", unbound, 1L);
                fail("unbound sockets must never become listener leases");
            } catch (IllegalArgumentException expected) { }
            assertEquals(0, runtime.listenerCount());
            assertEquals(0, registry.listenerCount());
            try {
                runtime.register(" ", unbound, 1L);
                fail("empty path identity must be rejected");
            } catch (IllegalArgumentException expected) { }
        } finally {
            unbound.close();
        }
    }

    @Test public void onePathRegistersOneLeaseWithoutBackgroundRuntime() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket socket = socket();
        try {
            LanChatListenerRuntime.Lease lease = runtime.register("sta|192.168.1.2/24", socket, 4L);
            assertSame(lease, runtime.get("sta|192.168.1.2/24"));
            assertTrue(runtime.isCurrent(lease));
            assertEquals(1, runtime.listenerCount());
            assertEquals(1, registry.listenerCount());
            assertEquals(1, runtime.snapshot().size());
        } finally {
            socket.close();
        }
    }

    @Test public void independentPathsOwnIndependentSocketsAndGenerations() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket sta = socket(), ap = socket();
        try {
            LanChatListenerRuntime.Lease staLease =
                    runtime.register("sta|192.168.1.2/24", sta, 10L);
            LanChatListenerRuntime.Lease apLease =
                    runtime.register("ap|192.168.43.1/24", ap, 20L);
            assertEquals(2, runtime.listenerCount());
            assertSame(sta, runtime.get(staLease.pathFingerprint).socket);
            assertSame(ap, runtime.get(apLease.pathFingerprint).socket);
            assertTrue(runtime.isCurrent(staLease));
            assertTrue(runtime.isCurrent(apLease));
        } finally {
            sta.close();
            ap.close();
        }
    }

    @Test public void staleLeaseCannotRemoveReplacementOnSamePath() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket oldSocket = socket(), newSocket = socket();
        try {
            LanChatListenerRuntime.Lease oldLease =
                    runtime.register("sta|192.168.1.2/24", oldSocket, 30L);
            LanChatListenerRuntime.Lease newLease =
                    runtime.register("sta|192.168.1.2/24", newSocket, 31L);
            assertFalse(runtime.remove(oldLease));
            assertTrue(runtime.isCurrent(newLease));
            assertFalse(runtime.isCurrent(oldLease));
            assertSame(newSocket, runtime.get(newLease.pathFingerprint).socket);
            assertEquals(1, registry.listenerCount());
        } finally {
            oldSocket.close();
            newSocket.close();
        }
    }

    @Test public void removingOnePathLeavesOtherPathAndItsLeaseCurrent() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket sta = socket(), ap = socket();
        try {
            LanChatListenerRuntime.Lease staLease =
                    runtime.register("sta|192.168.1.2/24", sta, 40L);
            LanChatListenerRuntime.Lease apLease =
                    runtime.register("ap|192.168.43.1/24", ap, 41L);
            assertTrue(runtime.remove(apLease));
            assertFalse(runtime.isCurrent(apLease));
            assertTrue(runtime.isCurrent(staLease));
            assertEquals(1, runtime.listenerCount());
            assertEquals(1, registry.listenerCount());
        } finally {
            sta.close();
            ap.close();
        }
    }

    @Test public void externalPathInvalidationCanRetireTheStaleRuntimeLease() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket socket = socket();
        try {
            LanChatListenerRuntime.Lease lease =
                    runtime.register("ap|192.168.43.1/24", socket, 49L);
            registry.invalidatePath(lease.pathFingerprint);
            assertFalse(runtime.isCurrent(lease));
            assertFalse(runtime.remove(lease));
            assertEquals(0, runtime.listenerCount());
        } finally {
            socket.close();
        }
    }

    @Test public void receiveLoopInstancesAreOwnedIndependentlyByPath() {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        LanChatListenerInstance sta =
                new LanChatListenerInstance("sta|192.168.1.2/24", 60L);
        LanChatListenerInstance ap =
                new LanChatListenerInstance("ap|192.168.43.1/24", 61L);
        assertTrue(runtime.installInstance(sta));
        assertTrue(runtime.installInstance(ap));
        assertEquals(2, runtime.instanceCount());
        assertSame(sta, runtime.getInstance(sta.pathFingerprint));
        assertSame(ap, runtime.getInstance(ap.pathFingerprint));
        assertTrue(runtime.removeInstance(ap));
        assertFalse(runtime.removeInstance(ap));
        assertSame(sta, runtime.getInstance(sta.pathFingerprint));
        assertEquals(1, runtime.instanceCount());
    }

    @Test public void staleReceiveLoopCannotRemoveReplacementForSamePath() {
        LanChatListenerRuntime runtime =
                new LanChatListenerRuntime(new LanChatPathRegistry());
        String path = "ap|192.168.43.1/24";
        LanChatListenerInstance oldInstance = new LanChatListenerInstance(path, 70L);
        LanChatListenerInstance newInstance = new LanChatListenerInstance(path, 71L);
        assertTrue(runtime.installInstance(oldInstance));
        assertFalse(runtime.installInstance(newInstance));
        assertTrue(runtime.removeInstance(oldInstance));
        assertTrue(runtime.installInstance(newInstance));
        assertFalse(runtime.removeInstance(oldInstance));
        assertSame(newInstance, runtime.getInstance(path));
        assertEquals(1, runtime.instanceCount());
    }

    @Test public void receiveLoopInstanceSnapshotIsImmutable() {
        LanChatListenerRuntime runtime =
                new LanChatListenerRuntime(new LanChatPathRegistry());
        assertTrue(runtime.instanceSnapshot().isEmpty());
        assertTrue(runtime.installInstance(
                new LanChatListenerInstance("sta|192.168.1.2/24", 80L)));
        List<LanChatListenerInstance> snapshot = runtime.instanceSnapshot();
        try {
            snapshot.clear();
            fail("instance snapshot must be immutable");
        } catch (UnsupportedOperationException expected) { }
    }

    @Test public void simultaneousPathFailureAllowsOnlyRecoveredPathToRejoin() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        String staPath = "sta|192.168.1.2/24";
        String apPath = "ap|192.168.43.1/24";
        DatagramSocket oldSta = socket(), oldAp = socket();
        try {
            LanChatListenerRuntime.Lease oldStaLease = runtime.register(staPath, oldSta, 90L);
            LanChatListenerRuntime.Lease oldApLease = runtime.register(apPath, oldAp, 90L);

            // Both listeners fail and release independently.
            oldSta.close();
            oldAp.close();
            assertTrue(runtime.remove(oldStaLease));
            assertTrue(runtime.remove(oldApLease));
            assertEquals(0, runtime.listenerCount());
            assertEquals(0, registry.listenerCount());

            // Only STA recovers. AP remains unavailable and must not be fabricated.
            DatagramSocket recoveredSta = socket();
            try {
                LanChatListenerRuntime.Lease recoveredStaLease =
                        runtime.register(staPath, recoveredSta, 91L);
                assertTrue(runtime.isCurrent(recoveredStaLease));
                assertNull(runtime.get(apPath));
                assertEquals(1, runtime.listenerCount());
                assertEquals(1, registry.listenerCount());

                // A delayed finally from the old STA generation cannot retire the new lease.
                assertFalse(runtime.remove(oldStaLease));
                assertTrue(runtime.isCurrent(recoveredStaLease));
                assertSame(recoveredSta, runtime.get(staPath).socket);
            } finally {
                recoveredSta.close();
            }
        } finally {
            oldSta.close();
            oldAp.close();
        }
    }

    @Test public void generationHandoffOnOnePathDoesNotDisturbHealthyOtherPath() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        String staPath = "sta|192.168.1.2/24";
        String apPath = "ap|192.168.43.1/24";
        DatagramSocket oldSta = socket(), ap = socket(), newSta = socket();
        try {
            LanChatListenerRuntime.Lease oldStaLease = runtime.register(staPath, oldSta, 100L);
            LanChatListenerRuntime.Lease apLease = runtime.register(apPath, ap, 100L);
            assertTrue(runtime.remove(oldStaLease));
            LanChatListenerRuntime.Lease newStaLease = runtime.register(staPath, newSta, 101L);

            assertFalse(runtime.remove(oldStaLease));
            assertTrue(runtime.isCurrent(newStaLease));
            assertTrue(runtime.isCurrent(apLease));
            assertEquals(2, runtime.listenerCount());
            assertEquals(2, registry.listenerCount());
        } finally {
            oldSta.close();
            ap.close();
            newSta.close();
        }
    }

    @Test public void snapshotIsImmutableAndEmptySnapshotIsShared() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        assertSame(runtime.snapshot(), runtime.snapshot());
        DatagramSocket socket = socket();
        try {
            runtime.register("sta|192.168.1.2/24", socket, 50L);
            List<LanChatListenerRuntime.Lease> snapshot = runtime.snapshot();
            try {
                snapshot.clear();
                fail("snapshot must be immutable");
            } catch (UnsupportedOperationException expected) { }
        } finally {
            socket.close();
        }
    }

    @Test public void versionedListenerInstanceAndLeaseRetainCompletePathVersion() throws Exception {
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255")).identity();
        LanPathGenerationRegistry generations = new LanPathGenerationRegistry("service-epoch-A");
        LanPathVersion version = generations.currentOrCreate(identity);
        String path = "compat-path-key";
        LanChatListenerInstance instance = new LanChatListenerInstance(path, version);
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket socket = socket();
        try {
            LanChatListenerRuntime.Lease lease = runtime.register(path, socket, version);
            assertSame(version, instance.pathVersion);
            assertSame(version, lease.pathVersion);
            assertSame(version, lease.registryListener.pathVersion);
            assertTrue(instance.belongsTo(version));
            assertTrue(runtime.isCurrent(lease));
            assertTrue(generations.isCurrent(lease.pathVersion));
        } finally {
            socket.close();
        }
    }

    @Test public void instanceLeaseAndRegistryShareOneOwnerAndRevokeTogether() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-owner-A");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        String fingerprint = "owner-shared-path";
        LanChatListenerInstance instance =
                new LanChatListenerInstance(fingerprint, version, owner);
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket socket = socket();
        try {
            LanChatListenerRuntime.Lease lease = runtime.register(fingerprint, socket, version, owner);
            assertSame(owner, instance.resourceOwner);
            assertSame(owner, lease.resourceOwner);
            assertSame(owner, lease.registryListener.resourceOwner);
            assertSame(lease.registryListener, registry.getListener(fingerprint));
            assertTrue(runtime.isCurrent(lease));
            assertTrue(lease.registryListener.isUsable());
            registry.recordVerifiedPeer("peer-owner", fingerprint,
                    new java.net.InetSocketAddress(InetAddress.getByName("192.168.1.3"), 8888),
                    100L, 200L);
            LanChatPathRegistry.RouteBinding binding =
                    registry.getFreshPeerRouteBinding("peer-owner", fingerprint, 101L);
            assertNotNull(binding);
            assertTrue(registry.isCurrentBinding(binding));
            assertTrue(binding.isCurrentAndUsable());

            assertTrue(owner.revoke());
            assertFalse(runtime.isCurrent(lease));
            assertFalse(lease.registryListener.isUsable());
            assertFalse(registry.isCurrentBinding(binding));
            assertFalse(binding.isCurrentAndUsable());
        } finally {
            socket.close();
        }
    }

    @Test public void samePathVersionCanReplaceOwnerWithoutPromotingOldLease() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-owner-B");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner oldOwner = new LanPathResourceOwner(version, lifecycle);
        LanPathResourceOwner newOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        String fingerprint = "same-path-version";
        DatagramSocket oldSocket = socket(), newSocket = socket();
        try {
            LanChatListenerRuntime.Lease oldLease =
                    runtime.register(fingerprint, oldSocket, version, oldOwner);
            assertTrue(oldOwner.revoke());
            LanChatListenerRuntime.Lease newLease =
                    runtime.register(fingerprint, newSocket, version, newOwner);
            assertFalse(runtime.isCurrent(oldLease));
            assertTrue(runtime.isCurrent(newLease));
            assertSame(newOwner, newLease.registryListener.resourceOwner);
            assertSame(newSocket, registry.getListener(fingerprint).socket);
        } finally {
            oldSocket.close();
            newSocket.close();
        }
    }

    @Test public void revokedOwnerCannotConstructListenerInstance() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-owner-G");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        assertTrue(owner.revoke());
        try {
            new LanChatListenerInstance("revoked-instance", version, owner);
            fail("a revoked resource owner must be rejected at construction");
        } catch (IllegalArgumentException expected) { }
    }

    @Test public void primaryCompatibilityCounterDoesNotReplacePathGeneration() throws Exception {
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255")).identity();
        LanPathVersion version = new LanPathGenerationRegistry("service-epoch-A")
                .currentOrCreate(identity);
        LanChatListenerInstance instance =
                new LanChatListenerInstance("primary-path", version, 37L);
        assertEquals(37L, instance.generation);
        assertEquals(1L, instance.pathVersion.pathGeneration);
        assertEquals("service-epoch-A", instance.pathVersion.serviceEpoch);
    }

    @Test public void differentServiceEpochCannotReuseVersionedListenerLease() throws Exception {
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255")).identity();
        LanPathVersion oldVersion = new LanPathGenerationRegistry("service-old")
                .currentOrCreate(identity);
        LanPathVersion newVersion = new LanPathGenerationRegistry("service-new")
                .currentOrCreate(identity);
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket oldSocket = socket(), newSocket = socket();
        String path = "compat-path-key";
        try {
            LanChatListenerRuntime.Lease oldLease = runtime.register(path, oldSocket, oldVersion);
            LanChatListenerRuntime.Lease newLease = runtime.register(path, newSocket, newVersion);
            assertFalse(runtime.isCurrent(oldLease));
            assertTrue(runtime.isCurrent(newLease));
            assertNotEquals(oldLease.pathVersion.serviceEpoch, newLease.pathVersion.serviceEpoch);
        } finally {
            oldSocket.close();
            newSocket.close();
        }
    }

    @Test public void samePathSupportsIndependentRoleLeasesAndStaleCloseIsRoleScoped() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        String path = "same-logical-path";
        DatagramSocket unicastSocket = socket(), broadcastSocket = socket(), replacementSocket = socket();
        try {
            LanChatListenerRuntime.Lease unicast = runtime.register(path,
                    LanChatListenerKey.Role.UNICAST, unicastSocket, 1L);
            LanChatListenerRuntime.Lease broadcast = runtime.register(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, broadcastSocket, 2L);
            assertEquals(2, runtime.listenerCount());
            assertEquals(1, runtime.unicastListenerCount());
            assertSame(unicast, runtime.get(path));
            assertSame(broadcast, runtime.get(path, LanChatListenerKey.Role.BROADCAST_INGRESS));
            assertSame(unicast.registryListener, registry.getListener(path));
            assertSame(broadcast.registryListener,
                    registry.getListener(path, LanChatListenerKey.Role.BROADCAST_INGRESS));

            LanChatListenerRuntime.Lease replacement = runtime.register(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, replacementSocket, 3L);
            assertFalse(runtime.remove(broadcast));
            assertTrue(runtime.isCurrent(unicast));
            assertTrue(runtime.isCurrent(replacement));
            assertFalse(runtime.isCurrent(broadcast));
            assertTrue(runtime.remove(unicast));
            assertTrue(runtime.isCurrent(replacement));
            assertEquals(1, registry.listenerCount());
        } finally {
            unicastSocket.close(); broadcastSocket.close(); replacementSocket.close();
        }
    }

    @Test public void receiveLoopInstancesAreIndependentByRoleOnSamePath() throws Exception {
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255")).identity();
        LanPathVersion version = new LanPathGenerationRegistry("same-path-role-epoch")
                .currentOrCreate(identity);
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(new LanChatPathRegistry());
        String path = "same-path-instance";
        LanChatListenerInstance unicast = new LanChatListenerInstance(path,
                LanChatListenerKey.Role.UNICAST, version, 1L, null);
        LanChatListenerInstance broadcast = new LanChatListenerInstance(path,
                LanChatListenerKey.Role.BROADCAST_INGRESS, version, 1L, null);
        assertTrue(runtime.installInstance(unicast));
        assertTrue(runtime.installInstance(broadcast));
        assertEquals(2, runtime.instanceCount());
        assertSame(unicast, runtime.getInstance(path));
        assertSame(broadcast, runtime.getInstance(path, LanChatListenerKey.Role.BROADCAST_INGRESS));
        assertTrue(runtime.removeInstance(unicast));
        assertSame(broadcast, runtime.getInstance(path, LanChatListenerKey.Role.BROADCAST_INGRESS));
        assertEquals(1, runtime.instanceCount());
    }

    @Test public void logicalPathRetirementRemovesEveryListenerRoleAndInstance() throws Exception {
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255")).identity();
        LanPathVersion version = new LanPathGenerationRegistry("path-retire-role-epoch")
                .currentOrCreate(identity);
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        String path = "path-retire-two-roles";
        DatagramSocket unicast = socket(), broadcast = socket();
        try {
            runtime.register(path, LanChatListenerKey.Role.UNICAST, unicast, version);
            runtime.register(path, LanChatListenerKey.Role.BROADCAST_INGRESS, broadcast, version);
            LanChatListenerInstance unicastInstance = new LanChatListenerInstance(path,
                    LanChatListenerKey.Role.UNICAST, version, 1L, null);
            LanChatListenerInstance broadcastInstance = new LanChatListenerInstance(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, version, 1L, null);
            assertTrue(runtime.installInstance(unicastInstance));
            assertTrue(runtime.installInstance(broadcastInstance));
            assertEquals(4, runtime.removePath(path));
            assertEquals(0, runtime.listenerCount());
            assertEquals(0, runtime.instanceCount());
            assertEquals(0, registry.listenerCount());
            assertNull(runtime.get(path));
            assertNull(runtime.get(path, LanChatListenerKey.Role.BROADCAST_INGRESS));
        } finally { unicast.close(); broadcast.close(); }
    }

    @Test public void retiredDualRoleWorkersCannotRemoveRecoveredPathLeasesOrInstances() throws Exception {
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        String path = "dual-role-retire-recover";
        LanPathIdentity identity = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.0.2.10"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.0.2.255")).identity();
        LanPathVersion oldVersion = new LanPathVersion("dual-role-epoch", identity, 10L);
        LanPathVersion newVersion = new LanPathVersion("dual-role-epoch", identity, 11L);
        DatagramSocket oldUnicastSocket = socket(), oldIngressSocket = socket();
        DatagramSocket newUnicastSocket = socket(), newIngressSocket = socket();
        try {
            LanChatListenerRuntime.Lease oldUnicast = runtime.register(path,
                    LanChatListenerKey.Role.UNICAST, oldUnicastSocket, oldVersion);
            LanChatListenerRuntime.Lease oldIngress = runtime.register(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, oldIngressSocket, oldVersion);
            LanChatListenerInstance oldUnicastInstance = new LanChatListenerInstance(path,
                    LanChatListenerKey.Role.UNICAST, oldVersion, 10L, null);
            LanChatListenerInstance oldIngressInstance = new LanChatListenerInstance(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, oldVersion, 11L, null);
            assertTrue(runtime.installInstance(oldUnicastInstance));
            assertTrue(runtime.installInstance(oldIngressInstance));

            // Simulate the service's revoke-before-close ordering for both old workers.
            oldUnicastInstance.requestStop();
            oldIngressInstance.requestStop();
            assertEquals(4, runtime.removePath(path));

            LanChatListenerRuntime.Lease newUnicast = runtime.register(path,
                    LanChatListenerKey.Role.UNICAST, newUnicastSocket, newVersion);
            LanChatListenerRuntime.Lease newIngress = runtime.register(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, newIngressSocket, newVersion);
            LanChatListenerInstance newUnicastInstance = new LanChatListenerInstance(path,
                    LanChatListenerKey.Role.UNICAST, newVersion, 20L, null);
            LanChatListenerInstance newIngressInstance = new LanChatListenerInstance(path,
                    LanChatListenerKey.Role.BROADCAST_INGRESS, newVersion, 21L, null);
            assertTrue(runtime.installInstance(newUnicastInstance));
            assertTrue(runtime.installInstance(newIngressInstance));

            // Delayed finally blocks from both retired workers are compare-and-remove only.
            assertFalse(runtime.remove(oldUnicast));
            assertFalse(runtime.remove(oldIngress));
            assertFalse(runtime.removeInstance(oldUnicastInstance));
            assertFalse(runtime.removeInstance(oldIngressInstance));

            assertTrue(runtime.isCurrent(newUnicast));
            assertTrue(runtime.isCurrent(newIngress));
            assertSame(newUnicastInstance, runtime.getInstance(path));
            assertSame(newIngressInstance,
                    runtime.getInstance(path, LanChatListenerKey.Role.BROADCAST_INGRESS));
            assertEquals(2, runtime.listenerCount());
            assertEquals(1, runtime.unicastListenerCount());
            assertEquals(2, runtime.instanceCount());
        } finally {
            oldUnicastSocket.close();
            oldIngressSocket.close();
            newUnicastSocket.close();
            newIngressSocket.close();
        }
    }


    @Test public void revokedOwnerRejectsLateSocketAndWorkerAttachmentAfterReservation() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("late-attach-service-epoch");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance reserved = new LanChatListenerInstance(
                "late-attach-path", version, owner);
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        DatagramSocket candidate = socket();
        Thread worker = new Thread(() -> { });
        try {
            assertTrue("the path reservation is published before resources attach",
                    runtime.installInstance(reserved));
            assertTrue("Service/path retirement revokes the exact owner token", owner.revoke());
            assertFalse("a stale reservation cannot acquire a socket after owner revocation",
                    reserved.attachSocket(candidate));
            assertFalse("a stale reservation cannot acquire a worker after owner revocation",
                    reserved.attachThread(worker));
            assertNull(reserved.socket());
            assertNull(reserved.thread());
            assertTrue("the stale reservation can still be compare-and-removed",
                    runtime.removeInstance(reserved));
            assertEquals(0, runtime.instanceCount());
            assertEquals(0, registry.listenerCount());
        } finally {
            candidate.close();
        }
    }


    @Test public void primaryToSecondaryHandoffReleasesSamePathOwnerBeforeReplacement() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("primary-secondary-handoff");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        String fingerprint = "same-primary-secondary-path";
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        LanPathResourceOwner primaryOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance primary = new LanChatListenerInstance(
                fingerprint, version, primaryOwner);
        DatagramSocket primarySocket = socket(), secondarySocket = socket();
        try {
            assertTrue(runtime.installInstance(primary));
            assertTrue(primary.attachSocket(primarySocket));
            LanChatListenerRuntime.Lease primaryLease =
                    runtime.register(fingerprint, primarySocket, version, primaryOwner);

            // A former primary is retained until its socket has closed and its exact
            // reservation is removed; only then may the same path become secondary.
            primary.requestStop();
            assertTrue(runtime.remove(primaryLease));
            primarySocket.close();
            assertTrue(runtime.removeInstance(primary));

            LanPathResourceOwner secondaryOwner = new LanPathResourceOwner(version, lifecycle);
            LanChatListenerInstance secondary = new LanChatListenerInstance(
                    fingerprint, version, secondaryOwner);
            assertTrue(runtime.installInstance(secondary));
            assertTrue(secondary.attachSocket(secondarySocket));
            LanChatListenerRuntime.Lease secondaryLease =
                    runtime.register(fingerprint, secondarySocket, version, secondaryOwner);

            // Delayed primary finally is identity-scoped and cannot retire the new secondary.
            assertFalse(runtime.remove(primaryLease));
            assertFalse(runtime.removeInstance(primary));
            assertTrue(runtime.isCurrent(secondaryLease));
            assertSame(secondary, runtime.getInstance(fingerprint));
            assertSame(secondaryLease, runtime.get(fingerprint));
            assertEquals(1, runtime.listenerCount());
            assertEquals(1, runtime.instanceCount());
        } finally {
            primarySocket.close();
            secondarySocket.close();
        }
    }

    @Test public void secondaryToPrimaryHandoffRejectsDelayedSecondaryFinally() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("secondary-primary-handoff");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        String fingerprint = "same-secondary-primary-path";
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        LanPathResourceOwner secondaryOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance secondary = new LanChatListenerInstance(
                fingerprint, version, secondaryOwner);
        DatagramSocket secondarySocket = socket(), primarySocket = socket();
        try {
            assertTrue(runtime.installInstance(secondary));
            assertTrue(secondary.attachSocket(secondarySocket));
            LanChatListenerRuntime.Lease secondaryLease =
                    runtime.register(fingerprint, secondarySocket, version, secondaryOwner);

            // Promotion is serialized behind secondary revoke and physical socket close.
            secondary.requestStop();
            assertTrue(runtime.remove(secondaryLease));
            secondarySocket.close();
            assertTrue(runtime.removeInstance(secondary));

            LanPathResourceOwner primaryOwner = new LanPathResourceOwner(version, lifecycle);
            LanChatListenerInstance primary = new LanChatListenerInstance(
                    fingerprint, version, primaryOwner);
            assertTrue(runtime.installInstance(primary));
            assertTrue(primary.attachSocket(primarySocket));
            LanChatListenerRuntime.Lease primaryLease =
                    runtime.register(fingerprint, primarySocket, version, primaryOwner);

            // The old secondary worker's delayed finally must not remove the promoted primary.
            assertFalse(runtime.remove(secondaryLease));
            assertFalse(runtime.removeInstance(secondary));
            assertTrue(runtime.isCurrent(primaryLease));
            assertSame(primary, runtime.getInstance(fingerprint));
            assertSame(primaryLease, runtime.get(fingerprint));
            assertEquals(1, runtime.listenerCount());
            assertEquals(1, runtime.instanceCount());
        } finally {
            secondarySocket.close();
            primarySocket.close();
        }
    }


    @Test public void serviceDestroyWinsQueuedSecondaryToPrimaryHandoff() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("destroy-handoff");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                Collections.singletonList(path)).current.versionFor(path.identity());
        String fingerprint = "destroy-handoff-path";
        LanChatPathRegistry registry = new LanChatPathRegistry();
        LanChatListenerRuntime runtime = new LanChatListenerRuntime(registry);
        LanDispatchGate gate = new LanDispatchGate("destroy-handoff");
        LanPathResourceOwner secondaryOwner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance secondary = new LanChatListenerInstance(
                fingerprint, version, secondaryOwner);
        DatagramSocket secondarySocket = socket();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch destroyEntered = new CountDownLatch(1);
        CountDownLatch releaseDestroy = new CountDownLatch(1);
        AtomicBoolean primaryPublished = new AtomicBoolean(false);
        try {
            assertTrue(runtime.installInstance(secondary));
            assertTrue(secondary.attachSocket(secondarySocket));
            LanChatListenerRuntime.Lease secondaryLease =
                    runtime.register(fingerprint, secondarySocket, version, secondaryOwner);

            Future<?> destroy = pool.submit(() -> gate.closeService(() -> {
                secondary.requestStop(); // revokes the shared resource owner first
                runtime.remove(secondaryLease);
                secondarySocket.close();
                runtime.removeInstance(secondary);
                destroyEntered.countDown();
                try {
                    assertTrue(releaseDestroy.await(2, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }
            }));
            assertTrue(destroyEntered.await(2, TimeUnit.SECONDS));

            // A promotion already queued behind Service Destroy must not publish a new
            // primary reservation, attach a socket, or start a worker after teardown wins.
            // Allocate the test socket before queuing; attachment/publication remains
            // inside the gated mutation and must be rejected after Service Destroy wins.
            DatagramSocket primarySocket = socket();
            Future<Boolean> promotion = pool.submit(() -> gate.withPathWrites(
                    Collections.singletonList(path.identity()), () -> {
                        LanPathResourceOwner primaryOwner =
                                new LanPathResourceOwner(version, lifecycle);
                        LanChatListenerInstance primary = new LanChatListenerInstance(
                                fingerprint, version, primaryOwner);
                        try {
                            if (!runtime.installInstance(primary)) return;
                            if (!primary.attachSocket(primarySocket)) return;
                            runtime.register(fingerprint, primarySocket, version, primaryOwner);
                            primaryPublished.set(true);
                        } finally {
                            if (!primaryPublished.get()) primarySocket.close();
                        }
                    }));
            releaseDestroy.countDown();
            destroy.get(2, TimeUnit.SECONDS);
            assertFalse(promotion.get(2, TimeUnit.SECONDS));
            primarySocket.close();
            assertFalse(primaryPublished.get());
            assertTrue(gate.isServiceClosed());
            assertFalse(secondary.attachThread(new Thread()));
            assertEquals(0, runtime.listenerCount());
            assertEquals(0, runtime.instanceCount());
            assertEquals(0, registry.listenerCount());
        } finally {
            releaseDestroy.countDown();
            secondarySocket.close();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(2, TimeUnit.SECONDS));
        }
    }

}
