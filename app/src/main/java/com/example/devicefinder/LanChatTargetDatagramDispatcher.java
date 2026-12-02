package com.example.devicefinder;

/**
 * The production target-level dispatch seam: serialize the final durable ACK check with
 * exactly one datagram send. Socket/path authorization remains owned by the supplied sender
 * callback (TrackingService keeps its existing LanChatDispatchContext and Path Gate).
 */
final class LanChatTargetDatagramDispatcher {
    interface DatagramSend {
        void send() throws Exception;
    }

    private final LanChatTargetDispatchCoordinator coordinator;

    LanChatTargetDatagramDispatcher(LanChatTargetDispatchCoordinator coordinator) {
        if (coordinator == null) throw new IllegalArgumentException("coordinator required");
        this.coordinator = coordinator;
    }

    <T> T runExclusive(String messageId, String peerId,
            LanChatTargetDispatchGate.Operation<T> mutation) throws Exception {
        return coordinator.runExclusive(messageId, peerId, mutation);
    }

    boolean dispatchIfPending(String messageId, String peerId, int fragmentIndex,
            boolean completionProbe, DatagramSend send) throws Exception {
        if (send == null) throw new IllegalArgumentException("datagram sender required");
        return coordinator.dispatchIfPending(messageId, peerId, fragmentIndex,
                completionProbe, () -> {
                    send.send();
                    return true;
                });
    }
}
