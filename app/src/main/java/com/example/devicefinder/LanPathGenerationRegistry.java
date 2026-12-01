package com.example.devicefinder;

import java.util.HashMap;
import java.util.Map;

/**
 * Allocates independent Path Generations inside one Service Epoch.
 *
 * This is a lifecycle-only primitive: it creates no threads, timers, sockets, probes or
 * Android callbacks. Callers advance a path only when its lifecycle incarnation is replaced
 * or retired. Snapshot-only changes that do not replace the path must not advance it.
 *
 * Entries are retained as tombstones for this Service Epoch so an old generation can never
 * become current again after a path disappears and later returns. A hard per-Service cap bounds
 * retained identities; once reached, new identities fail closed rather than growing without limit.
 */
public final class LanPathGenerationRegistry {
    /** Hard bound for retained identities/tombstones during one Service Epoch. */
    public static final int MAX_TRACKED_PATHS = 1024;

    private final String serviceEpoch;
    private final Map<LanPathIdentity, Long> generations = new HashMap<>();

    public LanPathGenerationRegistry(String serviceEpoch) {
        if (serviceEpoch == null || serviceEpoch.trim().isEmpty())
            throw new IllegalArgumentException("Service Epoch is required");
        this.serviceEpoch = serviceEpoch;
    }

    public String serviceEpoch() {
        return serviceEpoch;
    }

    /** Return the current generation, creating generation 1 on first observation. */
    public synchronized LanPathVersion currentOrCreate(LanPathIdentity identity) {
        requireIdentity(identity);
        Long current = generations.get(identity);
        if (current == null) {
            requireCapacityForNewIdentity();
            current = 1L;
            generations.put(identity, current);
        }
        return new LanPathVersion(serviceEpoch, identity, current);
    }

    /** Advance only this path. Other paths in the same Service Epoch remain current. */
    public synchronized LanPathVersion advance(LanPathIdentity identity) {
        requireIdentity(identity);
        Long current = generations.get(identity);
        if (current == null) requireCapacityForNewIdentity();
        if (current != null && current.longValue() == Long.MAX_VALUE)
            throw new IllegalStateException("Path Generation exhausted for this Service Epoch");
        long next = current == null ? 1L : current + 1L;
        generations.put(identity, next);
        return new LanPathVersion(serviceEpoch, identity, next);
    }

    /**
     * Retire the current path incarnation and reserve the next generation. The returned
     * version belongs to a subsequent incarnation; it is not the retired version.
     * A later reappearance therefore cannot reuse the old authorization token.
     */
    public synchronized LanPathVersion retire(LanPathIdentity identity) {
        return advance(identity);
    }

    /** Exact epoch + identity + generation comparison; O(1), lifecycle/control path only. */
    public synchronized boolean isCurrent(LanPathVersion version) {
        if (version == null || !serviceEpoch.equals(version.serviceEpoch)
                || version.pathIdentity == null) return false;
        Long current = generations.get(version.pathIdentity);
        return current != null && current.longValue() == version.pathGeneration;
    }

    public synchronized boolean hasTrackedIdentity(LanPathIdentity identity) {
        requireIdentity(identity);
        return generations.containsKey(identity);
    }

    public synchronized int trackedPathCount() {
        return generations.size();
    }

    private void requireCapacityForNewIdentity() {
        if (generations.size() >= MAX_TRACKED_PATHS) {
            throw new IllegalStateException(
                    "Path Identity limit reached for this Service Epoch");
        }
    }

    private static void requireIdentity(LanPathIdentity identity) {
        if (identity == null) throw new IllegalArgumentException("Path Identity is required");
    }
}
