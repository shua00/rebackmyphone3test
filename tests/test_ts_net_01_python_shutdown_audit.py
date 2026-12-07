"""Stage-0 regression tests for Python LAN P2P dispatcher shutdown.

These tests verify the fixed admission linearization and truthful bounded-drain
report. Passing means the dispatcher now reports the actual shutdown outcome.
"""
import threading
import time
import unittest

from lan_p2p_core import BoundedPacketDispatcher


class PythonDispatcherShutdownAuditTests(unittest.TestCase):
    def test_close_waits_for_atomic_submit_and_drains_admitted_packet(self):
        handled = []
        dispatcher = BoundedPacketDispatcher(
            lambda envelope, sock, addr: handled.append(envelope["id"]),
            "shutdown-close-submit-regression",
            ack_capacity=1,
            peer_capacity=1,
            message_capacity=1,
        )
        target_queue = dispatcher._message_queue
        original_put_nowait = target_queue.put_nowait
        put_entered = threading.Event()
        allow_put = threading.Event()
        submit_result = []
        close_result = []

        def paused_put(item):
            put_entered.set()
            if not allow_put.wait(3):
                raise TimeoutError("test did not release paused submit")
            return original_put_nowait(item)

        target_queue.put_nowait = paused_put
        submitter = threading.Thread(target=lambda: submit_result.append(
            dispatcher.submit({"type": "chat.message", "id": "admitted"}, None, None)))
        submitter.start()
        self.assertTrue(put_entered.wait(2))
        closer = threading.Thread(target=lambda: close_result.append(
            dispatcher.close(timeout_seconds=1.0)))
        closer.start()
        time.sleep(0.05)
        self.assertTrue(closer.is_alive(),
                        "close cannot overtake submit while it owns admission lock")
        allow_put.set()
        submitter.join(2)
        closer.join(2)
        self.assertFalse(submitter.is_alive())
        self.assertFalse(closer.is_alive())
        self.assertEqual([True], submit_result)
        self.assertEqual(["admitted"], handled)
        self.assertEqual(1, close_result[0]["accepted"])
        self.assertEqual(1, close_result[0]["completed"])
        self.assertFalse(close_result[0]["timed_out"])
        self.assertEqual(0, target_queue.qsize())

    def test_close_timeout_reports_inflight_and_queued_work(self):
        started = threading.Event()
        release = threading.Event()
        handled = []

        def handler(envelope, sock, addr):
            handled.append(envelope["id"])
            if envelope["id"] == "blocked":
                started.set()
                release.wait(3)

        dispatcher = BoundedPacketDispatcher(
            handler, "shutdown-drain-report",
            ack_capacity=2, peer_capacity=2, message_capacity=2)
        self.assertTrue(dispatcher.submit(
            {"type": "chat.message", "id": "blocked"}, None, None))
        self.assertTrue(started.wait(2))
        self.assertTrue(dispatcher.submit(
            {"type": "chat.message", "id": "queued"}, None, None))

        before = time.monotonic()
        report = dispatcher.close(timeout_seconds=0.05)
        elapsed = time.monotonic() - before
        self.assertLess(elapsed, 0.5)
        self.assertTrue(report["timed_out"])
        self.assertEqual(1, report["in_flight"])
        self.assertEqual(1, report["queue_depth"])
        self.assertGreater(report["workers_alive"], 0)
        self.assertEqual(["blocked"], handled)

        release.set()
        dispatcher._message_queue.join()
        for worker in dispatcher._workers:
            worker.join(1)
        final_report = dispatcher.shutdown_report()
        self.assertEqual(["blocked", "queued"], handled)
        self.assertEqual(2, final_report["completed"])
        self.assertFalse(final_report["timed_out"])


if __name__ == "__main__":
    unittest.main()
