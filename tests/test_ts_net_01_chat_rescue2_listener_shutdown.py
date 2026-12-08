"""Isolated subprocess probes for chat.py and rescue2.py listener teardown.

These tests import the real production modules and start their real HTTP/UDP
listener functions on temporary ports. Only discovery/recovery side effects
are stubbed; listener creation and serve_forever/recvfrom loops remain real.
"""
import os
import signal
import socket
import subprocess
import sys
import tempfile
import textwrap
import time
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


class ChatAndRescue2ListenerShutdownTests(unittest.TestCase):
    def _free_port(self, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _wait(self, predicate, timeout=8):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if predicate():
                return True
            time.sleep(0.025)
        return False

    def _can_bind(self, port, kind):
        with socket.socket(socket.AF_INET, kind) as sock:
            try:
                sock.bind(("127.0.0.1", port))
                return True
            except OSError:
                return False

    def _run_child(self, script, ports, signal_number=None, expected_returncode=0):
        with tempfile.TemporaryDirectory(prefix="ts-net-listener-stop-") as tmp:
            env = os.environ.copy()
            env["TS_NET_REPO_ROOT"] = str(ROOT)
            env["TS_NET_TMP"] = tmp
            env["TS_NET_TCP"] = str(ports[0])
            env["TS_NET_UDP"] = str(ports[1])
            log_path = Path(tmp) / "child.log"
            with log_path.open("w", encoding="utf-8") as log_file:
                proc = subprocess.Popen(
                    [sys.executable, "-u", "-c", textwrap.dedent(script)],
                    cwd=tmp, env=env, stdout=log_file, stderr=subprocess.STDOUT,
                )
                try:
                    http_ready = self._wait(lambda: not self._can_bind(ports[0], socket.SOCK_STREAM))
                    self.assertTrue(http_ready,
                                    "HTTP listener did not bind; child_exit=%r log=%s" %
                                    (proc.poll(), log_path.read_text(encoding="utf-8", errors="replace")))
                    udp_ready = self._wait(lambda: not self._can_bind(ports[1], socket.SOCK_DGRAM))
                    self.assertTrue(udp_ready,
                                    "UDP listener did not bind; child_exit=%r log=%s" %
                                    (proc.poll(), log_path.read_text(encoding="utf-8", errors="replace")))
                    if signal_number is not None:
                        proc.send_signal(signal_number)
                    code = proc.wait(timeout=8)
                    self.assertEqual(expected_returncode, code,
                                     "unexpected service subprocess exit code")
                    self.assertTrue(self._wait(lambda: self._can_bind(ports[0], socket.SOCK_STREAM)),
                                    "HTTP port remained bound after process exit")
                    self.assertTrue(self._wait(lambda: self._can_bind(ports[1], socket.SOCK_DGRAM)),
                                    "UDP port remained bound after process exit")
                finally:
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=5)

    def test_chat_real_http_and_udp_listeners_exit_on_sigint_process_shutdown(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import os, sys
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import chat
            chat.WEB_PORT = int(os.environ["TS_NET_TCP"])
            chat.UDP_PORT = int(os.environ["TS_NET_UDP"])
            chat.CHAT_DB = os.path.join(os.environ["TS_NET_TMP"], "chat.sqlite3")
            chat.is_server2_running = lambda: False
            chat._start_v2_recovery_retry_worker = lambda: None
            chat.send_startup_peer_beacon = lambda *a, **k: False
            chat.get_subnet_broadcasts = lambda: ()
            chat._run_service()
        """
        self._run_child(script, (tcp, udp), signal.SIGINT)

    def test_rescue2_real_log_and_udp_listeners_exit_gracefully_when_menu_returns(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue.log")
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            rescue2.is_termux = lambda: False
            rescue2._restore_chat_history = lambda: []
            builtins.input = lambda prompt="": "0"
            rescue2._run_service()
        """
        self._run_child(script, (tcp, udp))



    def test_chat_real_http_and_udp_listeners_exit_gracefully_on_sigterm(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import os, sys
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import chat
            chat.WEB_PORT = int(os.environ["TS_NET_TCP"])
            chat.UDP_PORT = int(os.environ["TS_NET_UDP"])
            chat.CHAT_DB = os.path.join(os.environ["TS_NET_TMP"], "chat-sigterm.sqlite3")
            chat.is_server2_running = lambda: False
            chat._start_v2_recovery_retry_worker = lambda: None
            chat.send_startup_peer_beacon = lambda *a, **k: False
            chat.get_subnet_broadcasts = lambda: ()
            chat._run_service()
        """
        self._run_child(script, (tcp, udp), signal.SIGTERM, expected_returncode=0)

    def test_rescue2_real_log_and_udp_listeners_exit_gracefully_on_sigterm(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys, threading
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            builtins.input = lambda prompt="": threading.Event().wait(30) or "0"
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-sigterm.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-sigterm.log")
            rescue2._start_v2_recovery_retry_worker = lambda: None
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            rescue2.is_termux = lambda: False
            rescue2._restore_chat_history = lambda: []
            rescue2._run_service()
        """
        self._run_child(script, (tcp, udp), signal.SIGTERM, expected_returncode=0)


    def test_rescue2_real_log_udp_and_recovery_worker_exit_on_sigint(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys, threading
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-sigint.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-sigint.log")
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            rescue2.is_termux = lambda: False
            rescue2._restore_chat_history = lambda: []
            builtins.input = lambda prompt="": threading.Event().wait(30) or "0"
            rescue2._run_service()
        """
        self._run_child(script, (tcp, udp), signal.SIGINT, expected_returncode=0)


if __name__ == "__main__":
    unittest.main()

    def test_rescue2_second_sigterm_during_shutdown_does_not_interrupt_cleanup(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys, threading, time
            from pathlib import Path
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-double-sigterm.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-double-sigterm.log")
            rescue2._start_v2_recovery_retry_worker = lambda: None
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            rescue2.is_termux = lambda: False
            rescue2._restore_chat_history = lambda: []
            builtins.input = lambda prompt="": threading.Event().wait(30) or "0"

            dispatcher = rescue2._V2_PACKET_DISPATCHER
            original_request = rescue2.ProcessShutdownCoordinator.request_shutdown
            def tracked_request(self, reason="requested"):
                if str(reason).startswith("signal:"):
                    with open("shutdown-requests.log", "a", encoding="utf-8") as handle:
                        handle.write(str(reason) + "\\n")
                return original_request(self, reason)
            rescue2.ProcessShutdownCoordinator.request_shutdown = tracked_request
            original_drain = dispatcher.drain
            def held_drain(timeout_seconds=1.0):
                Path("drain-entered").touch()
                deadline = time.monotonic() + 5.0
                while not Path("release-drain").exists() and time.monotonic() < deadline:
                    time.sleep(0.01)
                return original_drain(timeout_seconds)
            dispatcher.drain = held_drain
            rescue2._run_service()
        """
        with tempfile.TemporaryDirectory(prefix="ts-net-rescue-double-sigterm-") as tmp:
            env = os.environ.copy()
            env.update({
                "TS_NET_REPO_ROOT": str(ROOT),
                "TS_NET_TMP": tmp,
                "TS_NET_TCP": str(tcp),
                "TS_NET_UDP": str(udp),
            })
            log_path = Path(tmp) / "child.log"
            with log_path.open("w", encoding="utf-8") as log_file:
                proc = subprocess.Popen(
                    [sys.executable, "-u", "-c", textwrap.dedent(script)],
                    cwd=tmp, env=env, stdout=log_file, stderr=subprocess.STDOUT,
                )
                try:
                    self.assertTrue(self._wait(lambda: not self._can_bind(tcp, socket.SOCK_STREAM)),
                                    "Rescue2 HTTP listener did not bind")
                    self.assertTrue(self._wait(lambda: not self._can_bind(udp, socket.SOCK_DGRAM)),
                                    "Rescue2 UDP listener did not bind")
                    proc.send_signal(signal.SIGTERM)
                    self.assertTrue(self._wait(lambda: Path(tmp, "drain-entered").exists()),
                                    "first SIGTERM did not enter coordinator drain")
                    proc.send_signal(signal.SIGTERM)
                    self.assertTrue(self._wait(
                        lambda: Path(tmp, "shutdown-requests.log").exists()
                        and len(Path(tmp, "shutdown-requests.log").read_text(encoding="utf-8").splitlines()) >= 2),
                        "second SIGTERM was not dispatched to the shutdown handler")
                    Path(tmp, "release-drain").touch()
                    code = proc.wait(timeout=8)
                    output = log_path.read_text(encoding="utf-8", errors="replace")
                    self.assertEqual(0, code, "second SIGTERM interrupted cleanup: " + output)
                    self.assertIn("rescue2 shutdown report: ", output)
                    self.assertTrue(self._wait(lambda: self._can_bind(tcp, socket.SOCK_STREAM)),
                                    "HTTP port remained bound after double SIGTERM")
                    self.assertTrue(self._wait(lambda: self._can_bind(udp, socket.SOCK_DGRAM)),
                                    "UDP port remained bound after double SIGTERM")
                finally:
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=5)

