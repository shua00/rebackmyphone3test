package com.example.devicefinder;

/**
 * Stable identity for one listener role on one logical LAN path.
 *
 * A PathVersion/ResourceOwner still belongs to the logical path; this key only separates
 * independently owned sockets and receive loops within that path.
 */
public final class LanChatListenerKey {
    public enum Role {
        UNICAST,
        BROADCAST_INGRESS
    }

    public final String pathFingerprint;
    public final Role role;

    public LanChatListenerKey(String pathFingerprint, Role role) {
        if (pathFingerprint == null || pathFingerprint.trim().isEmpty()) {
            throw new IllegalArgumentException("path fingerprint is required");
        }
        if (role == null) {
            throw new IllegalArgumentException("listener role is required");
        }
        this.pathFingerprint = pathFingerprint;
        this.role = role;
    }

    public static LanChatListenerKey unicast(String pathFingerprint) {
        return new LanChatListenerKey(pathFingerprint, Role.UNICAST);
    }

    public static LanChatListenerKey broadcastIngress(String pathFingerprint) {
        return new LanChatListenerKey(pathFingerprint, Role.BROADCAST_INGRESS);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof LanChatListenerKey)) return false;
        LanChatListenerKey that = (LanChatListenerKey) other;
        return pathFingerprint.equals(that.pathFingerprint) && role == that.role;
    }

    @Override
    public int hashCode() {
        int result = pathFingerprint.hashCode();
        return 31 * result + role.hashCode();
    }

    @Override
    public String toString() {
        return pathFingerprint + "#" + role.name();
    }
}
