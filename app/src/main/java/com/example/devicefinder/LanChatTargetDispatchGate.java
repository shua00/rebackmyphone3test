package com.example.devicefinder;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Serializes only operations that can change or consume one message/peer delivery state.
 *
 * <p>The caller must perform the durable ACK mutation and the final target-state check plus
 * datagram dispatch inside the same {@link #runExclusive} scope. The gate deliberately does
 * not own SQLite, sockets, executors, path generations, or retry policy.</p>
 *
 * <p>Entries are reference-counted while callers are waiting or executing, then removed.
 * The map therefore represents only currently active target operations, not message history.</p>
 */
final class LanChatTargetDispatchGate {
    interface Operation<T> {
        T run() throws Exception;
    }

    private static final class Entry {
        // Fair ordering prevents a stream of fragment sends from indefinitely overtaking an ACK.
        final ReentrantLock lock = new ReentrantLock(true);
        int users;
    }

    private final Map<String, Entry> entries = new HashMap<>();

    private static String keyFor(String messageId, String peerId) {
        return messageId.length() + ":" + messageId + peerId;
    }

    <T> T runExclusive(String messageId, String peerId, Operation<T> operation)
            throws Exception {
        if (messageId == null || messageId.isEmpty()
                || peerId == null || peerId.isEmpty() || operation == null) {
            throw new IllegalArgumentException("messageId, peerId and operation are required");
        }
        final String key = keyFor(messageId, peerId);
        final Entry entry;
        synchronized (entries) {
            Entry existing = entries.get(key);
            if (existing == null) {
                existing = new Entry();
                entries.put(key, existing);
            }
            existing.users++;
            entry = existing;
        }

        entry.lock.lock();
        try {
            return operation.run();
        } finally {
            entry.lock.unlock();
            synchronized (entries) {
                entry.users--;
                if (entry.users == 0 && entries.get(key) == entry) {
                    entries.remove(key);
                }
            }
        }
    }

    int activeEntryCountForTest() {
        synchronized (entries) {
            return entries.size();
        }
    }

    boolean hasQueuedWaitersForTest(String messageId, String peerId) {
        if (messageId == null || peerId == null) return false;
        synchronized (entries) {
            Entry entry = entries.get(keyFor(messageId, peerId));
            return entry != null && entry.lock.hasQueuedThreads();
        }
    }
}
