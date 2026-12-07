import threading
import time
import unittest

from lan_p2p_core import BoundedPacketDispatcher, ProcessShutdownCoordinator


class ProcessShutdownCoordinatorTests(unittest.TestCase):
    def test_shutdown_orders_quiesce_admission_drain_revoke_and_resource_close(self):
        order = []
        dispatcher = BoundedPacketDispatcher(lambda *args: order.append("handled"), "coordinator")
        self.assertTrue(dispatcher.submit({"type": "chat.message", "id": "x"}, None, None))
        coordinator = ProcessShutdownCoordinator(
            dispatcher,
            stop_accepting=lambda: order.append("quiesce"),
            revoke_sends=lambda: order.append("revoke"),
            close_resources=lambda: order.append("resources"),
        )
        report = coordinator.shutdown(timeout_seconds=1)
        self.assertEqual("STOPPED", coordinator.state)
        self.assertFalse(report["timed_out"])
        self.assertEqual(["quiesce", "handled", "revoke", "resources"], order)
        self.assertEqual("STOPPED", report["state"])
        self.assertEqual(1, report["dispatcher"]["completed"])

    def test_shutdown_timeout_is_reported_before_send_revocation_and_cleanup(self):
        started = threading.Event()
        release = threading.Event()
        order = []

        def handler(*args):
            started.set()
            release.wait(2)

        dispatcher = BoundedPacketDispatcher(handler, "coordinator-timeout")
        self.assertTrue(dispatcher.submit({"type": "chat.message"}, None, None))
        self.assertTrue(started.wait(1))
        coordinator = ProcessShutdownCoordinator(
            dispatcher,
            stop_accepting=lambda: order.append("quiesce"),
            revoke_sends=lambda: order.append("revoke"),
            close_resources=lambda: order.append("resources"),
        )
        report = coordinator.shutdown(timeout_seconds=0.01)
        self.assertTrue(report["timed_out"])
        self.assertGreater(report["dispatcher"]["workers_alive"], 0)
        self.assertEqual(["quiesce", "revoke", "resources"], order)
        release.set()
        for worker in dispatcher._workers:
            worker.join(1)
        self.assertEqual("STOPPED", coordinator.state)

    def test_concurrent_shutdown_callers_share_one_cleanup_execution(self):
        entered = threading.Event()
        release = threading.Event()
        calls = []

        def close_resources():
            calls.append("close")
            entered.set()
            release.wait(2)

        dispatcher = BoundedPacketDispatcher(lambda *args: None, "coordinator-concurrent")
        coordinator = ProcessShutdownCoordinator(dispatcher, close_resources=close_resources)
        reports = []
        first = threading.Thread(target=lambda: reports.append(coordinator.shutdown(1)))
        second = threading.Thread(target=lambda: reports.append(coordinator.shutdown(1)))
        first.start()
        self.assertTrue(entered.wait(1))
        second.start()
        time.sleep(0.02)
        self.assertEqual(["close"], calls)
        release.set()
        first.join(1)
        second.join(1)
        self.assertFalse(first.is_alive())
        self.assertFalse(second.is_alive())
        self.assertEqual(2, len(reports))
        self.assertEqual(reports[0], reports[1])
        self.assertEqual(["close"], calls)

    def test_cleanup_callback_overrun_is_reported_not_hidden(self):
        dispatcher = BoundedPacketDispatcher(lambda *args: None, "coordinator-overrun")
        coordinator = ProcessShutdownCoordinator(
            dispatcher, close_resources=lambda: time.sleep(0.03))
        report = coordinator.shutdown(timeout_seconds=0.005)
        self.assertTrue(report["timed_out"])
        self.assertTrue(report["budget_exceeded"])
        self.assertIn("close_resources:callback_overran_budget", report["errors"])
        self.assertIn("shutdown:deadline_exceeded", report["errors"])

    def test_signal_request_only_sets_event_and_shutdown_is_idempotent(self):
        dispatcher = BoundedPacketDispatcher(lambda *args: None, "coordinator-signal")
        order = []
        coordinator = ProcessShutdownCoordinator(
            dispatcher, close_resources=lambda: order.append("close"))
        coordinator.handle_signal(15, None)
        self.assertTrue(coordinator.requested)
        self.assertTrue(coordinator.wait_for_request(0))
        first = coordinator.shutdown(timeout_seconds=1)
        second = coordinator.shutdown(timeout_seconds=1)
        self.assertEqual(first, second)
        self.assertEqual(["close"], order)
        self.assertEqual("STOPPED", coordinator.state)


if __name__ == "__main__":
    unittest.main()
