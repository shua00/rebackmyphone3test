package com.example.devicefinder.diagnostics;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import com.example.devicefinder.Rescue2AdminTrustStore;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Executes only the signed task's registered read-only probes after explicit device consent. */
public final class DiagnosticTaskRunAdapter {
    interface TrustCheck { boolean isTrusted(String fingerprint); }
    private DiagnosticTaskRunAdapter() {}

    public static DiagnosticRun execute(Context context, DiagnosticTaskVerifier.Result verification,
            Rescue2AdminTrustStore trustStore, DiagnosticTaskConsentStore consentStore,
            DiagnosticRunHistoryStore history,
            long nowEpochMs, DiagnosticExecutor.Cancellation cancellation,
            DiagnosticExecutor.Listener progress) throws Exception {
        return executeWithProbes(context, verification, trustStore, consentStore, history,
                nowEpochMs, cancellation, progress,
                DiagnosticProbeCatalog.localReadOnlyTests(context));
    }

    /** Package-private seam for deterministic lifecycle tests; production uses the fixed catalog. */
    static DiagnosticRun executeWithProbes(Context context, DiagnosticTaskVerifier.Result verification,
            Rescue2AdminTrustStore trustStore, DiagnosticTaskConsentStore consentStore,
            DiagnosticRunHistoryStore history,
            long nowEpochMs, DiagnosticExecutor.Cancellation cancellation,
            DiagnosticExecutor.Listener progress,
            List<DiagnosticExecutor.TestCase> registeredProbes) throws Exception {
        if (trustStore == null) throw new SecurityException("Administrator trust store is required");
        return executeWithTrustCheck(context, verification, trustStore, consentStore, history,
                nowEpochMs, cancellation, progress, registeredProbes,
                new TrustCheck() {
                    @Override public boolean isTrusted(String fingerprint) {
                        return trustStore.isTrusted(fingerprint);
                    }
                });
    }

    static DiagnosticRun executeWithTrustCheck(Context context,
            DiagnosticTaskVerifier.Result verification, Rescue2AdminTrustStore trustStore,
            DiagnosticTaskConsentStore consentStore, DiagnosticRunHistoryStore history,
            long nowEpochMs, DiagnosticExecutor.Cancellation cancellation,
            DiagnosticExecutor.Listener progress, List<DiagnosticExecutor.TestCase> registeredProbes,
            TrustCheck trustCheck) throws Exception {
        if (context == null || verification == null || !verification.accepted
                || !verification.replayProtected || verification.envelope == null
                || trustStore == null || trustCheck == null || consentStore == null || history == null)
            throw new SecurityException("A verified task, device consent and history store are required");
        DiagnosticTaskEnvelope envelope = verification.envelope;
        if (!trustCheck.isTrusted(envelope.adminKeyFingerprint))
            throw new SecurityException("Rescue2 administrator trust was revoked");
        if (!consentStore.isApproved(envelope.adminKeyFingerprint, envelope.taskId, nowEpochMs))
            throw new SecurityException("Diagnostic task has not been explicitly approved on this device");

        List<DiagnosticExecutor.TestCase> selected = selectRequestedProbes(
                registeredProbes, envelope.probeIds);
        // The check above provides a clear consent error; this atomic transition is the
        // authoritative gate. Only one caller can move APPROVED -> RUNNING before Probe work.
        if (!consentStore.claimApproved(envelope.adminKeyFingerprint, envelope.taskId, nowEpochMs))
            throw new SecurityException("Diagnostic task is already claimed or no longer approved");
        // Trust may be revoked after the initial check/claim. Re-read it at the execution
        // boundary so a revoked administrator cannot start Probe work.
        if (!trustCheck.isTrusted(envelope.adminKeyFingerprint)) {
            consentStore.markFailed(envelope.adminKeyFingerprint, envelope.taskId, nowEpochMs);
            throw new SecurityException("Rescue2 administrator trust was revoked before Probe execution");
        }

        String runId = UUID.nameUUIDFromBytes((envelope.adminKeyFingerprint + ":"
                + envelope.taskId).getBytes(StandardCharsets.UTF_8)).toString();
        String appVersion = "unknown";
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (info.versionName != null && !info.versionName.trim().isEmpty()) appVersion = info.versionName;
        } catch (Exception ignored) { }
        String model = (Build.MANUFACTURER + " " + Build.MODEL).trim();
        DiagnosticRun.Metadata metadata = new DiagnosticRun.Metadata(
                "rescue2_remote_diagnostic", runId, nowEpochMs, appVersion, "unknown",
                model.isEmpty() ? "unknown" : model, Build.VERSION.SDK_INT,
                DiagnosticProbeCatalog.detectNetworkType(context), "rescue2", "participant");
        DiagnosticRunRecorder recorder = new DiagnosticRunRecorder(DiagnosticRunRecorder.sqlite(history));
        final DiagnosticRun saved;
        try {
            saved = recorder.executeAndRecord(metadata, selected, selected.size(),
                    cancellation, progress);
        } catch (Exception failure) {
            consentStore.markFailed(envelope.adminKeyFingerprint, envelope.taskId, nowEpochMs);
            throw failure;
        }
        if (!consentStore.markCompleted(envelope.adminKeyFingerprint, envelope.taskId, nowEpochMs))
            throw new IllegalStateException("Diagnostic report saved but consent state could not be completed");
        return saved;
    }

    static List<DiagnosticExecutor.TestCase> selectRequestedProbes(
            List<DiagnosticExecutor.TestCase> registered, List<String> requestedIds) {
        if (registered == null || requestedIds == null || requestedIds.isEmpty())
            throw new IllegalArgumentException("Registered probes and requested probe IDs are required");
        Map<String, DiagnosticExecutor.TestCase> byId = new HashMap<>();
        for (DiagnosticExecutor.TestCase test : registered) {
            if (test == null || byId.put(test.id, test) != null)
                throw new IllegalArgumentException("Invalid or duplicate registered diagnostic probe");
        }
        ArrayList<DiagnosticExecutor.TestCase> selected = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (String id : requestedIds) {
            if (id == null || !seen.add(id))
                throw new IllegalArgumentException("Duplicate or invalid requested probe");
            DiagnosticExecutor.TestCase test = byId.get(id);
            if (test == null) throw new SecurityException("Probe is not registered: " + id);
            selected.add(test);
        }
        return java.util.Collections.unmodifiableList(selected);
    }
}
