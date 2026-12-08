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

    def _port_refuses_connections(self, port):
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.15):
                return False
        except OSError:
            return True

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


    def test_chat_sigterm_drains_active_http_handler_and_real_recovery_worker(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import os, sys, time
            from pathlib import Path
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import chat
            chat.WEB_PORT = int(os.environ["TS_NET_TCP"])
            chat.UDP_PORT = int(os.environ["TS_NET_UDP"])
            chat.CHAT_DB = os.path.join(os.environ["TS_NET_TMP"], "chat-active-http.sqlite3")
            chat.is_server2_running = lambda: False
            chat.send_startup_peer_beacon = lambda *a, **k: False
            chat.get_subnet_broadcasts = lambda: ()

            original_start = chat._start_v2_recovery_retry_worker
            def start_real_recovery_worker():
                original_start()
                Path("recovery-started").touch()
            chat._start_v2_recovery_retry_worker = start_real_recovery_worker

            def held_get(self):
                Path("handler-started").touch()
                deadline = time.monotonic() + 8.0
                while not Path("release-handler").exists() and time.monotonic() < deadline:
                    time.sleep(0.01)
                self.send_response(200)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"ok")
                Path("handler-finished").touch()
            chat.RequestHandler.do_GET = held_get
            chat._run_service()
        """
        with tempfile.TemporaryDirectory(prefix="ts-net-chat-active-http-") as tmp:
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
                client = None
                try:
                    self.assertTrue(self._wait(lambda: not self._can_bind(tcp, socket.SOCK_STREAM)),
                                    "chat HTTP listener did not bind")
                    self.assertTrue(self._wait(lambda: not self._can_bind(udp, socket.SOCK_DGRAM)),
                                    "chat UDP listener did not bind")
                    self.assertTrue(self._wait(lambda: Path(tmp, "recovery-started").exists()),
                                    "chat real Recovery Worker did not start")
                    client = socket.create_connection(("127.0.0.1", tcp), timeout=3)
                    client.sendall(bytes.fromhex("474554202f68656c6420485454502f312e300d0a0d0a"))
                    self.assertTrue(self._wait(lambda: Path(tmp, "handler-started").exists()),
                                    "chat active HTTP handler did not start; child_exit=%r log=%s" %
                                    (proc.poll(), log_path.read_text(encoding="utf-8", errors="replace")))
                    proc.send_signal(signal.SIGTERM)
                    time.sleep(0.2)
                    self.assertIsNone(proc.poll(),
                                      "chat exited before its active synchronous HTTP handler returned")
                    Path(tmp, "release-handler").touch()
                    self.assertEqual(0, proc.wait(timeout=8),
                                     "chat did not finish shutdown after active HTTP handler returned")
                    output = log_path.read_text(encoding="utf-8", errors="replace")
                    self.assertTrue(Path(tmp, "handler-finished").exists(),
                                    "chat active HTTP handler did not finish")
                    report_line = next(line for line in output.splitlines()
                                       if line.startswith("chat.py shutdown report: "))
                    import json
                    report = json.loads(report_line.split(": ", 1)[1])
                    self.assertFalse(report["threads"]["recovery_worker"]["alive_after_join"])
                    self.assertTrue(self._wait(lambda: self._port_refuses_connections(tcp)),
                                    "chat HTTP listener still accepts connections")
                    self.assertTrue(self._wait(lambda: self._can_bind(udp, socket.SOCK_DGRAM)))
                finally:
                    if client is not None:
                        client.close()
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=5)

    def test_rescue2_sigterm_stops_real_recovery_worker(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys, threading
            from pathlib import Path
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-real-worker.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-real-worker.log")
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            rescue2.is_termux = lambda: False
            rescue2._restore_chat_history = lambda: []
            builtins.input = lambda prompt="": threading.Event().wait(30) or "0"
            original_start = rescue2._start_v2_recovery_retry_worker
            def start_real_recovery_worker():
                original_start()
                Path("recovery-started").touch()
            rescue2._start_v2_recovery_retry_worker = start_real_recovery_worker
            rescue2._run_service()
        """
        with tempfile.TemporaryDirectory(prefix="ts-net-rescue-real-worker-") as tmp:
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
                    self.assertTrue(self._wait(lambda: Path(tmp, "recovery-started").exists()),
                                    "Rescue2 real Recovery Worker did not start")
                    proc.send_signal(signal.SIGTERM)
                    self.assertEqual(0, proc.wait(timeout=8),
                                     "Rescue2 did not exit after SIGTERM")
                    output = log_path.read_text(encoding="utf-8", errors="replace")
                    report_line = next(line for line in output.splitlines()
                                       if line.startswith("rescue2 shutdown report: "))
                    import json
                    report = json.loads(report_line.split(": ", 1)[1])
                    self.assertFalse(report["threads"]["recovery_worker"]["alive_after_join"])
                    self.assertTrue(self._wait(lambda: self._can_bind(tcp, socket.SOCK_STREAM)))
                    self.assertTrue(self._wait(lambda: self._can_bind(udp, socket.SOCK_DGRAM)))
                finally:
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=5)



    def test_rescue2_sigterm_waits_for_active_log_http_handler(self):
        tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
        script = """
            import builtins, os, sys, time, threading
            from pathlib import Path
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import rescue2
            rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
            rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
            rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-active-http.sqlite3")
            rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-active-http.log")
            rescue2._start_v2_recovery_retry_worker = lambda: None
            rescue2.send_startup_peer_beacon = lambda *a, **k: False
            rescue2.directed_broadcast_addresses = lambda paths: ()
            rescue2.enumerate_ipv4_paths = lambda: ()
            rescue2.get_subnet_broadcast = lambda: None
            rescue2.is_termux = lambda: False
            rescue2._restore_chat_history = lambda: []
            builtins.input = lambda prompt="": threading.Event().wait(30) or "0"

            def held_get(self):
                Path("handler-started").touch()
                deadline = time.monotonic() + 8.0
                while not Path("release-handler").exists() and time.monotonic() < deadline:
                    time.sleep(0.01)
                self.send_response(200)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"ok")
                Path("handler-finished").touch()
            rescue2.LogReceiver.do_GET = held_get
            original_server_close = rescue2.ThreadingHTTPServer.server_close
            def tracked_server_close(self):
                Path("server-close-entered").touch()
                return original_server_close(self)
            rescue2.ThreadingHTTPServer.server_close = tracked_server_close
            rescue2._run_service()
        """
        with tempfile.TemporaryDirectory(prefix="ts-net-rescue-active-http-") as tmp:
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
                client = None
                try:
                    self.assertTrue(self._wait(lambda: not self._can_bind(tcp, socket.SOCK_STREAM)),
                                    "Rescue2 HTTP listener did not bind")
                    self.assertTrue(self._wait(lambda: not self._can_bind(udp, socket.SOCK_DGRAM)),
                                    "Rescue2 UDP listener did not bind")
                    client = socket.create_connection(("127.0.0.1", tcp), timeout=3)
                    client.sendall(bytes.fromhex("474554202f68656c6420485454502f312e300d0a0d0a"))
                    self.assertTrue(self._wait(lambda: Path(tmp, "handler-started").exists()),
                                    "Rescue2 active HTTP handler did not start")
                    proc.send_signal(signal.SIGTERM)
                    self.assertTrue(self._wait(lambda: Path(tmp, "server-close-entered").exists()),
                                    "Rescue2 did not reach HTTP server_close during shutdown")
                    deadline = time.monotonic() + 1.0
                    while (proc.poll() is None
                           and not Path(tmp, "handler-finished").exists()
                           and time.monotonic() < deadline):
                        time.sleep(0.02)
                    self.assertIsNone(proc.poll(),
                                      "Rescue2 exited after server_close while active HTTP handler was unfinished")
                    Path(tmp, "release-handler").touch()
                    self.assertEqual(0, proc.wait(timeout=8),
                                     "Rescue2 did not exit after active HTTP handler completed")
                    self.assertTrue(Path(tmp, "handler-finished").exists(),
                                    "Rescue2 active HTTP handler did not finish")
                    output = log_path.read_text(encoding="utf-8", errors="replace")
                    self.assertIn("rescue2 shutdown report: ", output)
                    self.assertTrue(self._wait(lambda: self._port_refuses_connections(tcp)))
                    self.assertTrue(self._wait(lambda: self._can_bind(udp, socket.SOCK_DGRAM)))
                finally:
                    if client is not None:
                        client.close()
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=5)



if __name__ == "__main__":
    unittest.main()
