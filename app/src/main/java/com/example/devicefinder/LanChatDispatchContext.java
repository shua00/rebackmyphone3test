package com.example.devicefinder;

import java.net.DatagramSocket;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Immutable ownership snapshot captured from one authenticated UDP ingress socket.
 * Async work carries this exact lease instead of guessing its path from current Service state.
 */
public final class LanChatDispatchContext {
    public final String serviceEpoch;
    public final String pathFingerprint;
    public final LanChatListenerKey listenerKey;
    public final LanChatListenerKey.Role role;
    public final long listenerGeneration;
    public final DatagramSocket socket;
    public final LanChatListenerRuntime.Lease lease;
    public final LanPathVersion pathVersion;
    public final LanPathResourceOwner resourceOwner;
    private final LanChatListenerRuntime runtime;

    private LanChatDispatchContext(LanChatListenerRuntime runtime, LanChatListenerRuntime.Lease lease) {
        this.runtime = runtime; this.lease = lease; this.socket = lease.socket;
        this.pathFingerprint = lease.pathFingerprint; this.listenerKey = lease.listenerKey;
        this.role = lease.role; this.listenerGeneration = lease.generation;
        this.pathVersion = lease.pathVersion; this.resourceOwner = lease.resourceOwner;
        this.serviceEpoch = pathVersion == null ? null : pathVersion.serviceEpoch;
    }

    /** Capture only when Socket, path and listener generation identify the same live Lease. */
    public static LanChatDispatchContext capture(LanChatListenerRuntime runtime, DatagramSocket socket,
            String pathFingerprint, long listenerGeneration) {
        return capture(runtime, socket, pathFingerprint, LanChatListenerKey.Role.UNICAST, listenerGeneration);
    }

    public static LanChatDispatchContext capture(LanChatListenerRuntime runtime, DatagramSocket socket,
            String pathFingerprint, LanChatListenerKey.Role role, long listenerGeneration) {
        if (runtime == null || socket == null || pathFingerprint == null || pathFingerprint.trim().isEmpty()
                || role == null || listenerGeneration < 0L) return null;
        LanChatListenerRuntime.Lease lease = runtime.getBySocket(socket);
        if (lease == null || !pathFingerprint.equals(lease.pathFingerprint) || lease.role != role
                || listenerGeneration != lease.generation || !runtime.isCurrent(lease)) return null;
        return new LanChatDispatchContext(runtime, lease);
    }

    /**
     * Resolve a reply-capable UNICAST context for an authenticated HELLO received by
     * BROADCAST_INGRESS. Both leases must still be current and belong to the same logical
     * path generation and Service Epoch. The ingress owner is never reused as send authority.
     */
    public static LanChatDispatchContext captureUnicastReplyContext(
            LanChatListenerRuntime runtime, LanChatDispatchContext ingress) {
        if (runtime == null || ingress == null
                || ingress.role != LanChatListenerKey.Role.BROADCAST_INGRESS
                || !ingress.isCurrent() || ingress.pathVersion == null
                || ingress.resourceOwner == null || !ingress.resourceOwner.isActive()) return null;
        LanChatListenerRuntime.Lease unicast = runtime.get(
                ingress.pathFingerprint, LanChatListenerKey.Role.UNICAST);
        if (unicast == null || unicast.pathVersion == null
                || !ingress.pathVersion.equals(unicast.pathVersion)
                || unicast.resourceOwner == null || !unicast.resourceOwner.isActive()) return null;
        LanChatDispatchContext reply = capture(runtime, unicast.socket, unicast.pathFingerprint,
                LanChatListenerKey.Role.UNICAST, unicast.generation);
        return reply != null && reply.pathVersion.equals(ingress.pathVersion)
                && reply.resourceOwner == unicast.resourceOwner ? reply : null;
    }

    /** Revalidate the exact captured Lease; never resolve a replacement by path. */
    public boolean isCurrent() {
        return runtime != null && lease != null && lease.socket == socket
                && lease.pathVersion == pathVersion && lease.resourceOwner == resourceOwner
                && listenerKey.equals(lease.listenerKey)
                && pathFingerprint.equals(lease.pathFingerprint) && listenerGeneration == lease.generation
                && (pathVersion == null ? serviceEpoch == null
                    : serviceEpoch != null && serviceEpoch.equals(pathVersion.serviceEpoch))
                && runtime.isCurrent(lease);
    }

    /** Legacy leases remain ingress-compatible but cannot use versioned dispatch authorization. */
    public boolean dispatch(LanDispatchGate gate, LanPathLifecycle lifecycle,
            LanDispatchGate.DispatchAction action) throws Exception {
        // BROADCAST_INGRESS is receive-only. Replies and payload dispatch must resolve
        // through an explicitly authorized UNICAST RouteBinding/Lease on the same path.
        if (role != LanChatListenerKey.Role.UNICAST
                || gate == null || lifecycle == null || action == null
                || pathVersion == null || resourceOwner == null) return false;
        AtomicBoolean invoked = new AtomicBoolean(false);
        boolean authorized = gate.dispatch(pathVersion, resourceOwner, lifecycle, () -> {
            if (!runtime.isCurrent(lease)) return;
            action.dispatch(); invoked.set(true);
        });
        return authorized && invoked.get();
    }
}
