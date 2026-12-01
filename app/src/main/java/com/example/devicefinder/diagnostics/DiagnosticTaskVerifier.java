package com.example.devicefinder.diagnostics;

import com.example.devicefinder.Rescue2AdminTrustStore;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Authenticates and binds a signed diagnostic task before replay checks or execution. */
public final class DiagnosticTaskVerifier {
    public static final class Result {
        public final boolean accepted;
        public final String errorCode;
        public final DiagnosticTaskEnvelope envelope;
        /** True only when this result also passed and consumed the durable replay guard. */
        public final boolean replayProtected;
        private Result(boolean ok, String code, DiagnosticTaskEnvelope task) {
            this(ok, code, task, false);
        }
        private Result(boolean ok, String code, DiagnosticTaskEnvelope task, boolean replayProtected) {
            accepted = ok;
            errorCode = code;
            envelope = task;
            this.replayProtected = replayProtected;
        }
    }

    private DiagnosticTaskVerifier() {}

    /**
     * Preferred atomic intake path. Signature/target/expiry checks run first, then administrator
     * trust is checked again immediately before the single SQLite transaction that consumes
     * task+nonce replay identities and creates PENDING consent.
     */
    public static Result verifyAndRegisterPending(String encodedJson, byte[] signature,
            String localParticipantId, long nowEpochMs, Rescue2AdminTrustStore trustStore,
            DiagnosticTaskIntakeStore intakeStore) {
        Result verified = verify(encodedJson, signature, localParticipantId, nowEpochMs, trustStore);
        if (!verified.accepted) return verified;
        if (intakeStore == null || trustStore == null
                || !trustStore.isTrusted(verified.envelope.adminKeyFingerprint))
            return new Result(false, "UNTRUSTED_ADMIN_OR_UNAVAILABLE", null);
        if (!intakeStore.acceptOnceAndRegisterPending(verified.envelope, nowEpochMs))
            return new Result(false, "REPLAYED_CAPACITY_OR_UNAVAILABLE", null);
        return new Result(true, "OK", verified.envelope, true);
    }

    /** @deprecated Use verifyAndRegisterPending so replay and initial consent commit atomically. */
    @Deprecated
    public static Result verifyAndConsume(String encodedJson, byte[] signature,
            String localParticipantId, long nowEpochMs, Rescue2AdminTrustStore trustStore,
            DiagnosticTaskReplayStore replayStore) {
        Result verified = verify(encodedJson, signature, localParticipantId, nowEpochMs, trustStore);
        if (!verified.accepted) return verified;
        if (replayStore == null || !replayStore.acceptOnce(verified.envelope, nowEpochMs))
            return new Result(false, "REPLAYED_OR_UNAVAILABLE", null);
        return new Result(true, "OK", verified.envelope, true);
    }

    public static Result verify(String encodedJson, byte[] signature,
            String localParticipantId, long nowEpochMs, Rescue2AdminTrustStore trustStore) {
        if (trustStore == null || localParticipantId == null || localParticipantId.isEmpty())
            return new Result(false, "INVALID_CONTEXT", null);
        final DiagnosticTaskEnvelope envelope;
        try {
            envelope = DiagnosticTaskEnvelope.fromJson(encodedJson);
        } catch (Exception malformed) {
            return new Result(false, "MALFORMED_TASK", null);
        }
        byte[] canonical = envelope.toJson().getBytes(StandardCharsets.UTF_8);
        byte[] supplied = encodedJson.getBytes(StandardCharsets.UTF_8);
        if (!Arrays.equals(canonical, supplied))
            return new Result(false, "NON_CANONICAL_TASK", null);
        if (!envelope.isValidAt(nowEpochMs))
            return new Result(false, "TASK_EXPIRED", null);
        if (!envelope.targetParticipantIds.contains(localParticipantId))
            return new Result(false, "WRONG_TARGET", null);
        if (!trustStore.isTrusted(envelope.adminKeyFingerprint))
            return new Result(false, "UNTRUSTED_ADMIN", null);
        if (!trustStore.verify(envelope.adminKeyFingerprint, canonical, signature))
            return new Result(false, "INVALID_SIGNATURE", null);
        return new Result(true, "OK", envelope);
    }
}
