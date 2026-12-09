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
SOURCE_ROOT = os.path.abspath(os.environ.get("TS_NET_SOURCE_ROOT", ROOT))
sys.path.insert(0, SOURCE_ROOT)
import server2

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


    def _free_udp_port(self):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            sock.bind(("127.0.0.1", 0))
            return sock.getsockname()[1]

    def _can_bind_udp(self, port):
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            try:
                sock.bind(("0.0.0.0", port))
                return True
            except OSError:
                return False

    def _post_force_report(self, port):
        payload = json.dumps({
            "action": "force_report",
            "target_ip": "all",
            "payload": "",
        }).encode("utf-8")
        request = (
            b"POST /api/control HTTP/1.1\\r\\n"
            + f"Host: 127.0.0.1:{port}\\r\\n".encode("ascii")
            + b"Connection: close\\r\\nContent-Type: application/json\\r\\n"
            + f"Content-Length: {len(payload)}\\r\\n\\r\\n".encode("ascii")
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
        self.assertTrue(response.startswith(b"HTTP/1.1 200 OK"), response[:400])

    def test_real_udp_listener_refreshes_observation_and_control_route_expires(self):
        route_probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            route_probe.connect(("192.0.2.1", 9))
            local_ip = route_probe.getsockname()[0]
        finally:
            route_probe.close()
        if (not local_ip or local_ip.startswith("127.") or local_ip.startswith("169.254.")
                or local_ip == "0.0.0.0"):
            self.skipTest("runner has no non-loopback IPv4 route for UDP ingress test")

        http_port = self._free_port()
        udp_port = self._free_udp_port()
        with tempfile.TemporaryDirectory(prefix="ts-net-real-udp-route-") as tmp:
            env = os.environ.copy()
            env.update({
                "TS_NET_SOURCE_ROOT": SOURCE_ROOT,
                "TS_NET_TMP": tmp,
                "TS_NET_PORT": str(http_port),
                "TS_NET_UDP_PORT": str(udp_port),
                "PYTHONUNBUFFERED": "1",
            })
            child = textwrap.dedent("""
                import os, sys, time, threading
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
                server2.send_startup_peer_beacon = lambda *a, **k: False
                if hasattr(server2, "_start_v2_recovery_retry_worker"):
                    server2._start_v2_recovery_retry_worker = lambda: None
                server2.CONTROL_AUTH_ENABLED = False
                original_decode_packet = server2.decode_packet
                def traced_decode_packet(data, secret):
                    try:
                        return original_decode_packet(data, secret)
                    except Exception as exc:
                        Path(os.environ["TS_NET_TMP"], "udp-decode-error").write_text(
                            type(exc).__name__ + ": " + str(exc), encoding="utf-8")
                        raise
                server2.decode_packet = traced_decode_packet
                original_packet_handler = server2._V2_PACKET_DISPATCHER._handler
                def traced_packet_handler(envelope, sock, addr):
                    Path(os.environ["TS_NET_TMP"], "udp-dispatch.json").write_text(
                        json.dumps({"envelope": envelope, "addr": addr}), encoding="utf-8")
                    try:
                        return original_packet_handler(envelope, sock, addr)
                    except Exception as exc:
                        Path(os.environ["TS_NET_TMP"], "udp-handler-error").write_text(
                            type(exc).__name__ + ": " + str(exc), encoding="utf-8")
                        raise
                    finally:
                        with server2.state_lock:
                            snapshot = dict(server2.ALL_DEVICES_STATUS.get("android-route-probe", {}))
                        Path(os.environ["TS_NET_TMP"], "udp-state.json").write_text(
                            json.dumps(snapshot, default=str), encoding="utf-8")
                        Path(os.environ["TS_NET_TMP"], "udp-handler-done").touch()
                server2._V2_PACKET_DISPATCHER._handler = traced_packet_handler
                def capture_udp_send(command, target_ip):
                    with open(os.path.join(os.environ["TS_NET_TMP"], "udp-targets.txt"), "a", encoding="utf-8") as stream:
                        stream.write(str(target_ip) + chr(10))
                        stream.flush()
                    return 1
                server2.send_udp_broadcast = capture_udp_send
                def expire_route_when_requested():
                    marker = Path(os.environ["TS_NET_TMP"], "expire-route")
                    while not marker.exists():
                        time.sleep(0.01)
                    with server2.state_lock:
                        info = server2.ALL_DEVICES_STATUS.get("android-route-probe")
                        if info is not None:
                            info["udp_source_received_at"] = int(time.time() * 1000) - 11 * 60 * 1000
                            info["offline_alerted"] = True
                    Path(os.environ["TS_NET_TMP"], "route-expired").touch()
                threading.Thread(target=expire_route_when_requested, daemon=True).start()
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
                    self.assertTrue(self._wait(lambda: self._can_connect(http_port)),
                                    "Server2 HTTP listener did not start: " +
                                    log_path.read_text(encoding="utf-8", errors="replace")[-8000:])
                    self.assertTrue(self._wait(lambda: not self._can_bind_udp(udp_port)),
                                    "Server2 UDP listener did not bind")
                    packet = {
                        "type": "chat.message",
                        "sender_peer_id": "android-route-probe",
                        "sender_peer_type": "android",
                        "service_id": "android-main",
                        "target_peer_id": "*",
                        "message_id": "udp-route-probe-" + str(time.time_ns()),
                        "created_at_ms": int(time.time() * 1000),
                        "display_name": "route-probe",
                        "body": "udp route observation",
                    }
                    wire = server2.encode_packet(packet, server2.RESCUE_SECRET)
                    self.assertEqual("chat.message",
                                     server2.decode_packet(wire, server2.RESCUE_SECRET)["type"])
                    sender = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                    sender.bind((local_ip, 0))
                    sender.sendto(wire, (local_ip, udp_port))
                    packet_done = Path(tmp) / "udp-handler-done"
                    self.assertTrue(
                        self._wait(lambda: packet_done.exists()
                                   or Path(tmp, "udp-decode-error").exists()),
                        "UDP datagram did not reach decoder/dispatcher; child log: " +
                        log_path.read_text(encoding="utf-8", errors="replace")[-8000:],
                    )

                    def status_has_route():
                        try:
                            payload = json.dumps({}).encode("utf-8")
                            request = (b"GET /api/cmd_status HTTP/1.1\\r\\n"
                                       + f"Host: 127.0.0.1:{http_port}\\r\\n".encode("ascii")
                                       + b"Connection: close\\r\\nContent-Length: 0\\r\\n\\r\\n")
                            with socket.create_connection(("127.0.0.1", http_port), timeout=2) as client:
                                client.settimeout(2)
                                client.sendall(request)
                                response = b""
                                while True:
                                    chunk = client.recv(65536)
                                    if not chunk: break
                                    response += chunk
                            body = response.partition(b"\\r\\n\\r\\n")[2]
                            status = json.loads(body.decode("utf-8"))
                            return status.get("android-route-probe", {}).get("ip") == local_ip
                        except Exception:
                            return False
                    self.assertTrue(
                        self._wait(status_has_route),
                        "real UDP ingress did not publish its observed source IP; "
                        + "state=" + (Path(tmp, "udp-state.json").read_text(encoding="utf-8")
                                      if Path(tmp, "udp-state.json").exists() else "<no handler state>")
                        + "; decode_error=" + (Path(tmp, "udp-decode-error").read_text(encoding="utf-8")
                                               if Path(tmp, "udp-decode-error").exists() else "<none>")
                        + "; handler_error=" + (Path(tmp, "udp-handler-error").read_text(encoding="utf-8")
                                                if Path(tmp, "udp-handler-error").exists() else "<none>")
                        + "; child_log=" + log_path.read_text(encoding="utf-8", errors="replace")[-5000:],
                    )

                    self._post_force_report(http_port)
                    targets_path = Path(tmp) / "udp-targets.txt"
                    self.assertTrue(targets_path.exists(), "fresh route did not reach UDP send path")
                    fresh_targets = targets_path.read_text(encoding="utf-8").splitlines()
                    self.assertIn("255.255.255.255", fresh_targets)
                    self.assertIn(local_ip, fresh_targets)

                    targets_path.write_text("", encoding="utf-8")
                    Path(tmp, "expire-route").touch()
                    self.assertTrue(self._wait(lambda: Path(tmp, "route-expired").exists()),
                                    "test process did not expire the UDP observation")
                    self._post_force_report(http_port)
                    expired_targets = targets_path.read_text(encoding="utf-8").splitlines()
                    self.assertIn("255.255.255.255", expired_targets)
                    if BASELINE:
                        self.assertIn(local_ip, expired_targets)
                    else:
                        self.assertNotIn(local_ip, expired_targets)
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
