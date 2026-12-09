"""Differential Server2 UDP route tests using real service listeners."""
import http.client
import json
import os
import socket
import subprocess
import sys
import tempfile
import textwrap
import time
import unittest
import uuid
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOT = os.path.abspath(os.environ.get("TS_NET_SOURCE_ROOT", ROOT))
sys.path.insert(0, SOURCE_ROOT)
import server2

BASELINE = os.environ.get("TS_NET_EXPECT_PRODUCTION_BASELINE") == "1"
STALE_UDP_IP = "10.40.0.23"


class Server2UdpRouteControlTests(unittest.TestCase):
    def _free_port(self, kind=socket.SOCK_STREAM):
        with socket.socket(socket.AF_INET, kind) as sock:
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

    def _http(self, port, method, path, body=None):
        conn = http.client.HTTPConnection("127.0.0.1", port, timeout=8)
        try:
            encoded = None if body is None else json.dumps(body).encode("utf-8")
            headers = {} if encoded is None else {"Content-Type": "application/json"}
            conn.request(method, path, body=encoded, headers=headers)
            response = conn.getresponse()
            payload = response.read()
            return response.status, payload
        finally:
            conn.close()

    def _run_control_send(self, stale, target_ip="all"):
        port = self._free_port()
        now_ms = int(time.time() * 1000)
        observed_at = now_ms - (11 * 60 * 1000 if stale else 1_000)
        with tempfile.TemporaryDirectory(prefix="ts-net-udp-route-") as tmp:
            env = os.environ.copy()
            env.update({
                "TS_NET_SOURCE_ROOT": SOURCE_ROOT,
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
                    "last_valid_ip": "10.40.0.23",
                    "udp_source_received_at": int(os.environ["TS_NET_UDP_OBSERVED_AT"]),
                    "received_at": int(os.environ["TS_NET_UDP_OBSERVED_AT"]),
                    "offline_alerted": os.environ["TS_NET_OFFLINE_ALERTED"] == "1",
                }
                def capture_udp_send(command, target_ip):
                    with open(os.path.join(os.environ["TS_NET_TMP"], "udp-targets.txt"), "a", encoding="utf-8") as stream:
                        stream.write(str(target_ip) + chr(10))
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
                    status, _ = self._http(port, "POST", "/api/control", {
                        "action": "force_report", "target_ip": target_ip, "payload": "",
                    })
                    self.assertEqual(200, status)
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

    def test_real_udp_listener_records_source_timestamp(self):
        http_port = self._free_port()
        udp_port = self._free_port(socket.SOCK_DGRAM)
        with tempfile.TemporaryDirectory(prefix="ts-net-real-udp-ingress-") as tmp:
            env = os.environ.copy()
            env.update({
                "TS_NET_SOURCE_ROOT": SOURCE_ROOT,
                "TS_NET_TMP": tmp,
                "TS_NET_PORT": str(http_port),
                "TS_NET_UDP_PORT": str(udp_port),
                "PYTHONUNBUFFERED": "1",
            })
            child = textwrap.dedent("""
                import os, sys, json
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_SOURCE_ROOT"])
                import server2
                server2.PORT = int(os.environ["TS_NET_PORT"])
                server2.UDP_LISTEN_PORT = int(os.environ["TS_NET_UDP_PORT"])
                server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")
                server2.health_server = lambda: None
                server2.offline_detector = lambda: None
                server2.cmd_cleaner = lambda: None
                server2.get_local_ip = lambda *a, **k: "192.168.1.3"
                if hasattr(server2, "_start_v2_recovery_retry_worker"):
                    server2._start_v2_recovery_retry_worker = lambda: None
                def mark_udp_ready(*a, **k):
                    Path(os.environ["TS_NET_TMP"], "udp-ready").touch()
                    return False
                server2.send_startup_peer_beacon = mark_udp_ready
                original_handler = server2._V2_PACKET_DISPATCHER._handler
                def trace_handler(envelope, sock, addr):
                    try:
                        return original_handler(envelope, sock, addr)
                    finally:
                        with server2.state_lock:
                            snapshot = dict(server2.ALL_DEVICES_STATUS.get("android-route-probe", {}))
                        Path(os.environ["TS_NET_TMP"], "udp-state.json").write_text(
                            json.dumps(snapshot, default=str), encoding="utf-8")
                        Path(os.environ["TS_NET_TMP"], "udp-handler-done").touch()
                server2._V2_PACKET_DISPATCHER._handler = trace_handler
                server2.start_server()
            """)
            log_path = Path(tmp) / "server2-child.log"
            with log_path.open("w", encoding="utf-8") as log_file:
                proc = subprocess.Popen(
                    [sys.executable, "-u", "-c", child],
                    cwd=tmp, env=env, stdout=log_file, stderr=subprocess.STDOUT,
                )
                sender = None
                try:
                    self.assertTrue(
                        self._wait(lambda: self._can_connect(http_port)),
                        "Server2 HTTP listener did not start: " +
                        log_path.read_text(encoding="utf-8", errors="replace")[-8000:],
                    )
                    self.assertTrue(
                        self._wait(lambda: Path(tmp, "udp-ready").exists()),
                        "Server2 UDP listener did not reach its post-bind beacon hook: " +
                        log_path.read_text(encoding="utf-8", errors="replace")[-8000:],
                    )
                    packet = {
                        "type": "chat.message",
                        "sender_peer_id": "android-route-probe",
                        "sender_peer_type": "android",
                        "service_id": "android-main",
                        "target_peer_id": "*",
                        "message_id": uuid.uuid4().hex,
                        "created_at_ms": int(time.time() * 1000),
                        "display_name": "route-probe",
                        "body": "udp route observation",
                    }
                    wire = server2.encode_packet(packet, server2.RESCUE_SECRET)
                    sender = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                    sender.bind(("127.0.0.1", 0))
                    sender.sendto(wire, ("127.0.0.1", udp_port))
                    self.assertTrue(
                        self._wait(lambda: Path(tmp, "udp-handler-done").exists()),
                        "authenticated UDP datagram did not reach the packet handler: " +
                        log_path.read_text(encoding="utf-8", errors="replace")[-8000:],
                    )
                    state = json.loads(Path(tmp, "udp-state.json").read_text(encoding="utf-8"))
                    self.assertEqual("127.0.0.1", state.get("udp_source_ip"))
                    if BASELINE:
                        self.assertNotIn("udp_source_received_at", state)
                    else:
                        observed_at = state.get("udp_source_received_at")
                        self.assertIsInstance(observed_at, int)
                        self.assertGreater(observed_at, 0)
                finally:
                    if sender is not None:
                        sender.close()
                    if proc.poll() is None:
                        proc.terminate()
                        try:
                            proc.wait(timeout=8)
                        except subprocess.TimeoutExpired:
                            proc.kill()
                            proc.wait(timeout=5)


    def test_explicit_stale_last_valid_ip_is_not_used_for_udp_unicast(self):
        targets = self._run_control_send(stale=True, target_ip=STALE_UDP_IP)
        if BASELINE:
            self.assertIn(STALE_UDP_IP, targets)
        else:
            self.assertNotIn(STALE_UDP_IP, targets)



if __name__ == "__main__":
    unittest.main()
