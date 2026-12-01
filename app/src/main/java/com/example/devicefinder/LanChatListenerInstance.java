package com.example.devicefinder;

import java.net.DatagramSocket;

/**
 * Immutable identity and resource owner token for one LAN chat receive-loop generation.
 * This object creates no thread, timer, socket, or probe; TrackingService supplies resources.
 */
public final class LanChatListenerInstance {
    public final String pathFingerprint;
    public final LanChatListenerKey listenerKey;
    public final LanChatListenerKey.Role role;
    /** @deprecated use pathVersion when the instance participates in path-scoped lifecycle. */
    @Deprecated public final long generation;
    /** Null only for legacy callers not yet migrated to the B0-A2 version contract. */
    public final LanPathVersion pathVersion;
    /** Shared token for this exact listener resource incarnation; null only for legacy callers. */
    public final LanPathResourceOwner resourceOwner;

    private DatagramSocket socket;
    private Thread thread;
    private boolean stopRequested;

    /** Legacy compatibility constructor. */
    @Deprecated
    public LanChatListenerInstance(String pathFingerprint, long generation) {
        if (generation < 0L) throw new IllegalArgumentException("generation must be non-negative");
        this.pathFingerprint = pathFingerprint;
        this.listenerKey = new LanChatListenerKey(pathFingerprint, LanChatListenerKey.Role.UNICAST);
        this.role = LanChatListenerKey.Role.UNICAST;
        this.generation = generation;
        this.pathVersion = null;
        this.resourceOwner = null;
    }

    /** Preferred constructor: binds this resource owner to one Service Epoch + Path Generation. */
    public LanChatListenerInstance(String pathFingerprint, LanPathVersion pathVersion) {
        this(pathFingerprint, pathVersion, pathVersion == null ? 0L : pathVersion.pathGeneration, null);
    }

    /** Preferred constructor for a listener with an explicitly shared resource-incarnation token. */
    public LanChatListenerInstance(String pathFingerprint, LanPathVersion pathVersion,
            LanPathResourceOwner resourceOwner) {
        this(pathFingerprint, pathVersion, pathVersion == null ? 0L : pathVersion.pathGeneration,
                resourceOwner);
    }

    /**
     * Transitional constructor for primary listener callers that still use the Service-wide
     * restart counter for receive-loop scheduling while path authorization migrates separately.
     */
    public LanChatListenerInstance(String pathFingerprint, LanPathVersion pathVersion,
            long serviceGeneration) {
        this(pathFingerprint, pathVersion, serviceGeneration, null);
    }

    /** Transitional primary-listener constructor plus the exact shared resource owner. */
    public LanChatListenerInstance(String pathFingerprint, LanPathVersion pathVersion,
            long serviceGeneration, LanPathResourceOwner resourceOwner) {
        if (pathFingerprint == null || pathFingerprint.trim().isEmpty())
            throw new IllegalArgumentException("path fingerprint is required");
        if (pathVersion == null) throw new IllegalArgumentException("path version is required");
        if (serviceGeneration < 0L)
            throw new IllegalArgumentException("service generation must be non-negative");
        this.pathFingerprint = pathFingerprint;
        this.listenerKey = new LanChatListenerKey(pathFingerprint, LanChatListenerKey.Role.UNICAST);
        this.role = LanChatListenerKey.Role.UNICAST;
        this.generation = serviceGeneration;
        if (resourceOwner != null && (!pathVersion.equals(resourceOwner.pathVersion()) || !resourceOwner.isActive()))
            throw new IllegalArgumentException("Resource owner must belong to the listener PathVersion");
        this.pathVersion = pathVersion;
        this.resourceOwner = resourceOwner;
    }

    /** Explicit role-aware constructor for independent listener workers on one path. */
    public LanChatListenerInstance(String pathFingerprint, LanChatListenerKey.Role role,
            LanPathVersion pathVersion, long serviceGeneration, LanPathResourceOwner resourceOwner) {
        if (pathFingerprint == null || pathFingerprint.trim().isEmpty())
            throw new IllegalArgumentException("path fingerprint is required");
        if (pathVersion == null) throw new IllegalArgumentException("path version is required");
        if (serviceGeneration < 0L) throw new IllegalArgumentException("service generation must be non-negative");
        this.listenerKey = new LanChatListenerKey(pathFingerprint, role);
        this.pathFingerprint = pathFingerprint;
        this.role = role;
        if (resourceOwner != null && (!pathVersion.equals(resourceOwner.pathVersion()) || !resourceOwner.isActive()))
            throw new IllegalArgumentException("Resource owner must belong to the listener PathVersion");
        this.generation = serviceGeneration;
        this.pathVersion = pathVersion;
        this.resourceOwner = resourceOwner;
    }

    public boolean belongsTo(LanPathVersion expected) {
        return pathVersion != null && pathVersion.equals(expected);
    }

    /** Attach exactly one socket; a stopped or replaced instance cannot acquire resources. */
    public synchronized boolean attachSocket(DatagramSocket candidate) {
        if (candidate == null || candidate.isClosed() || stopRequested || socket != null
                || (resourceOwner != null && !resourceOwner.isActive())) return false;
        socket = candidate;
        return true;
    }

    /** Attach exactly one worker before start; no worker is created by this class. */
    public synchronized boolean attachThread(Thread candidate) {
        if (candidate == null || candidate.getState() != Thread.State.NEW
                || stopRequested || thread != null
                || (resourceOwner != null && !resourceOwner.isActive())) return false;
        thread = candidate;
        return true;
    }

    public synchronized boolean owns(DatagramSocket candidateSocket, Thread candidateThread) {
        return !stopRequested && (resourceOwner == null || resourceOwner.isActive())
                && socket == candidateSocket
                && (candidateThread == null || thread == candidateThread);
    }

    public synchronized boolean ownsSocket(DatagramSocket candidateSocket) {
        return socket == candidateSocket;
    }

    public synchronized boolean ownsThread(Thread candidateThread) {
        return thread == candidateThread;
    }

    public synchronized void requestStop() {
        stopRequested = true;
        // Instance, Runtime Lease and Registry Listener share this exact resource token.
        // Revoke it before socket teardown so every captured route binding becomes stale.
        if (resourceOwner != null) resourceOwner.revoke();
    }

    public synchronized boolean isStopRequested() {
        return stopRequested;
    }

    public synchronized DatagramSocket socket() {
        return socket;
    }

    public synchronized Thread thread() {
        return thread;
    }
}
