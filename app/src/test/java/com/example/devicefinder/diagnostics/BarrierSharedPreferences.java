package com.example.devicefinder.diagnostics;

import android.content.SharedPreferences;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Test-only SharedPreferences decorator that exposes concurrent stale-snapshot reads when no shared lock exists. */
final class BarrierSharedPreferences implements SharedPreferences {
    private final SharedPreferences delegate;
    private final CountDownLatch snapshotsReady = new CountDownLatch(2);
    private final AtomicInteger snapshotCalls = new AtomicInteger();
    BarrierSharedPreferences(SharedPreferences delegate) { this.delegate = delegate; }
    @Override public Map<String, ?> getAll() {
        Map<String, ?> snapshot = delegate.getAll();
        if (snapshotCalls.incrementAndGet() <= 2) {
            snapshotsReady.countDown();
            try {
                // A process-wide lock intentionally prevents the peer from reaching this point.
                // Timeout lets the first locked caller proceed; an unprotected implementation lets
                // both callers pass together with the same stale snapshot.
                snapshotsReady.await(1, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError(interrupted);
            }
        }
        return snapshot;
    }
    @Override public String getString(String key, String defValue) { return delegate.getString(key, defValue); }
    @Override public Set<String> getStringSet(String key, Set<String> defValues) { return delegate.getStringSet(key, defValues); }
    @Override public int getInt(String key, int defValue) { return delegate.getInt(key, defValue); }
    @Override public long getLong(String key, long defValue) { return delegate.getLong(key, defValue); }
    @Override public float getFloat(String key, float defValue) { return delegate.getFloat(key, defValue); }
    @Override public boolean getBoolean(String key, boolean defValue) { return delegate.getBoolean(key, defValue); }
    @Override public boolean contains(String key) { return delegate.contains(key); }
    @Override public Editor edit() { return delegate.edit(); }
    @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { delegate.registerOnSharedPreferenceChangeListener(listener); }
    @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { delegate.unregisterOnSharedPreferenceChangeListener(listener); }
}
