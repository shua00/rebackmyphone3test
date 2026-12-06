"""Probe server2 startup thread leakage when the HTTP bind fails."""
import os
import socket
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path


class Server2BindFailureThreadLeakTests(unittest.TestCase):
    def test_background_threads_survive_start_server_bind_failure(self):
        root = Path(__file__).resolve().parents[1]
        with tempfile.TemporaryDirectory(prefix="ts-net-server2-bindfail-") as tmp:
            env = os.environ.copy()
            env["TS_NET_REPO_ROOT"] = str(root)
            env["TS_NET_TMP"] = tmp
            script = textwrap.dedent(
                """
                import os, socket, sys, threading, time
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
                import server2

                occupied = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                occupied.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                occupied.bind(("127.0.0.1", 0))
                occupied.listen(1)
                server2.PORT = occupied.getsockname()[1]

                release = threading.Event()
                entered = set()
                lock = threading.Lock()
                all_workers_entered = threading.Event()

                def blocked(name):
                    with lock:
                        entered.add(name)
                        if len(entered) == 4:
                            all_workers_entered.set()
                        Path(os.environ["TS_NET_TMP"], "entered.txt").write_text(
                            ",".join(sorted(entered)), encoding="utf-8")
                    release.wait(20)

                server2.health_server = lambda: blocked("health")
                server2.udp_listener = lambda: blocked("udp")
                server2.offline_detector = lambda: blocked("offline")
                server2.cmd_cleaner = lambda: blocked("cleaner")

                # Preserve the real TCP socket and bind, but gate its creation
                # until all four startup thread slots have entered their probes.
                real_socket = socket.socket
                def gated_socket(*args, **kwargs):
                    if (args and args[0] == socket.AF_INET
                            and len(args) > 1 and args[1] == socket.SOCK_STREAM):
                        if not all_workers_entered.wait(5):
                            raise RuntimeError("startup workers did not all enter")
                    return real_socket(*args, **kwargs)
                server2.socket.socket = gated_socket

                result = server2.start_server()
                alive = sorted(t.name for t in threading.enumerate()
                               if t is not threading.current_thread() and t.is_alive())
                Path(os.environ["TS_NET_TMP"], "result.txt").write_text(
                    "result=%r\\nalive=%s\\nentered=%s\\n" %
                    (result, ",".join(alive), ",".join(sorted(entered))),
                    encoding="utf-8")
                occupied.close()
                """
            )
            proc = subprocess.Popen(
                [sys.executable, "-u", "-c", script],
                cwd=tmp, env=env, stdout=subprocess.PIPE,
                stderr=subprocess.STDOUT, text=True,
            )
            try:
                code = proc.wait(timeout=8)
                output = proc.stdout.read() if proc.stdout else ""
                if proc.stdout:
                    proc.stdout.close()
                self.assertEqual(0, code, "bind-failure child failed: " + output)
                result = Path(tmp, "result.txt").read_text(encoding="utf-8")
                self.assertIn("health", result)
                self.assertIn("udp", result)
                self.assertIn("offline", result)
                self.assertIn("result=None", result)
                alive_line = next(line for line in result.splitlines() if line.startswith("alive="))
                self.assertGreaterEqual(alive_line.count("Thread-"), 4, result)
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait(timeout=5)


if __name__ == "__main__":
    unittest.main()
