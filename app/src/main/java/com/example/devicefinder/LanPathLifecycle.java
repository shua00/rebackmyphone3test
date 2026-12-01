package com.example.devicefinder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sole authority for complete logical LAN path plans and their Path Generations.
 *
 * The lifecycle consumes already validated immutable path snapshots. It performs no
 * interface enumeration, Android callbacks, socket work, threads, timers, or probing.
 * A failed/incomplete caller snapshot must not be passed here; callers retain the last
 * complete plan until a later complete plan is available.
 */
public final class LanPathLifecycle {
    public static final class Snapshot {
        private final List<LanNetworkPath> paths;
        private final Map<LanPathIdentity, LanPathVersion> versions;
        private final String snapshotFingerprint;
        private final long revision;

        private Snapshot(List<LanNetworkPath> paths,
                Map<LanPathIdentity, LanPathVersion> versions,
                String fingerprint, long revision) {
            this.paths = Collections.unmodifiableList(new ArrayList<>(paths));
            this.versions = Collections.unmodifiableMap(new LinkedHashMap<>(versions));
            this.snapshotFingerprint = fingerprint;
            this.revision = revision;
        }

        public List<LanNetworkPath> paths() { return paths; }
        public String snapshotFingerprint() { return snapshotFingerprint; }
        public long revision() { return revision; }
        public LanPathVersion versionFor(LanPathIdentity identity) {
            return identity == null ? null : versions.get(identity);
        }
        public boolean containsIdentity(LanPathIdentity identity) {
            return identity != null && versions.containsKey(identity);
        }
        public Map<LanPathIdentity, LanPathVersion> versions() { return versions; }
    }

    public static final class Reconciliation {
        public final Snapshot previous;
        public final Snapshot current;
        /** Old tokens retired by this complete plan; never the next incarnation's token. */
        public final List<LanPathVersion> retiredVersions;

        private Reconciliation(Snapshot previous, Snapshot current,
                List<LanPathVersion> retiredVersions) {
            this.previous = previous;
            this.current = current;
            this.retiredVersions = Collections.unmodifiableList(
                    new ArrayList<>(retiredVersions));
        }
    }

    private final LanPathGenerationRegistry generations;
    private Snapshot currentSnapshot;

    public LanPathLifecycle(String serviceEpoch) {
        generations = new LanPathGenerationRegistry(serviceEpoch);
    }

    /**
     * Atomically publish one complete validated path plan.
     * Snapshot-only changes retain Path Generation. Only identities removed from the previous
     * complete plan are retired. A failed/incomplete plan must not be passed to this method.
     */
    public synchronized Reconciliation reconcileCompletePlan(List<LanNetworkPath> completePaths) {
        if (completePaths == null)
            throw new IllegalArgumentException("A complete LAN path plan is required");

        Map<LanPathIdentity, LanNetworkPath> byIdentity = new LinkedHashMap<>();
        for (LanNetworkPath path : completePaths) {
            if (path == null) throw new IllegalArgumentException("Path plan contains null");
            if (byIdentity.put(path.identity(), path) != null)
                throw new IllegalArgumentException("Path plan contains duplicate Path Identity");
        }

        List<LanNetworkPath> ordered = new ArrayList<>(byIdentity.values());
        Collections.sort(ordered, (left, right) ->
                left.identity().stableKey().compareTo(right.identity().stableKey()));
        StringBuilder fingerprint = new StringBuilder();
        for (LanNetworkPath path : ordered) {
            if (fingerprint.length() > 0) fingerprint.append("||");
            fingerprint.append(path.snapshotFingerprint());
        }
        String nextFingerprint = fingerprint.toString();
        Snapshot previous = currentSnapshot;
        if (previous != null && previous.snapshotFingerprint.equals(nextFingerprint))
            return new Reconciliation(previous, previous, Collections.<LanPathVersion>emptyList());

        int additions = 0;
        for (LanNetworkPath path : ordered) {
            if (!generations.hasTrackedIdentity(path.identity())) additions++;
        }
        if (generations.trackedPathCount() + additions > LanPathGenerationRegistry.MAX_TRACKED_PATHS)
            throw new IllegalStateException("Path Identity limit reached for this Service Epoch");

        Map<LanPathIdentity, LanPathVersion> nextVersions = new LinkedHashMap<>();
        for (LanNetworkPath path : ordered)
            nextVersions.put(path.identity(), generations.currentOrCreate(path.identity()));

        List<LanPathVersion> retired = new ArrayList<>();
        if (previous != null) {
            for (LanNetworkPath oldPath : previous.paths()) {
                LanPathIdentity identity = oldPath.identity();
                if (!byIdentity.containsKey(identity)) {
                    LanPathVersion oldVersion = previous.versionFor(identity);
                    if (oldVersion != null) retired.add(oldVersion);
                    generations.retire(identity);
                }
            }
        }

        Snapshot next = new Snapshot(ordered, nextVersions, nextFingerprint,
                previous == null ? 1L : previous.revision() + 1L);
        currentSnapshot = next;
        return new Reconciliation(previous, next, retired);
    }

    public synchronized Snapshot currentSnapshot() { return currentSnapshot; }

    /** Return a version only for a path in the current complete plan; never allocate here. */
    public synchronized LanPathVersion versionFor(LanPathIdentity identity) {
        return currentSnapshot == null ? null : currentSnapshot.versionFor(identity);
    }

    public synchronized boolean isCurrent(LanPathVersion version) {
        return generations.isCurrent(version);
    }

    public String serviceEpoch() { return generations.serviceEpoch(); }
    public synchronized int trackedPathCount() { return generations.trackedPathCount(); }
}
