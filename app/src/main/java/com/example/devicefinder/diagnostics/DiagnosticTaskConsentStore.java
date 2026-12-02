package com.example.devicefinder.diagnostics;

import android.content.Context;
import java.util.List;

/**
 * Compatibility facade for the durable SQLite task-consent state machine.
 *
 * Replay identities and the initial PENDING row are admitted only by
 * DiagnosticTaskVerifier.verifyAndRegisterPending(); this facade never creates intake rows.
 */
public final class DiagnosticTaskConsentStore {
    public enum State { PENDING, APPROVED, RUNNING, REJECTED, CANCELLED, COMPLETED, FAILED, EXPIRED }

    private final DiagnosticTaskIntakeStore intakeStore;

    public DiagnosticTaskConsentStore(Context context) {
        this(new DiagnosticTaskIntakeStore(requireContext(context)));
    }

    /** Package-private seam for tests that deliberately share one SQLite helper instance. */
    DiagnosticTaskConsentStore(DiagnosticTaskIntakeStore intakeStore) {
        if (intakeStore == null) throw new IllegalArgumentException("Intake store is required");
        this.intakeStore = intakeStore;
    }

    private static Context requireContext(Context context) {
        if (context == null) throw new IllegalArgumentException("Context is required");
        return context.getApplicationContext();
    }

    /**
     * Legacy bridge only: registration is accepted iff atomic intake has already created PENDING.
     * It performs no write and cannot split replay consumption from consent creation.
     *
     * @deprecated Use DiagnosticTaskVerifier.verifyAndRegisterPending().
     */
    @Deprecated
    public synchronized boolean registerPending(DiagnosticTaskVerifier.Result verified, long nowEpochMs) {
        if (verified == null || !verified.accepted || !verified.replayProtected
                || verified.envelope == null) return false;
        return intakeStore.getState(verified.envelope.adminKeyFingerprint,
                verified.envelope.taskId, nowEpochMs) == State.PENDING;
    }

    public synchronized State getState(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.getState(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean approve(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.approve(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean reject(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.reject(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean cancel(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.cancel(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean claimApproved(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.claimApproved(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean markCompleted(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.markCompleted(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean markFailed(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.markFailed(fingerprint, taskId, nowEpochMs);
    }
    public synchronized boolean isApproved(String fingerprint, String taskId, long nowEpochMs) {
        return intakeStore.isApproved(fingerprint, taskId, nowEpochMs);
    }
    public synchronized List<String> pendingTaskIds(String fingerprint, long nowEpochMs) {
        return intakeStore.pendingTaskIds(fingerprint, nowEpochMs);
    }
}
