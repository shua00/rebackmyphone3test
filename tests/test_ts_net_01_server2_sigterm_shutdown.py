"""SIGTERM behavior probe for the real server2 service entry point."""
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


class Server2SigtermShutdownTests(unittest.TestCase):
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

    def _port_accepts(self, port):
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.15):
                return True
        except OSError:
            return False

    def test_sigterm_terminates_process_without_executor_drain(self):
        port = self._free_port()
        root = Path(__file__).resolve().parents[1]
        child = textwrap.dedent(
            """
            import os, sys, time
            from pathlib import Path
            sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
            import server2
            server2.PORT = int(os.environ["TS_NET_PORT"])
            server2.health_server = lambda: None
            server2.udp_listener = lambda: None
            server2.offline_detector = lambda: None
            server2.cmd_cleaner = lambda: None

            def held_handler(conn, addr):
                try:
                    Path("started").touch()
                    deadline = time.monotonic() + 15
                    while not Path("release").exists() and time.monotonic() < deadline:
                        time.sleep(0.02)
                    Path("done").touch()
                finally:
                    try: conn.close()
                    except Exception: pass

            server2.handle_client = held_handler
            server2.start_server()
            """
        )
        with tempfile.TemporaryDirectory(prefix="ts-net-server2-term-") as tmp:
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
            client = None
            try:
                self.assertTrue(self._wait_for(lambda: self._port_accepts(port)),
                                "real server2 listener did not bind")
                client = socket.create_connection(("127.0.0.1", port), timeout=5)
                client.sendall(b"GET /sigterm-audit HTTP/1.1\\r\\nHost: localhost\\r\\n\\r\\n")
                self.assertTrue(self._wait_for(lambda: Path(tmp, "started").exists()),
                                "held request did not enter the real executor")
                proc.send_signal(signal.SIGTERM)
                self.assertEqual(-signal.SIGTERM, proc.wait(timeout=5))
                self.assertFalse(Path(tmp, "done").exists(),
                                 "SIGTERM unexpectedly drained the held task without a handler")
            finally:
                if client is not None:
                    try: client.close()
                    except Exception: pass
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=5)


if __name__ == "__main__":
    unittest.main()
