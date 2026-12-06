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
            import os, sys, threading
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import chat
            from http.server import HTTPServer
            chat.WEB_PORT = int(os.environ["TS_NET_TCP"])
            chat.UDP_PORT = int(os.environ["TS_NET_UDP"])
            chat.CHAT_DB = os.path.join(os.environ["TS_NET_TMP"], "chat.sqlite3")
            chat._start_v2_recovery_retry_worker = lambda: None
            chat.send_startup_peer_beacon = lambda *a, **k: False
            chat.get_subnet_broadcasts = lambda: ()
            threading.Thread(target=chat.udp_listener, daemon=True).start()
            server = HTTPServer(("127.0.0.1", chat.WEB_PORT), chat.RequestHandler)
            try:
                server.serve_forever()
            except KeyboardInterrupt:
                pass
        """
        self._run_child(script, (tcp, udp), signal.SIGINT)

    def test_rescue2_real_log_and_udp_listeners_exit_when_main_returns(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys, threading
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue.log")
            rescue2._start_v2_recovery_retry_worker = lambda: None
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            import time
            threading.Thread(target=rescue2.start_log_receiver, daemon=True).start()
            threading.Thread(target=rescue2.udp_listener, daemon=True).start()
            deadline = time.monotonic() + 6
            while time.monotonic() < deadline and not (rescue2.RECEIVER_OK and rescue2.UDP_OK):
                time.sleep(0.02)
            if not (rescue2.RECEIVER_OK and rescue2.UDP_OK):
                raise RuntimeError("rescue2 listeners failed to become ready")
            builtins.input = lambda prompt="": "0"
            rescue2.main()
        """
        self._run_child(script, (tcp, udp))



    def test_chat_real_http_and_udp_listeners_are_reclaimed_by_os_after_sigterm(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import os, sys, threading
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import chat
            from http.server import HTTPServer
            chat.WEB_PORT = int(os.environ["TS_NET_TCP"])
            chat.UDP_PORT = int(os.environ["TS_NET_UDP"])
            chat.CHAT_DB = os.path.join(os.environ["TS_NET_TMP"], "chat-sigterm.sqlite3")
            chat._start_v2_recovery_retry_worker = lambda: None
            chat.send_startup_peer_beacon = lambda *a, **k: False
            chat.get_subnet_broadcasts = lambda: ()
            threading.Thread(target=chat.udp_listener, daemon=True).start()
            server = HTTPServer(("127.0.0.1", chat.WEB_PORT), chat.RequestHandler)
            server.serve_forever()
        """
        self._run_child(script, (tcp, udp), signal.SIGTERM, expected_returncode=-signal.SIGTERM)

    def test_rescue2_real_log_and_udp_listeners_are_reclaimed_by_os_after_sigterm(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import os, sys, threading, time
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-sigterm.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-sigterm.log")
            rescue2._start_v2_recovery_retry_worker = lambda: None
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            threading.Thread(target=rescue2.start_log_receiver, daemon=True).start()
            threading.Thread(target=rescue2.udp_listener, daemon=True).start()
            deadline = time.monotonic() + 6
            while time.monotonic() < deadline and not (rescue2.RECEIVER_OK and rescue2.UDP_OK):
                time.sleep(0.02)
            if not (rescue2.RECEIVER_OK and rescue2.UDP_OK):
                raise RuntimeError("rescue2 listeners failed to become ready")
            threading.Event().wait(30)
        """
        self._run_child(script, (tcp, udp), signal.SIGTERM, expected_returncode=-signal.SIGTERM)

if __name__ == "__main__":
    unittest.main()
