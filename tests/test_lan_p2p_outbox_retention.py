import os
import sqlite3
import tempfile
import threading
import time
import unittest

from lan_p2p_core import (
    MAX_PENDING_BODY_BYTES,
    MAX_PENDING_MESSAGES,
    OUTBOX_MESSAGE_TTL_MS,
    acknowledge_outgoing_message,
    ensure_outbox_retry_schema,
    expire_outbox_messages,
    load_outgoing_fragment_ack_bitmap,
    load_pending_outgoing_for_peer,
    mark_outgoing_attempt,
    persist_outgoing_message,
    record_outgoing_fragment_ack,
    record_peer,
)


class LanP2POutboxRetentionTests(unittest.TestCase):
    def setUp(self):
        fd, self.db_path = tempfile.mkstemp(prefix="lan-p2p-outbox-retention-")
        os.close(fd)
        self.addCleanup(lambda: os.path.exists(self.db_path) and os.unlink(self.db_path))
        self.assertTrue(ensure_outbox_retry_schema(self.db_path))

    def _persist(self, message_id, body="x", created_at_ms=None):
        return persist_outgoing_message(
            self.db_path, "sender-scope", "sender-peer", message_id,
            body, ["target-peer"], created_at_ms=created_at_ms)

    def test_pending_row_limit_is_200_and_terminal_history_does_not_consume_capacity(self):
        for index in range(MAX_PENDING_MESSAGES):
            self.assertTrue(self._persist("message-%03d" % index))
        self.assertFalse(self._persist("message-over-limit"))

        with sqlite3.connect(self.db_path) as conn:
            conn.execute(
                "UPDATE lan_outbox SET state='delivered' "
                "WHERE message_id IN ('message-000','message-001','message-002')")
        for index in range(3):
            self.assertTrue(self._persist("replacement-%d" % index))

        with sqlite3.connect(self.db_path) as conn:
            pending = conn.execute(
                "SELECT COUNT(*) FROM lan_outbox WHERE state NOT IN ('delivered','expired')"
            ).fetchone()[0]
            total = conn.execute("SELECT COUNT(*) FROM lan_outbox").fetchone()[0]
        self.assertEqual(MAX_PENDING_MESSAGES, pending)
        self.assertEqual(MAX_PENDING_MESSAGES + 3, total)

    def test_utf8_body_byte_limit_is_enforced_across_pending_rows(self):
        exact_limit = "a" * MAX_PENDING_BODY_BYTES
        self.assertTrue(self._persist("max-body", exact_limit))
        self.assertFalse(self._persist("body-over-limit", "b"))

        with sqlite3.connect(self.db_path) as conn:
            conn.execute("UPDATE lan_outbox SET state='delivered' WHERE message_id='max-body'")
        self.assertTrue(self._persist("after-terminal", "b"))

    def test_single_body_larger_than_eight_mib_is_rejected(self):
        too_large = "🙂" * (MAX_PENDING_BODY_BYTES // 4) + "a"
        self.assertGreater(len(too_large.encode("utf-8")), MAX_PENDING_BODY_BYTES)
        self.assertFalse(self._persist("too-large", too_large))
        with sqlite3.connect(self.db_path) as conn:
            self.assertEqual(0, conn.execute("SELECT COUNT(*) FROM lan_outbox").fetchone()[0])

    def test_ttl_marks_pending_row_expired_but_retains_message_and_recipient_history(self):
        self.assertTrue(record_peer(
            self.db_path, "sender-scope", "target-peer", "android", "svc",
            "192.0.2.10", 8888, status="active"))
        self.assertTrue(self._persist("ttl-message", "durable body🙂" * 1000))
        now_ms = int(time.time() * 1000)
        with sqlite3.connect(self.db_path) as conn:
            conn.execute(
                "UPDATE lan_outbox SET expires_at_ms=? WHERE message_id='ttl-message'",
                (now_ms - 1,))
        self.assertEqual(1, expire_outbox_messages(self.db_path, now_ms))

        with sqlite3.connect(self.db_path) as conn:
            row = conn.execute(
                "SELECT state,terminal_reason,body FROM lan_outbox WHERE message_id='ttl-message'"
            ).fetchone()
            target_count = conn.execute(
                "SELECT COUNT(*) FROM lan_outbox_targets WHERE message_id='ttl-message'"
            ).fetchone()[0]
        self.assertEqual(("expired", "ttl", "durable body🙂" * 1000), row)
        self.assertEqual(1, target_count)
        self.assertIsNone(load_outgoing_fragment_ack_bitmap(
            self.db_path, "ttl-message", "target-peer"))
        self.assertEqual([], load_pending_outgoing_for_peer(
            self.db_path, "sender-scope", "target-peer"))
        self.assertFalse(mark_outgoing_attempt(
            self.db_path, "ttl-message", "target-peer", "192.0.2.10", 8888))
        self.assertFalse(acknowledge_outgoing_message(
            self.db_path, "sender-scope", "ttl-message", "target-peer"))
        self.assertIsNone(record_outgoing_fragment_ack(
            self.db_path, "sender-scope", "ttl-message", "target-peer", 0,
            "192.0.2.10", 8888))
        with sqlite3.connect(self.db_path) as conn:
            self.assertEqual("expired", conn.execute(
                "SELECT state FROM lan_outbox WHERE message_id='ttl-message'"
            ).fetchone()[0])

    def test_expired_rows_are_excluded_from_capacity_before_a_new_insert(self):
        for index in range(MAX_PENDING_MESSAGES):
            self.assertTrue(self._persist("capacity-%03d" % index))
        now_ms = int(time.time() * 1000)
        with sqlite3.connect(self.db_path) as conn:
            conn.execute(
                "UPDATE lan_outbox SET expires_at_ms=? WHERE state NOT IN ('delivered','expired')",
                (now_ms - 1,))
        self.assertTrue(self._persist("after-expiry"))
        with sqlite3.connect(self.db_path) as conn:
            expired = conn.execute(
                "SELECT COUNT(*) FROM lan_outbox WHERE state='expired' AND terminal_reason='ttl'"
            ).fetchone()[0]
            pending = conn.execute(
                "SELECT COUNT(*) FROM lan_outbox WHERE state NOT IN ('delivered','expired')"
            ).fetchone()[0]
        self.assertEqual(MAX_PENDING_MESSAGES, expired)
        self.assertEqual(1, pending)

    def test_existing_database_is_migrated_and_old_rows_are_expired(self):
        legacy_path = self.db_path + ".legacy"
        self.addCleanup(lambda: os.path.exists(legacy_path) and os.unlink(legacy_path))
        created = int(time.time() * 1000) - OUTBOX_MESSAGE_TTL_MS - 1000
        with sqlite3.connect(legacy_path) as conn:
            conn.execute("""CREATE TABLE lan_outbox (
                message_id TEXT PRIMARY KEY NOT NULL,
                sender_scope TEXT NOT NULL,
                sender_peer_id TEXT NOT NULL,
                message_type TEXT NOT NULL DEFAULT 'chat',
                body TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL,
                protocol_version INTEGER NOT NULL DEFAULT 2,
                state TEXT NOT NULL DEFAULT 'pending',
                delivery_deadline_ms INTEGER NOT NULL DEFAULT 0
            )""")
            conn.execute(
                "INSERT INTO lan_outbox(message_id,sender_scope,sender_peer_id,body,created_at_ms,state) "
                "VALUES('legacy','sender-scope','sender-peer','old body',?,'pending')",
                (created,))
        self.assertTrue(ensure_outbox_retry_schema(legacy_path))
        with sqlite3.connect(legacy_path) as conn:
            columns = {row[1] for row in conn.execute("PRAGMA table_info(lan_outbox)")}
            row = conn.execute(
                "SELECT state,terminal_reason,expires_at_ms FROM lan_outbox WHERE message_id='legacy'"
            ).fetchone()
        self.assertIn("expires_at_ms", columns)
        self.assertIn("terminal_reason", columns)
        self.assertEqual(("expired", "ttl", created + OUTBOX_MESSAGE_TTL_MS), row)

    def test_idempotent_retry_of_existing_message_succeeds_at_capacity(self):
        for index in range(MAX_PENDING_MESSAGES):
            self.assertTrue(self._persist("idempotent-%03d" % index))
        self.assertTrue(self._persist("idempotent-000"))

    def test_concurrent_inserts_cannot_exceed_pending_row_limit(self):
        for index in range(MAX_PENDING_MESSAGES - 1):
            self.assertTrue(self._persist("concurrent-%03d" % index))
        barrier = threading.Barrier(3)
        results = []

        def insert(message_id):
            barrier.wait()
            results.append(self._persist(message_id))

        workers = [
            threading.Thread(target=insert, args=("race-a",)),
            threading.Thread(target=insert, args=("race-b",)),
        ]
        for worker in workers:
            worker.start()
        barrier.wait()
        for worker in workers:
            worker.join(10)
            self.assertFalse(worker.is_alive())

        self.assertEqual(1, sum(1 for result in results if result))
        with sqlite3.connect(self.db_path) as conn:
            pending = conn.execute(
                "SELECT COUNT(*) FROM lan_outbox WHERE state NOT IN ('delivered','expired')"
            ).fetchone()[0]
        self.assertEqual(MAX_PENDING_MESSAGES, pending)


if __name__ == "__main__":
    unittest.main()
