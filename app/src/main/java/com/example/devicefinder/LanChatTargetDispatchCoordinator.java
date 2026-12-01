package com.example.devicefinder;

final class LanChatTargetDispatchCoordinator {
    interface TargetState {
        boolean isTargetAcked(String messageId, String peerId);
        boolean isTargetFragmentAcked(String messageId, String peerId, int fragmentIndex);
    }
    private final LanChatTargetDispatchGate gate;
    private final TargetState state;
    LanChatTargetDispatchCoordinator(LanChatTargetDispatchGate gate, TargetState state) {
        if (gate == null || state == null) throw new IllegalArgumentException("gate and state required");
        this.gate = gate; this.state = state;
    }
    <T> T runExclusive(String messageId, String peerId,
            LanChatTargetDispatchGate.Operation<T> operation) throws Exception {
        return gate.runExclusive(messageId, peerId, operation);
    }
    boolean dispatchIfPending(String messageId, String peerId, int fragmentIndex,
            boolean completionProbe, LanChatTargetDispatchGate.Operation<Boolean> dispatch) throws Exception {
        return gate.runExclusive(messageId, peerId, () -> {
            if (state.isTargetAcked(messageId, peerId)) return false;
            if (fragmentIndex >= 0 && !completionProbe
                    && state.isTargetFragmentAcked(messageId, peerId, fragmentIndex)) return false;
            return dispatch.run();
        });
    }
}
