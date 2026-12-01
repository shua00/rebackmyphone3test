package com.example.devicefinder;

import java.util.ArrayList;
import java.util.List;

/**
 * Production fragment receive ordering shared by TrackingService and Robolectric tests.
 * Socket, executor, ingress lease and UI ownership remain in TrackingService.
 */
final class LanChatFragmentReceiveCoordinator {
    interface IngressGuard {
        boolean isCurrent();
    }

    interface AckSender {
        boolean sendFragmentAck();
        boolean sendFinalAck();
    }

    interface InboxCommitter {
        boolean commit(String body, String displayName);
    }

    interface ReceiveGate {
        boolean tryAcquire(String receiveKey);
        void release(String receiveKey);
    }

    enum Status {
        REJECTED,
        STALE,
        PARTIAL,
        ASSEMBLY_BUSY,
        INBOX_COMMIT_FAILED,
        PROCESSING_FAILED,
        INBOX_COMMITTED,
        INBOX_COMMITTED_STALE,
        ALREADY_DELIVERED
    }

    static final class Result {
        final Status status;
        final boolean fragmentAckSent;
        final boolean cacheCleared;
        final boolean finalAckSent;
        final String failureType;

        private Result(Status status, boolean fragmentAckSent, boolean cacheCleared,
                boolean finalAckSent, String failureType) {
            this.status = status;
            this.fragmentAckSent = fragmentAckSent;
            this.cacheCleared = cacheCleared;
            this.finalAckSent = finalAckSent;
            this.failureType = failureType == null ? "" : failureType;
        }

        boolean inboxCommitted() {
            return status == Status.INBOX_COMMITTED
                    || status == Status.INBOX_COMMITTED_STALE
                    || status == Status.ALREADY_DELIVERED;
        }
    }

    private LanChatFragmentReceiveCoordinator() {}

    static Result receive(LanChatStore store, String receiverScope, String senderId,
            String messageId, int fragmentIndex, int fragmentCount, int totalBytes,
            String sha256, long createdAtMs, String base64Data, String displayName,
            long nowMs, IngressGuard ingress, AckSender acks,
            InboxCommitter inbox, ReceiveGate gate) {
        if (store == null || ingress == null || acks == null || inbox == null || gate == null) {
            return result(Status.REJECTED, false, false, false, "");
        }
        if (!ingress.isCurrent()) return result(Status.STALE, false, false, false, "");

        try {
            String state = store.storeIncomingFragment(receiverScope, senderId, messageId,
                    fragmentIndex, fragmentCount, totalBytes, sha256, createdAtMs,
                    base64Data, nowMs);

            if ("delivered".equals(state)) {
                if (!ingress.isCurrent()) return result(Status.STALE, false, false, false, "");
                boolean fragmentAckSent = acks.sendFragmentAck();
                if (!ingress.isCurrent()) {
                    return result(Status.INBOX_COMMITTED_STALE, fragmentAckSent, false, false, "");
                }
                boolean finalAckSent = acks.sendFinalAck();
                return result(Status.ALREADY_DELIVERED, fragmentAckSent, false, finalAckSent, "");
            }

            if (!("stored".equals(state) || "duplicate".equals(state) || "complete".equals(state))) {
                return result(Status.REJECTED, false, false, false, "");
            }
            if (!ingress.isCurrent()) return result(Status.STALE, false, false, false, "");
            boolean fragmentAckSent = acks.sendFragmentAck();
            if (!ingress.isCurrent()) return result(Status.STALE, fragmentAckSent, false, false, "");

            List<LanChatStore.IncomingFragment> cached = store.loadIncomingFragments(
                    receiverScope, senderId, messageId, nowMs);
            if (cached.size() != fragmentCount) {
                return result(Status.PARTIAL, fragmentAckSent, false, false, "");
            }

            String receiveKey = senderId + ":" + messageId;
            if (!gate.tryAcquire(receiveKey)) {
                return result(Status.ASSEMBLY_BUSY, fragmentAckSent, false, false, "");
            }
            try {
                ArrayList<LanP2pFragments.Fragment> ordered = new ArrayList<>(cached.size());
                for (LanChatStore.IncomingFragment part : cached) {
                    if (!receiverScope.equals(part.receiverScope)
                            || !senderId.equals(part.senderPeerId)
                            || !messageId.equals(part.messageId)
                            || part.fragmentCount != fragmentCount
                            || part.totalBytes != totalBytes
                            || part.createdAtMs != createdAtMs
                            || !sha256.equals(part.sha256)) {
                        throw new IllegalArgumentException("Fragment session metadata mismatch");
                    }
                    ordered.add(new LanP2pFragments.Fragment(part.fragmentIndex,
                            part.fragmentCount, part.totalBytes, part.sha256, part.base64Data));
                }
                String body = LanP2pFragments.assemble(ordered);
                if (!ingress.isCurrent()) {
                    return result(Status.STALE, fragmentAckSent, false, false, "");
                }
                if (!inbox.commit(body, displayName == null || displayName.isEmpty()
                        ? senderId : displayName)) {
                    return result(Status.INBOX_COMMIT_FAILED, fragmentAckSent, false, false, "");
                }

                boolean cacheCleared = store.deleteIncomingFragmentSession(
                        receiverScope, senderId, messageId);
                if (!ingress.isCurrent()) {
                    return result(Status.INBOX_COMMITTED_STALE, fragmentAckSent,
                            cacheCleared, false, "");
                }
                boolean finalAckSent = acks.sendFinalAck();
                return result(Status.INBOX_COMMITTED, fragmentAckSent,
                        cacheCleared, finalAckSent, "");
            } finally {
                gate.release(receiveKey);
            }
        } catch (Exception failure) {
            return result(Status.PROCESSING_FAILED, false, false, false,
                    failure.getClass().getSimpleName());
        }
    }

    private static Result result(Status status, boolean fragmentAckSent,
            boolean cacheCleared, boolean finalAckSent, String failureType) {
        return new Result(status, fragmentAckSent, cacheCleared, finalAckSent, failureType);
    }
}
