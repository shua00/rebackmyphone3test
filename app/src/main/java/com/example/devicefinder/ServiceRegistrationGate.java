package com.example.devicefinder;

/**
 * Serializes service-owned external registrations with teardown.
 *
 * A registration action either completes before close() returns, or is rejected
 * after close() has won the race. The caller remains responsible for unregistering
 * resources published by an action that completed before close().
 */
final class ServiceRegistrationGate {
    private boolean closed;

    synchronized boolean runIfOpen(Runnable registration) {
        if (closed) return false;
        registration.run();
        return true;
    }

    synchronized void close() {
        closed = true;
    }

    synchronized boolean isClosed() {
        return closed;
    }
}
