"""Regression: primary TCP bind failure must not start any Server2 workers."""
import os
import socket
import subprocess
import sys
import tempfile
import textwrap
import unittest
from pathlib import Path


class Server2BindFailureThreadLeakTests(unittest.TestCase):
    def _free_port(self, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _can_bind(self, port, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
            try:
                sock.bind(("127.0.0.1", port))
                return True
            except OSError:
                return False

    def test_primary_bind_failure_does_not_start_background_workers(self):
        root = Path(__file__).resolve().parents[1]
        health_port = self._free_port()
        udp_port = self._free_port(socket.SOCK_DGRAM)
        with tempfile.TemporaryDirectory(prefix="ts-net-server2-bindfail-") as tmp:
            env = os.environ.copy()
            env.update({
                "TS_NET_REPO_ROOT": str(root),
                "TS_NET_TMP": tmp,
                "TS_NET_HEALTH_PORT": str(health_port),
                "TS_NET_UDP_PORT": str(udp_port),
            })
            script = textwrap.dedent(
                """
                import os, socket, sys, threading
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_REPO_ROOT"])
                import server2

                occupied = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                occupied.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
                occupied.bind(("127.0.0.1", 0))
                occupied.listen(1)
                server2.PORT = occupied.getsockname()[1]
                server2.HEALTH_PORT = int(os.environ["TS_NET_HEALTH_PORT"])
                server2.UDP_LISTEN_PORT = int(os.environ["TS_NET_UDP_PORT"])
                server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")

                server2.start_server()
                alive = sorted(t.name for t in threading.enumerate()
                               if t is not threading.current_thread() and t.is_alive())
                health_free = False
                udp_free = False
                with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
                    try:
                        probe.bind(("127.0.0.1", server2.HEALTH_PORT))
                        health_free = True
                    except OSError:
                        pass
                with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
                    try:
                        probe.bind(("127.0.0.1", server2.UDP_LISTEN_PORT))
                        udp_free = True
                    except OSError:
                        pass
                Path(os.environ["TS_NET_TMP"], "result.txt").write_text(
                    "alive=%s\\nhealth_free=%s\\nudp_free=%s\\n" %
                    (",".join(alive), health_free, udp_free), encoding="utf-8")
                occupied.close()
                """
            )
            result = subprocess.run(
                [sys.executable, "-u", "-c", script],
                cwd=tmp, env=env, capture_output=True, text=True, timeout=8,
            )
            self.assertEqual(0, result.returncode, result.stdout + result.stderr)
            report = Path(tmp, "result.txt").read_text(encoding="utf-8")
            self.assertIn("alive=", report)
            self.assertIn("health_free=True", report)
            self.assertIn("udp_free=True", report)
            self.assertNotIn("server2-", report)
            self.assertNotIn("lan-v2-recovery-retry", report)
            self.assertTrue(self._can_bind(health_port))
            self.assertTrue(self._can_bind(udp_port, socket.SOCK_DGRAM))


if __name__ == "__main__":
    unittest.main()
