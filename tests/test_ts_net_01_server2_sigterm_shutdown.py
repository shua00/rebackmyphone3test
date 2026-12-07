"""Real subprocess acceptance tests for Server2 process shutdown and startup rollback."""
import json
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


class Server2ProcessShutdownTests(unittest.TestCase):

    def test_server2_has_single_executable_entrypoint(self):
        source = (Path(__file__).resolve().parents[1] / "server2.py").read_text(encoding="utf-8")
        self.assertEqual(1, source.count('if __name__ == "__main__":'))


    def _free_port(self, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _wait_for(self, predicate, timeout=8.0):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if predicate():
                return True
            time.sleep(0.025)
        return False

    def _port_accepts(self, port):
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.15):
                return True
        except OSError:
            return False

    def _can_bind(self, port, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
            try:
                sock.bind(("127.0.0.1", port))
                return True
            except OSError:
                return False

    def test_sigterm_drains_real_server2_listeners_and_active_http_worker(self):
        main_port = self._free_port()
        health_port = self._free_port()
        udp_port = self._free_port(socket.SOCK_DGRAM)
        root = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory(prefix="ts-net-server2-stop-") as tmp:
            env = os.environ.copy()
            env.update({
                "TS_NET_REPO_ROOT": str(root),
                "TS_NET_MAIN_PORT": str(main_port),
                "TS_NET_HEALTH_PORT": str(health_port),
                "TS_NET_UDP_PORT": str(udp_port),
                "TS_NET_TMP": tmp,
            })
            log_path = Path(tmp) / "server2-child.log"
            with log_path.open("w", encoding="utf-8") as log_file:
                child = textwrap.dedent(
                    """
                    import os, sys, time
                    from pathlib import Path
                    sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
                    import server2
                    server2.PORT = int(os.environ["TS_NET_MAIN_PORT"])
                    server2.HEALTH_PORT = int(os.environ["TS_NET_HEALTH_PORT"])
                    server2.UDP_LISTEN_PORT = int(os.environ["TS_NET_UDP_PORT"])
                    server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")
                    server2.send_startup_peer_beacon = lambda *a, **k: 0

                    original_start_recovery = server2._start_v2_recovery_retry_worker
                    def start_recovery():
                        original_start_recovery()
                        Path("recovery-started").touch()
                    server2._start_v2_recovery_retry_worker = start_recovery

                    def held_handler(conn, addr):
                        try:
                            Path("handler-started").touch()
                            # The shutdown owner must close this accepted socket to
                            # interrupt the worker rather than abandon the executor.
                            conn.recv(1)
                        finally:
                            Path("handler-finished").touch()
                            try:
                                conn.close()
                            except OSError:
                                pass
                    server2.handle_client = held_handler
                    server2.start_server()
                    """
                )
                proc = subprocess.Popen(
                    [sys.executable, "-u", "-c", child],
                    cwd=tmp, env=env, stdout=log_file, stderr=subprocess.STDOUT,
                )
                client = None
                try:
                    self.assertTrue(self._wait_for(lambda: self._port_accepts(main_port)),
                                    "Server2 main listener did not bind; log=" +
                                    log_path.read_text(encoding="utf-8", errors="replace"))
                    self.assertTrue(self._wait_for(lambda: self._port_accepts(health_port)),
                                    "Server2 health listener did not bind")
                    self.assertTrue(self._wait_for(lambda: not self._can_bind(udp_port, socket.SOCK_DGRAM)),
                                    "Server2 UDP listener did not bind")
                    self.assertTrue(self._wait_for(lambda: Path(tmp, "recovery-started").exists()),
                                    "real recovery worker was not started")

                    client = socket.create_connection(("127.0.0.1", main_port), timeout=3)
                    client.sendall(b"GET /shutdown-probe HTTP/1.1\\r\\nHost: localhost\\r\\n\\r\\n")
                    self.assertTrue(self._wait_for(lambda: Path(tmp, "handler-started").exists()),
                                    "active HTTP worker did not start")

                    proc.send_signal(signal.SIGTERM)
                    self.assertEqual(0, proc.wait(timeout=10),
                                     "Server2 did not exit gracefully; log=" +
                                     log_path.read_text(encoding="utf-8", errors="replace"))
                    self.assertTrue(Path(tmp, "handler-finished").exists(),
                                    "active HTTP worker was not released by socket closure")
                    self.assertTrue(self._wait_for(lambda: self._can_bind(main_port)),
                                    "main TCP port remained bound after shutdown")
                    self.assertTrue(self._wait_for(lambda: self._can_bind(health_port)),
                                    "health TCP port remained bound after shutdown")
                    self.assertTrue(self._wait_for(lambda: self._can_bind(udp_port, socket.SOCK_DGRAM)),
                                    "UDP port remained bound after shutdown")
                    output = log_path.read_text(encoding="utf-8", errors="replace")
                    report_line = next(
                        line for line in output.splitlines()
                        if line.startswith("server2 shutdown report: "))
                    report = json.loads(report_line.split(": ", 1)[1])
                    resources = report["resources"]
                    executor = resources["http_executor"]
                    self.assertEqual(0, executor["futures_pending"])
                    self.assertEqual([], executor["workers_alive"])
                    self.assertEqual([], resources["threads_alive"])
                    self.assertEqual(0, resources["active_http_connections"])
                    for socket_name in ("main_tcp", "health_tcp", "udp"):
                        self.assertTrue(resources[socket_name + "_closed"], socket_name)
                    for worker_name in ("health", "udp", "offline-detector",
                                        "cmd-cleaner", "recovery_worker"):
                        state = resources["threads"][worker_name]
                        self.assertTrue(state["started"], worker_name)
                        self.assertFalse(state["alive"], worker_name)
                finally:
                    if client is not None:
                        try:
                            client.close()
                        except OSError:
                            pass
                    if proc.poll() is None:
                        proc.kill()
                        proc.wait(timeout=5)

    def test_primary_port_bind_failure_does_not_start_background_workers(self):
        occupied = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        occupied.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        occupied.bind(("127.0.0.1", 0))
        occupied.listen(1)
        main_port = occupied.getsockname()[1]
        health_port = self._free_port()
        udp_port = self._free_port(socket.SOCK_DGRAM)
        root = Path(__file__).resolve().parents[1]
        try:
            with tempfile.TemporaryDirectory(prefix="ts-net-server2-bind-fail-") as tmp:
                env = os.environ.copy()
                env.update({
                    "TS_NET_REPO_ROOT": str(root),
                    "TS_NET_MAIN_PORT": str(main_port),
                    "TS_NET_HEALTH_PORT": str(health_port),
                    "TS_NET_UDP_PORT": str(udp_port),
                    "TS_NET_TMP": tmp,
                })
                child = textwrap.dedent(
                    """
                    import os, sys, threading
                    from pathlib import Path
                    sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
                    import server2
                    server2.PORT = int(os.environ["TS_NET_MAIN_PORT"])
                    server2.HEALTH_PORT = int(os.environ["TS_NET_HEALTH_PORT"])
                    server2.UDP_LISTEN_PORT = int(os.environ["TS_NET_UDP_PORT"])
                    server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")
                    server2.start_server()
                    leaked = [t.name for t in threading.enumerate()
                              if t.name.startswith("server2-") or t.name == "lan-v2-recovery-retry"]
                    Path("bind-failure-workers.txt").write_text(repr(leaked), encoding="utf-8")
                    """
                )
                result = subprocess.run(
                    [sys.executable, "-u", "-c", child],
                    cwd=tmp, env=env, capture_output=True, text=True, timeout=8,
                )
                self.assertEqual(0, result.returncode, result.stdout + result.stderr)
                self.assertEqual("[]", Path(tmp, "bind-failure-workers.txt").read_text(encoding="utf-8"))
                self.assertTrue(self._can_bind(health_port))
                self.assertTrue(self._can_bind(udp_port, socket.SOCK_DGRAM))
        finally:
            occupied.close()


if __name__ == "__main__":
    unittest.main()
