package com.example.devicefinder;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketException;

/**
 * The production path-authorized UDP sender. It owns no socket or lease; each call must
 * carry the exact captured context, which is revalidated by LanChatDispatchContext and
 * LanDispatchGate immediately before the datagram is emitted.
 */
final class LanChatPathDatagramSender {
    private final LanDispatchGate gate;
    private final LanPathLifecycle lifecycle;

    LanChatPathDatagramSender(LanDispatchGate gate, LanPathLifecycle lifecycle) {
        if (gate == null || lifecycle == null) {
            throw new IllegalArgumentException("path gate and lifecycle required");
        }
        this.gate = gate;
        this.lifecycle = lifecycle;
    }

    void send(LanChatDispatchContext context, DatagramPacket packet) throws IOException {
        if (context == null || packet == null || context.socket == null || context.socket.isClosed()) {
            throw new SocketException("UDP socket or Lease context unavailable before send");
        }
        final DatagramSocket socket = context.socket;
        final boolean dispatched;
        try {
            dispatched = context.dispatch(gate, lifecycle, () -> {
                if (socket.isClosed()) throw new SocketException("UDP socket closed inside dispatch gate");
                socket.send(packet);
            });
        } catch (IOException failure) {
            throw failure;
        } catch (Exception failure) {
            SocketException wrapped = new SocketException(
                    "LAN UDP dispatch authorization failed: " + failure.getClass().getSimpleName());
            wrapped.initCause(failure);
            throw wrapped;
        }
        if (!dispatched) throw new SocketException("LAN UDP dispatch context is stale");
    }
}
