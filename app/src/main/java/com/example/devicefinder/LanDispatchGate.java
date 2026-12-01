package com.example.devicefinder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Serializes the final authorization check with a UDP dispatch and path/service retirement.
 *
 * Lock order is fixed: Service Gate -> Path Gate. The caller must keep the action short:
 * it is intended for one non-blocking socket send only. Never perform encoding, persistence,
 * retries, waits, listener shutdown, or thread joins while a gate is held.
 *
 * One instance belongs to one Service Epoch. Path locks are keyed by stable Path Identity;
 * LanPathLifecycle already bounds identities per Service Epoch.
 */
public final class LanDispatchGate {
    public interface DispatchAction {
        void dispatch() throws Exception;
    }

    private final String serviceEpoch;
    private final ReentrantReadWriteLock serviceLock = new ReentrantReadWriteLock(true);
    private final ConcurrentHashMap<LanPathIdentity, ReentrantReadWriteLock> pathLocks =
            new ConcurrentHashMap<>();
    // Synchronizes only first-time lock creation; established-path dispatches avoid this monitor.
    private final Object pathLockCreationLock = new Object();
    private final AtomicBoolean serviceClosed = new AtomicBoolean(false);

    public LanDispatchGate(String serviceEpoch) {
        if (serviceEpoch == null || serviceEpoch.trim().isEmpty())
            throw new IllegalArgumentException("Service Epoch is required");
        this.serviceEpoch = serviceEpoch;
    }

    private ReentrantReadWriteLock pathLock(LanPathIdentity identity) {
        if (identity == null) throw new IllegalArgumentException("Path Identity is required");
        ReentrantReadWriteLock existing = pathLocks.get(identity);
        if (existing != null) return existing;
        synchronized (pathLockCreationLock) {
            existing = pathLocks.get(identity);
            if (existing != null) return existing;
            if (pathLocks.size() >= LanPathGenerationRegistry.MAX_TRACKED_PATHS) {
                throw new IllegalStateException("Path Gate identity limit reached for this Service Epoch");
            }
            ReentrantReadWriteLock created = new ReentrantReadWriteLock(true);
            pathLocks.put(identity, created);
            return created;
        }
    }

    /** Create the complete lock set atomically before acquiring any Path Write lock. */
    private void ensurePathLocks(List<LanPathIdentity> identities) {
        synchronized (pathLockCreationLock) {
            int missing = 0;
            for (LanPathIdentity identity : identities) {
                if (!pathLocks.containsKey(identity)) missing++;
            }
            if (pathLocks.size() + missing > LanPathGenerationRegistry.MAX_TRACKED_PATHS) {
                throw new IllegalStateException("Path Gate identity limit reached for this Service Epoch");
            }
            for (LanPathIdentity identity : identities) {
                if (!pathLocks.containsKey(identity)) {
                    pathLocks.put(identity, new ReentrantReadWriteLock(true));
                }
            }
        }
    }

    /**
     * Execute exactly one dispatch while both read gates are held.
     * Returns false without invoking the action when any authorization token is stale.
     */
    public boolean dispatch(LanPathVersion version, LanPathResourceOwner owner,
            LanPathLifecycle lifecycle, DispatchAction action) throws Exception {
        if (version == null || owner == null || lifecycle == null || action == null
                || !serviceEpoch.equals(version.serviceEpoch)
                || !version.equals(owner.pathVersion())
                || !lifecycle.isCurrent(version) || !owner.isActive()) return false;
        Lock serviceRead = serviceLock.readLock();
        serviceRead.lock();
        try {
            if (serviceClosed.get()) return false;
            Lock pathRead = pathLock(version.pathIdentity).readLock();
            pathRead.lock();
            try {
                if (serviceClosed.get() || !serviceEpoch.equals(version.serviceEpoch)
                        || !version.equals(owner.pathVersion())
                        || !owner.isActive()
                        || !lifecycle.isCurrent(version)) return false;
                action.dispatch();
                return true;
            } finally {
                pathRead.unlock();
            }
        } finally {
            serviceRead.unlock();
        }
    }

    /**
     * Exclude dispatches on one logical path while its lifecycle/owners are published or
     * revoked. The caller performs only in-memory state changes here; close/join happens later.
     */
    public void withPathWrite(LanPathIdentity identity, Runnable mutation) {
        if (identity == null) throw new IllegalArgumentException("Path Identity is required");
        withPathWrites(Collections.singletonList(identity), mutation);
    }

    /**
     * Publish one complete multi-path mutation while excluding dispatch on every affected path.
     *
     * Identities are deduplicated and their write locks are acquired in stableKey order.
     * The Service Read lock is always acquired first; Path Write locks are released in reverse
     * order. A false result means Service teardown already closed the gate and mutation did not run.
     *
     * Callers must supply identities admitted by the same LanPathLifecycle. That lifecycle
     * imposes a hard per-Service identity cap, which also bounds this gate's lock table.
     * The mutation must contain in-memory publication/revocation only; physical cleanup belongs
     * after this method returns.
     */
    public boolean withPathWrites(Collection<LanPathIdentity> identities, Runnable mutation) {
        if (identities == null) throw new IllegalArgumentException("Path Identities are required");
        if (mutation == null) throw new IllegalArgumentException("Path mutation is required");

        LinkedHashSet<LanPathIdentity> unique = new LinkedHashSet<>();
        for (LanPathIdentity identity : identities) {
            if (identity == null) throw new IllegalArgumentException("Path Identity is required");
            unique.add(identity);
        }
        List<LanPathIdentity> ordered = new ArrayList<>(unique);
        Collections.sort(ordered, (left, right) ->
                left.stableKey().compareTo(right.stableKey()));

        Lock serviceRead = serviceLock.readLock();
        serviceRead.lock();
        List<Lock> acquired = new ArrayList<>(ordered.size());
        try {
            if (serviceClosed.get()) return false;
            ensurePathLocks(ordered);
            for (LanPathIdentity identity : ordered) {
                Lock pathWrite = pathLocks.get(identity).writeLock();
                pathWrite.lock();
                acquired.add(pathWrite);
            }
            if (serviceClosed.get()) return false;
            mutation.run();
            return true;
        } finally {
            for (int i = acquired.size() - 1; i >= 0; i--) acquired.get(i).unlock();
            serviceRead.unlock();
        }
    }

    /**
     * Exclude all dispatches and path mutations before Service teardown begins.
     * Do not hold this gate while waiting for worker termination or doing blocking cleanup.
     */
    public void closeService(Runnable teardownPublication) {
        if (teardownPublication == null)
            throw new IllegalArgumentException("Service teardown is required");
        Lock serviceWrite = serviceLock.writeLock();
        serviceWrite.lock();
        try {
            serviceClosed.set(true);
            teardownPublication.run();
        } finally {
            serviceWrite.unlock();
        }
    }

    public boolean isServiceClosed() { return serviceClosed.get(); }

    public String serviceEpoch() { return serviceEpoch; }

    int trackedPathLockCountForTest() { return pathLocks.size(); }
}
