"""Real server2.start_server subprocess shutdown probe.

The test imports the production module from this checkout and invokes its real
start_server() entry point. Only unrelated daemon services and the HTTP handler
body are replaced so the test can deterministically hold active executor work.
All sockets, cwd, and SQLite files are isolated to a temporary subprocess.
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


class Server2SubprocessShutdownTests(unittest.TestCase):
    def _free_port(self):
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _wait_for(self, predicate, timeout=8.0):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if predicate():
                return True
            time.sleep(0.025)
        return False

    def test_sigint_waits_for_real_executor_work_and_os_releases_listener(self):
        port = self._free_port()
        root = Path(__file__).resolve().parents[1]
        child = textwrap.dedent(
            """
            import os, sys, time, threading
            from pathlib import Path
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import server2

            server2.PORT = int(os.environ["TS_NET_PORT"])
            # Keep the real start_server(), accept loop, semaphore, executor,
            # sockets and signal/KeyboardInterrupt behavior. Disable only the
            # unrelated long-lived service loops for deterministic isolation.
            server2.health_server = lambda: None
            server2.udp_listener = lambda: None
            server2.offline_detector = lambda: None
            server2.cmd_cleaner = lambda: None
            lock = threading.Lock()

            def held_handler(conn, addr):
                try:
                    with lock:
                        with open("started.log", "a", encoding="utf-8") as f:
                            f.write("started\\n")
                    deadline = time.monotonic() + 15
                    while not Path("release.workers").exists() and time.monotonic() < deadline:
                        time.sleep(0.02)
                    with lock:
                        with open("done.log", "a", encoding="utf-8") as f:
                            f.write("done\\n")
                finally:
                    try: conn.close()
                    except Exception: pass

            server2.handle_client = held_handler
            server2.start_server()
            """
        )
        with tempfile.TemporaryDirectory(prefix="ts-net-server2-stop-") as tmp:
            env = os.environ.copy()
            env["TS_NET_REPO_ROOT"] = str(root)
            env["TS_NET_PORT"] = str(port)
            proc = subprocess.Popen(
                [sys.executable, "-u", "-c", child],
                cwd=tmp,
                env=env,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
            clients = []
            try:
                self.assertTrue(
                    self._wait_for(lambda: self._port_accepts(port)),
                    "real server2 listener did not bind",
                )
                for _ in range(20):
                    client = socket.create_connection(("127.0.0.1", port), timeout=2)
                    client.sendall(b"GET /shutdown-audit HTTP/1.1\\r\\nHost: localhost\\r\\n\\r\\n")
                    clients.append(client)
                started = Path(tmp) / "started.log"
                self.assertTrue(
                    self._wait_for(lambda: started.exists() and len(started.read_text().splitlines()) == 15),
                    "expected all 15 real ThreadPoolExecutor workers to enter held handler",
                )
                # Give accept() time to hand off remaining connections into the
                # executor's unbounded internal work queue.
                time.sleep(0.25)
                proc.send_signal(signal.SIGINT)
                time.sleep(0.25)
                self.assertIsNone(proc.poll(), "process exited despite 15 active held tasks")
                Path(tmp, "release.workers").touch()
                self.assertEqual(0, proc.wait(timeout=10), "server2 subprocess failed during interpreter shutdown")
                done = Path(tmp) / "done.log"
                self.assertTrue(done.exists(), "no held HTTP work completed")
                self.assertGreaterEqual(
                    len(done.read_text().splitlines()), 15,
                    "active executor work was not drained before process exit",
                )
                self.assertTrue(
                    self._wait_for(lambda: not self._port_accepts(port)),
                    "OS did not release the server listener after process exit",
                )
            finally:
                for client in clients:
                    try: client.close()
                    except Exception: pass
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=5)

    def _port_accepts(self, port):
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.15):
                return True
        except OSError:
            return False


if __name__ == "__main__":
    unittest.main()
