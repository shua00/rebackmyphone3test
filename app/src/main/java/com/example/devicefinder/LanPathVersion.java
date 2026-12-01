package com.example.devicefinder;

import java.util.Objects;

/**
 * Immutable authorization generation for one path within one Service lifetime.
 *
 * Service Epoch separates service recreation; Path Identity scopes invalidation to one
 * local attachment; Path Generation separates successive incarnations of that attachment.
 * This value is runtime-only and must not be persisted or treated as peer authentication.
 */
public final class LanPathVersion {
    public final String serviceEpoch;
    public final LanPathIdentity pathIdentity;
    public final long pathGeneration;

    public LanPathVersion(String serviceEpoch, LanPathIdentity pathIdentity,
            long pathGeneration) {
        if (serviceEpoch == null || serviceEpoch.trim().isEmpty())
            throw new IllegalArgumentException("Service Epoch is required");
        if (pathIdentity == null)
            throw new IllegalArgumentException("Path Identity is required");
        if (pathGeneration < 1L)
            throw new IllegalArgumentException("Path Generation must be positive");
        this.serviceEpoch = serviceEpoch;
        this.pathIdentity = pathIdentity;
        this.pathGeneration = pathGeneration;
    }

    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof LanPathVersion)) return false;
        LanPathVersion that = (LanPathVersion) other;
        return pathGeneration == that.pathGeneration
                && serviceEpoch.equals(that.serviceEpoch)
                && pathIdentity.equals(that.pathIdentity);
    }

    @Override public int hashCode() {
        return Objects.hash(serviceEpoch, pathIdentity, pathGeneration);
    }

    @Override public String toString() {
        return "LanPathVersion{epoch=" + serviceEpoch + ", path="
                + pathIdentity + ", generation=" + pathGeneration + "}";
    }
}
