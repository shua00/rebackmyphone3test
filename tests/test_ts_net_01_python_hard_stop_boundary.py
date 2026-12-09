"""Characterize the hard-stop boundary for real chat.py and rescue2.py listeners.

The child processes run the real service entrypoints with only discovery and
handler bodies controlled. A permanently held HTTP handler cannot be safely
killed as a Python thread; the parent acts as an external supervisor and sends
SIGKILL after a short grace interval. This is not a systemd integration test.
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


ROOT = Path(os.environ.get("TS_NET_SOURCE_ROOT", Path(__file__).resolve().parents[1]))


class PythonHardStopBoundaryTests(unittest.TestCase):
    def _free_port(self, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _wait(self, predicate, timeout=8.0):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if predicate():
                return True
            time.sleep(0.025)
        return False

    def _can_bind(self, port, kind):
        with socket.socket(socket.AF_INET, kind) as sock:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                sock.bind(("0.0.0.0", port))
                return True
            except OSError:
                return False

    def _connect_when_ready(self, port, timeout=5.0):
        # Service binding differs: chat commonly binds wildcard while Rescue2
        # may bind the selected LAN address. Try loopback and the routed source
        # address until a real TCP connect succeeds.
        hosts = ["127.0.0.1"]
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            try:
                probe.connect(("192.0.2.1", 9))
                routed = probe.getsockname()[0]
                if routed not in hosts:
                    hosts.append(routed)
            except OSError:
                pass
        deadline = time.monotonic() + timeout
        last_error = None
        while time.monotonic() < deadline:
            for host in hosts:
                try:
                    return socket.create_connection((host, port), timeout=0.25)
                except OSError as exc:
                    last_error = exc
            time.sleep(0.025)
        raise AssertionError("HTTP listener did not accept a connection: %r" % last_error)

    def _child_script(self, service):
        if service == "chat":
            return """
                import os, sys, time, threading
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_SOURCE_ROOT"])
                import chat
                chat.WEB_PORT = int(os.environ["TS_NET_TCP"])
                chat.UDP_PORT = int(os.environ["TS_NET_UDP"])
                chat.CHAT_DB = os.path.join(os.environ["TS_NET_TMP"], "chat-hard-stop.sqlite3")
                chat.is_server2_running = lambda: False
                chat.send_startup_peer_beacon = lambda *a, **k: False
                chat.get_subnet_broadcasts = lambda: ()

                def held_get(self):
                    Path("handler-started").touch()
                    while True:
                        time.sleep(0.1)
                chat.RequestHandler.do_GET = held_get
                original_http_server = chat.HTTPServer
                class MarkedHTTPServer(original_http_server):
                    def server_bind(self):
                        result = super().server_bind()
                        Path("http-bound").touch()
                        return result
                chat.HTTPServer = MarkedHTTPServer
                if hasattr(chat, "_run_service"):
                    Path("coordinated-shutdown").touch()
                    chat._run_service()
                else:
                    # Pinned pre-coordinator baseline: mirror its real __main__
                    # startup sequence without importing it as __main__.
                    threading.Thread(target=chat.udp_listener, daemon=True).start()
                    server = chat.HTTPServer(("0.0.0.0", chat.WEB_PORT), chat.RequestHandler)
                    server.serve_forever()
            """
        if service == "rescue2":
            return """
                import builtins, os, sys, time, threading
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_SOURCE_ROOT"])
                import rescue2
                rescue2.LOG_PORT = int(os.environ["TS_NET_TCP"])
                rescue2.UDP_PORT = int(os.environ["TS_NET_UDP"])
                rescue2._CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "rescue-hard-stop.sqlite3")
                rescue2._DIAG_LOG_PATH = os.path.join(os.environ["TS_NET_TMP"], "rescue-hard-stop.log")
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
                    while True:
                        time.sleep(0.1)
                rescue2.LogReceiver.do_GET = held_get
                original_http_server = rescue2.ThreadingHTTPServer
                class MarkedHTTPServer(original_http_server):
                    def server_bind(self):
                        result = super().server_bind()
                        Path("http-bound").touch()
                        return result
                rescue2.ThreadingHTTPServer = MarkedHTTPServer
                if hasattr(rescue2, "_run_service"):
                    Path("coordinated-shutdown").touch()
                    rescue2._run_service()
                else:
                    # Pinned pre-coordinator baseline starts independent HTTP
                    # and UDP listener threads, then blocks in its menu input.
                    threading.Thread(target=rescue2.start_log_receiver, daemon=True).start()
                    threading.Thread(target=rescue2.udp_listener, daemon=True).start()
                    threading.Event().wait()
            """
        raise AssertionError("unknown service: " + service)

    def test_external_supervisor_kill_bounds_permanently_held_http_handlers(self):
        for service in ("chat", "rescue2"):
            with self.subTest(service=service):
                tcp, udp = self._free_port(), self._free_port(socket.SOCK_DGRAM)
                with tempfile.TemporaryDirectory(prefix="ts-net-hard-stop-") as tmp:
                    env = os.environ.copy()
                    env.update({
                        "TS_NET_SOURCE_ROOT": str(ROOT),
                        "TS_NET_TMP": tmp,
                        "TS_NET_TCP": str(tcp),
                        "TS_NET_UDP": str(udp),
                    })
                    log_path = Path(tmp) / "child.log"
                    with log_path.open("w", encoding="utf-8") as log_file:
                        proc = subprocess.Popen(
                            [sys.executable, "-u", "-c",
                             textwrap.dedent(self._child_script(service))],
                            cwd=tmp, env=env, stdout=log_file, stderr=subprocess.STDOUT,
                        )
                        client = None
                        try:
                            self.assertTrue(
                                self._wait(lambda: Path(tmp, "http-bound").exists()),
                                service + " HTTP listener did not bind; child_exit=%r log=%s"
                                % (proc.poll(), log_path.read_text(encoding="utf-8", errors="replace")),
                            )
                            client = self._connect_when_ready(tcp)
                            client.sendall(b"GET /held HTTP/1.1\r\nHost: localhost\r\n\r\n")
                            self.assertTrue(
                                self._wait(lambda: Path(tmp, "handler-started").exists()),
                                service + " permanently held HTTP handler did not start; log="
                                + log_path.read_text(encoding="utf-8", errors="replace"),
                            )

                            coordinated = Path(tmp, "coordinated-shutdown").exists()
                            proc.send_signal(signal.SIGTERM)
                            if coordinated:
                                # Current lifecycle coordinator requests graceful
                                # shutdown, but cannot kill a permanently held thread.
                                time.sleep(0.4)
                                self.assertIsNone(
                                    proc.poll(),
                                    service + " unexpectedly exited while its HTTP handler was permanently held",
                                )
                                kill_started = time.monotonic()
                                proc.kill()
                                proc.wait(timeout=2.0)
                                kill_elapsed = time.monotonic() - kill_started
                                self.assertLess(kill_elapsed, 2.0)
                            else:
                                # The pinned pre-coordinator baseline has no
                                # SIGTERM handler: the OS default terminates it.
                                proc.wait(timeout=2.0)
                                self.assertIsNotNone(
                                    proc.poll(), service + " baseline did not terminate on default SIGTERM"
                                )
                            self.assertTrue(
                                self._wait(lambda: self._can_bind(tcp, socket.SOCK_STREAM)),
                                service + " TCP listener remained bound after external hard kill",
                            )
                            self.assertTrue(
                                self._wait(lambda: self._can_bind(udp, socket.SOCK_DGRAM)),
                                service + " UDP listener remained bound after external hard kill",
                            )
                        finally:
                            if client is not None:
                                client.close()
                            if proc.poll() is None:
                                proc.kill()
                                proc.wait(timeout=5)


if __name__ == "__main__":
    unittest.main()
