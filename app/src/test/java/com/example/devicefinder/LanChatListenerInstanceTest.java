package com.example.devicefinder;

import org.junit.Test;
import java.net.DatagramSocket;
import static org.junit.Assert.*;

public class LanChatListenerInstanceTest {
    private static DatagramSocket socket() throws Exception { return new DatagramSocket(null); }

    @Test public void instanceOwnsOnlyItsSocketAndWorkerIdentity() throws Exception {
        LanChatListenerInstance instance = new LanChatListenerInstance("sta|192.168.1.2/24", 7L);
        DatagramSocket first = socket(), second = socket();
        Thread worker = new Thread(() -> { });
        try {
            assertTrue(instance.attachSocket(first));
            assertFalse(instance.attachSocket(second));
            assertTrue(instance.attachThread(worker));
            assertFalse(instance.attachThread(new Thread(() -> { })));
            assertTrue(instance.owns(first, worker));
            assertFalse(instance.owns(second, worker));
            assertFalse(instance.owns(first, new Thread(() -> { })));
            assertTrue(instance.ownsSocket(first));
            assertTrue(instance.ownsThread(worker));
        } finally {
            first.close();
            second.close();
        }
    }

    @Test public void stopPreventsLateSocketOrThreadAttachment() throws Exception {
        LanChatListenerInstance instance = new LanChatListenerInstance("ap|192.168.43.1/24", 8L);
        DatagramSocket candidate = socket();
        try {
            instance.requestStop();
            assertTrue(instance.isStopRequested());
            assertFalse(instance.attachSocket(candidate));
            assertFalse(instance.attachThread(new Thread(() -> { })));
            assertFalse(instance.owns(candidate, null));
        } finally {
            candidate.close();
        }
    }

    @Test public void closedSocketAndAlreadyStartedThreadCannotBeAttached() throws Exception {
        LanChatListenerInstance instance = new LanChatListenerInstance("sta|192.168.1.2/24", 9L);
        DatagramSocket closed = socket();
        closed.close();
        Thread started = new Thread(() -> { });
        started.start();
        started.join();
        assertFalse(instance.attachSocket(closed));
        assertFalse(instance.attachThread(started));
    }

    @Test public void oldGenerationCannotClaimReplacementResources() throws Exception {
        LanChatListenerInstance oldInstance = new LanChatListenerInstance("sta|192.168.1.2/24", 10L);
        LanChatListenerInstance replacement = new LanChatListenerInstance("sta|192.168.1.2/24", 11L);
        DatagramSocket oldSocket = socket(), newSocket = socket();
        try {
            assertTrue(oldInstance.attachSocket(oldSocket));
            assertTrue(replacement.attachSocket(newSocket));
            oldInstance.requestStop();
            assertFalse(oldInstance.owns(oldSocket, null));
            assertTrue(replacement.owns(newSocket, null));
            assertEquals(10L, oldInstance.generation);
            assertEquals(11L, replacement.generation);
        } finally {
            oldSocket.close();
            newSocket.close();
        }
    }

    @Test public void versionedInstanceRequiresOwnerForSamePathVersion() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) java.net.InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) java.net.InetAddress.getByName("192.168.1.255"));
        LanPathVersion version = new LanPathGenerationRegistry("service-owner-C")
                .currentOrCreate(path.identity());
        LanPathVersion other = new LanPathVersion("service-owner-C", path.identity(), 99L);
        try {
            new LanChatListenerInstance("owner-path", version, new LanPathResourceOwner(other));
            fail("an owner from another PathVersion must be rejected");
        } catch (IllegalArgumentException expected) { }
    }


    @Test public void revokedResourceOwnerCannotAcquireSocketOrWorker() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) java.net.InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) java.net.InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-owner-F");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance instance = new LanChatListenerInstance("revoked-owner", version, owner);
        DatagramSocket candidate = socket();
        try {
            assertTrue(owner.revoke());
            assertFalse(instance.attachSocket(candidate));
            assertFalse(instance.attachThread(new Thread(() -> { })));
            assertFalse(instance.owns(candidate, null));
        } finally {
            candidate.close();
        }
    }

    @Test public void requestStopRevokesTheSharedResourceOwner() throws Exception {
        LanNetworkPath path = LanNetworkPath.localInterfaceCandidate("wlan0",
                (java.net.Inet4Address) java.net.InetAddress.getByName("192.168.1.2"), 24,
                (java.net.Inet4Address) java.net.InetAddress.getByName("192.168.1.255"));
        LanPathLifecycle lifecycle = new LanPathLifecycle("service-owner-stop");
        LanPathVersion version = lifecycle.reconcileCompletePlan(
                java.util.Collections.singletonList(path)).current.versionFor(path.identity());
        LanPathResourceOwner owner = new LanPathResourceOwner(version, lifecycle);
        LanChatListenerInstance instance = new LanChatListenerInstance("owner-stop", version, owner);
        assertTrue(owner.isActive());
        instance.requestStop();
        assertTrue(instance.isStopRequested());
        assertFalse(owner.isActive());
    }

}
