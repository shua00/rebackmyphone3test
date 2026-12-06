"""Stage-0 audit probes for Python LAN P2P shutdown races.

These tests intentionally demonstrate current lifecycle gaps. They do not change
production code and passing means the audit reproduced the behavior.
"""
import threading
import time
import unittest

from lan_p2p_core import BoundedPacketDispatcher


class PythonDispatcherShutdownAuditTests(unittest.TestCase):
    def test_close_can_finish_workers_before_an_inflight_submit_enqueues(self):
        handled = []
        dispatcher = BoundedPacketDispatcher(
            lambda envelope, sock, addr: handled.append(envelope["id"]),
            "shutdown-close-submit-audit",
            ack_capacity=1,
            peer_capacity=1,
            message_capacity=1,
        )
        queue = dispatcher._message_queue
        original_put_nowait = queue.put_nowait
        put_entered = threading.Event()
        allow_put = threading.Event()
        submit_result = []

        def paused_put(item):
            put_entered.set()
            if not allow_put.wait(3):
                raise TimeoutError("test did not release paused submit")
            return original_put_nowait(item)

        queue.put_nowait = paused_put
        submitter = threading.Thread(
            target=lambda: submit_result.append(
                dispatcher.submit({"type": "chat.message", "id": "orphan"}, None, None)
            ),
            name="audit-inflight-submit",
        )
        submitter.start()
        self.assertTrue(put_entered.wait(2), "submit did not reach queue admission")

        # All workers see closed + empty and exit while submit is paused before put.
        dispatcher.close(timeout_seconds=1.0)
        self.assertTrue(
            all(not worker.is_alive() for worker in dispatcher._workers),
            "workers should have exited before the paused enqueue is released",
        )

        allow_put.set()
        submitter.join(2)
        self.assertFalse(submitter.is_alive(), "submit thread did not finish")
        self.assertEqual([True], submit_result)
        self.assertEqual(1, queue.qsize())
        self.assertEqual([], handled)
        # submit returned True, but no worker remains to consume the accepted packet.

    def test_close_timeout_can_return_while_handler_and_queued_work_remain(self):
        started = threading.Event()
        release = threading.Event()
        handled = []

        def handler(envelope, sock, addr):
            handled.append(envelope["id"])
            if envelope["id"] == "blocked":
                started.set()
                release.wait(3)

        dispatcher = BoundedPacketDispatcher(
            handler,
            "shutdown-drain-audit",
            ack_capacity=2,
            peer_capacity=2,
            message_capacity=2,
        )
        self.assertTrue(dispatcher.submit(
            {"type": "chat.message", "id": "blocked"}, None, None))
        self.assertTrue(started.wait(2))
        self.assertTrue(dispatcher.submit(
            {"type": "chat.message", "id": "queued"}, None, None))

        before = time.monotonic()
        dispatcher.close(timeout_seconds=0.05)
        elapsed = time.monotonic() - before

        self.assertLess(elapsed, 0.5)
        self.assertTrue(any(worker.is_alive() for worker in dispatcher._workers))
        self.assertEqual(1, dispatcher._message_queue.qsize())
        self.assertEqual(["blocked"], handled)

        release.set()
        dispatcher._message_queue.join()
        for worker in dispatcher._workers:
            worker.join(1)
        self.assertEqual(["blocked", "queued"], handled)
        self.assertTrue(all(not worker.is_alive() for worker in dispatcher._workers))


if __name__ == "__main__":
    unittest.main()
