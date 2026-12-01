package com.example.devicefinder;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Independent resource-incarnation token for one listener/runtime.
 * Multiple resources on the same logical path deliberately receive different owner objects
 * while sharing the same immutable PathVersion.
 */
public final class LanPathResourceOwner {
    private final LanPathVersion pathVersion;
    private final LanPathLifecycle lifecycle;
    private final AtomicBoolean active = new AtomicBoolean(true);

    public LanPathResourceOwner(LanPathVersion pathVersion) {
        this(pathVersion, null);
    }

    public LanPathResourceOwner(LanPathVersion pathVersion, LanPathLifecycle lifecycle) {
        if (pathVersion == null) throw new IllegalArgumentException("PathVersion is required");
        this.pathVersion = pathVersion;
        this.lifecycle = lifecycle;
    }

    public LanPathVersion pathVersion() { return pathVersion; }
    /** A resource owner is valid only while both its own lease and its logical path remain current. */
    public boolean isActive() {
        return active.get() && (lifecycle == null || lifecycle.isCurrent(pathVersion));
    }
    public boolean revoke() { return active.compareAndSet(true, false); }
    public boolean matches(LanPathIdentity identity) {
        return identity != null && pathVersion.pathIdentity.equals(identity);
    }
}
