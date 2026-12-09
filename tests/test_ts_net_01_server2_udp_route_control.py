"""Real /api/control send-path test for fresh versus stale UDP observations."""
import json
import os
import socket
import subprocess
import sys
import tempfile
import textwrap
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BASELINE = os.environ.get("TS_NET_EXPECT_PRODUCTION_BASELINE") == "1"
STALE_UDP_IP = "10.40.0.23"


class Server2UdpRouteControlTests(unittest.TestCase):
    def _free_port(self):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _wait(self, predicate, timeout=12.0):
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if predicate():
                return True
            time.sleep(0.025)
        return False

    def _can_connect(self, port):
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.15):
                return True
        except OSError:
            return False

    def _run_control_send(self, stale):
        port = self._free_port()
        now_ms = int(time.time() * 1000)
        observed_at = now_ms - (11 * 60 * 1000 if stale else 1_000)
        with tempfile.TemporaryDirectory(prefix="ts-net-udp-route-") as tmp:
            source_root = os.path.abspath(os.environ.get("TS_NET_SOURCE_ROOT", ROOT))
            env = os.environ.copy()
            env.update({
                "TS_NET_SOURCE_ROOT": source_root,
                "TS_NET_TMP": tmp,
                "TS_NET_PORT": str(port),
                "TS_NET_UDP_OBSERVED_AT": str(observed_at),
                "TS_NET_OFFLINE_ALERTED": "1" if stale else "0",
                "PYTHONUNBUFFERED": "1",
            })
            child = textwrap.dedent("""
                import os, sys
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_SOURCE_ROOT"])
                import server2
                server2.PORT = int(os.environ["TS_NET_PORT"])
                server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")
                server2.health_server = lambda: None
                server2.udp_listener = lambda: None
                server2.offline_detector = lambda: None
                server2.cmd_cleaner = lambda: None
                server2.get_local_ip = lambda *a, **k: "192.168.1.3"
                server2.CONTROL_AUTH_ENABLED = False
                server2.ALL_DEVICES_STATUS["route-test-device"] = {
                    "device_id": "route-test-device",
                    "source_ip": "203.0.113.44",
                    "local_ip": "",
                    "network": {},
                    "udp_source_ip": "10.40.0.23",
                    "udp_source_received_at": int(os.environ["TS_NET_UDP_OBSERVED_AT"]),
                    "received_at": int(os.environ["TS_NET_UDP_OBSERVED_AT"]),
                    "offline_alerted": os.environ["TS_NET_OFFLINE_ALERTED"] == "1",
                }
                def capture_udp_send(command, target_ip):
                    with open(os.path.join(os.environ["TS_NET_TMP"], "udp-targets.txt"), "a", encoding="utf-8") as stream:
                        stream.write(str(target_ip) + "\\n")
                        stream.flush()
                    return 1
                server2.send_udp_broadcast = capture_udp_send
                server2.start_server()
            """)
            log_path = Path(tmp) / "server2-child.log"
            with log_path.open("w", encoding="utf-8") as log_file:
                proc = subprocess.Popen(
                    [sys.executable, "-u", "-c", child],
                    cwd=tmp, env=env, stdout=log_file, stderr=subprocess.STDOUT,
                )
                try:
                    self.assertTrue(
                        self._wait(lambda: self._can_connect(port)),
                        "Server2 HTTP listener did not start: " +
                        log_path.read_text(encoding="utf-8", errors="replace")[-8000:],
                    )
                    payload = json.dumps({
                        "action": "force_report",
                        "target_ip": "all",
                        "payload": "",
                    }).encode("utf-8")
                    request = (
                        b"POST /api/control HTTP/1.1\r\n"
                        + f"Host: 127.0.0.1:{port}\r\n".encode("ascii")
                        + b"Connection: close\r\nContent-Type: application/json\r\n"
                        + f"Content-Length: {len(payload)}\r\n\r\n".encode("ascii")
                        + payload
                    )
                    with socket.create_connection(("127.0.0.1", port), timeout=8) as client:
                        client.settimeout(8)
                        client.sendall(request)
                        response = b""
                        while True:
                            chunk = client.recv(65536)
                            if not chunk:
                                break
                            response += chunk
                    self.assertIn(b"200 OK", response.split(b"\\r\\n", 1)[0])
                    targets_path = Path(tmp) / "udp-targets.txt"
                    self.assertTrue(targets_path.exists(), "control path did not call UDP send function")
                    return targets_path.read_text(encoding="utf-8").splitlines()
                finally:
                    if proc.poll() is None:
                        proc.terminate()
                        try:
                            proc.wait(timeout=8)
                        except subprocess.TimeoutExpired:
                            proc.kill()
                            proc.wait(timeout=5)

    def test_control_send_uses_fresh_udp_observation(self):
        targets = self._run_control_send(stale=False)
        self.assertIn("255.255.255.255", targets)
        self.assertIn(STALE_UDP_IP, targets)

    def test_control_send_does_not_use_expired_or_offline_udp_observation(self):
        targets = self._run_control_send(stale=True)
        self.assertIn("255.255.255.255", targets)
        if BASELINE:
            self.assertIn(STALE_UDP_IP, targets)
        else:
            self.assertNotIn(STALE_UDP_IP, targets)


if __name__ == "__main__":
    unittest.main()
