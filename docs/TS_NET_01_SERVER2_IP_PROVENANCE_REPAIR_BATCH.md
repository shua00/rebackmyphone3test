"""Real HTTP listener test for same-device report completion inversion."""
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
DEVICE_TOKEN = "your_private_secret_key"


class Server2HttpReportOrderingTests(unittest.TestCase):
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

    def _request(self, port, method, path, body=None, timeout=8.0):
        payload = b"" if body is None else json.dumps(body).encode("utf-8")
        request = (
            f"{method} {path} HTTP/1.1\r\n"
            f"Host: 127.0.0.1:{port}\r\n"
            "Connection: close\r\n"
            "Content-Type: application/json\r\n"
            f"Content-Length: {len(payload)}\r\n\r\n"
        ).encode("ascii") + payload
        with socket.create_connection(("127.0.0.1", port), timeout=timeout) as sock:
            sock.settimeout(timeout)
            sock.sendall(request)
            chunks = []
            while True:
                chunk = sock.recv(65536)
                if not chunk:
                    break
                chunks.append(chunk)
        response = b"".join(chunks)
        header, _, response_body = response.partition(b"\r\n\r\n")
        return header.decode("latin1", errors="replace"), response_body

    def test_delayed_old_http_report_cannot_overwrite_newer_live_snapshot(self):
        port = self._free_port()
        with tempfile.TemporaryDirectory(prefix="ts-net-report-order-") as tmp:
            source_root = os.path.abspath(os.environ.get("TS_NET_SOURCE_ROOT", ROOT))
            env = os.environ.copy()
            env.update({
                "TS_NET_SOURCE_ROOT": source_root,
                "TS_NET_TMP": tmp,
                "TS_NET_PORT": str(port),
                "PYTHONUNBUFFERED": "1",
            })
            child = textwrap.dedent("""
                import os, sys, time
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_SOURCE_ROOT"])
                import server2
                server2.PORT = int(os.environ["TS_NET_PORT"])
                server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")
                server2.health_server = lambda: None
                server2.udp_listener = lambda: None
                server2.offline_detector = lambda: None
                server2.cmd_cleaner = lambda: None
                original_save_report = server2.save_report
                def gated_save_report(dev_id, data, source_ip):
                    result = original_save_report(dev_id, data, source_ip)
                    if data.get("_test_gate") == "old":
                        Path(os.environ["TS_NET_TMP"], "old-report-saved").touch()
                        while not Path(os.environ["TS_NET_TMP"], "release-old-report").exists():
                            time.sleep(0.01)
                    return result
                server2.save_report = gated_save_report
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
                    now_ms = int(time.time() * 1000)
                    old_report = {
                        "token": DEVICE_TOKEN,
                        "device_id": "report-order-device",
                        "timestamp": now_ms - 20_000,
                        "uptime_ms": 200_000,
                        "network": {"local_ip": "192.168.1.10"},
                        "battery": {},
                        "location": {},
                        "nearby_wifi": [],
                        "_test_gate": "old",
                    }
                    new_report = {
                        "token": DEVICE_TOKEN,
                        "device_id": "report-order-device",
                        "timestamp": now_ms - 10_000,
                        "uptime_ms": 210_000,
                        "network": {"local_ip": "192.168.1.20"},
                        "battery": {},
                        "location": {},
                        "nearby_wifi": [],
                    }
                    old_result = {}
                    def send_old():
                        old_result["response"] = self._request(port, "POST", "/api/report", old_report)
                    import threading
                    old_thread = threading.Thread(target=send_old, daemon=True)
                    old_thread.start()
                    marker = Path(tmp) / "old-report-saved"
                    self.assertTrue(self._wait(marker.exists), "older report did not reach post-commit barrier")
                    new_header, new_body = self._request(port, "POST", "/api/report", new_report)
                    self.assertIn("200 OK", new_header)
                    self.assertIn(b'"status": "success"', new_body)
                    Path(tmp, "release-old-report").touch()
                    old_thread.join(timeout=8)
                    self.assertFalse(old_thread.is_alive(), "older report handler did not leave barrier")
                    status_header, status_body = self._request(port, "GET", "/api/cmd_status")
                    self.assertIn("200 OK", status_header)
                    status = json.loads(status_body.decode("utf-8"))
                    observed_ip = status["report-order-device"]["ip"]
                    expected_ip = "192.168.1.10" if BASELINE else "192.168.1.20"
                    self.assertEqual(expected_ip, observed_ip)
                finally:
                    Path(tmp, "release-old-report").touch()
                    if proc.poll() is None:
                        proc.terminate()
                        try:
                            proc.wait(timeout=8)
                        except subprocess.TimeoutExpired:
                            proc.kill()
                            proc.wait(timeout=5)


    def test_delayed_old_http_batch_report_cannot_overwrite_newer_live_snapshot(self):
        port = self._free_port()
        with tempfile.TemporaryDirectory(prefix="ts-net-batch-report-order-") as tmp:
            source_root = os.path.abspath(os.environ.get("TS_NET_SOURCE_ROOT", ROOT))
            env = os.environ.copy()
            env.update({
                "TS_NET_SOURCE_ROOT": source_root,
                "TS_NET_TMP": tmp,
                "TS_NET_PORT": str(port),
                "PYTHONUNBUFFERED": "1",
            })
            child = textwrap.dedent("""
                import os, sys, time
                from pathlib import Path
                sys.path.insert(0, os.environ["TS_NET_SOURCE_ROOT"])
                import server2
                server2.PORT = int(os.environ["TS_NET_PORT"])
                server2.CHAT_DEDUP_DB = os.path.join(os.environ["TS_NET_TMP"], "server2-chat.sqlite3")
                server2.health_server = lambda: None
                server2.udp_listener = lambda: None
                server2.offline_detector = lambda: None
                server2.cmd_cleaner = lambda: None
                original_save_report = server2.save_report
                def gated_save_report(dev_id, data, source_ip):
                    result = original_save_report(dev_id, data, source_ip)
                    if data.get("_test_gate") == "old-batch":
                        Path(os.environ["TS_NET_TMP"], "old-batch-report-saved").touch()
                        while not Path(os.environ["TS_NET_TMP"], "release-old-batch-report").exists():
                            time.sleep(0.01)
                    return result
                server2.save_report = gated_save_report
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
                    now_ms = int(time.time() * 1000)
                    old_item = {
                        "token": DEVICE_TOKEN,
                        "device_id": "report-order-device",
                        "timestamp": now_ms - 20_000,
                        "uptime_ms": 200_000,
                        "network": {"local_ip": "192.168.1.10"},
                        "battery": {},
                        "location": {},
                        "nearby_wifi": [],
                        "_test_gate": "old-batch",
                    }
                    batch = {
                        "token": DEVICE_TOKEN,
                        "device_id": "report-order-device",
                        "reports": [old_item],
                    }
                    old_result = {}
                    def send_old_batch():
                        old_result["response"] = self._request(
                            port, "POST", "/api/report_batch", batch)
                    import threading
                    old_thread = threading.Thread(target=send_old_batch, daemon=True)
                    old_thread.start()
                    marker = Path(tmp) / "old-batch-report-saved"
                    self.assertTrue(
                        self._wait(marker.exists),
                        "older batch report did not reach post-commit barrier",
                    )
                    new_report = {
                        "token": DEVICE_TOKEN,
                        "device_id": "report-order-device",
                        "timestamp": now_ms - 10_000,
                        "uptime_ms": 210_000,
                        "network": {"local_ip": "192.168.1.20"},
                        "battery": {},
                        "location": {},
                        "nearby_wifi": [],
                    }
                    new_header, new_body = self._request(
                        port, "POST", "/api/report", new_report)
                    self.assertIn("200 OK", new_header)
                    self.assertIn(b'"status": "success"', new_body)
                    Path(tmp, "release-old-batch-report").touch()
                    old_thread.join(timeout=8)
                    self.assertFalse(old_thread.is_alive(),
                                     "older batch handler did not leave barrier")
                    batch_header, batch_body = old_result["response"]
                    self.assertIn("200 OK", batch_header)
                    self.assertIn(b'"accepted": 1', batch_body)
                    status_header, status_body = self._request(
                        port, "GET", "/api/cmd_status")
                    self.assertIn("200 OK", status_header)
                    status = json.loads(status_body.decode("utf-8"))
                    expected_ip = "192.168.1.10" if BASELINE else "192.168.1.20"
                    self.assertEqual(expected_ip, status["report-order-device"]["ip"])
                finally:
                    Path(tmp, "release-old-batch-report").touch()
                    if proc.poll() is None:
                        proc.terminate()
                        try:
                            proc.wait(timeout=8)
                        except subprocess.TimeoutExpired:
                            proc.kill()
                            proc.wait(timeout=5)



if __name__ == "__main__":
    unittest.main()


## Dynamic verification: reverse-proxy TCP peer isolation

A real Server2 HTTP listener is reached through a separate loopback TCP forwarding proxy. The report's self-reported local_ip is 192.168.1.55 while Server2 observes the proxy TCP peer as 127.0.0.1. The test then asks the production target-matching helper whether 127.0.0.1 identifies that device: the pinned Baseline does, because it treats HTTP source_ip as a device address; Candidate does not. This validates the proxy-peer distinction in an isolated reverse-proxy topology, not a Cloudflare production deployment.

## Dynamic verification: delayed batch report completion inversion

A real POST /api/report_batch request is paused after its report has been durably saved. A newer single POST /api/report is published first, then the old batch handler is released. The fixed Baseline reproduces the stale overwrite; Candidate retains the newer snapshot. This is separate from the single-report ordering test and runs against both Candidate and the pinned Baseline wrapper.


## Explicit-target UDP provenance closure (Candidate follow-up)

A full consumer review found that per-device admin buttons supplied raw IP strings to `/api/control`; the explicit-target branch of `smart_send()` previously sent those strings directly, bypassing the fresh UDP observation TTL. This included stale `last_valid_ip` fallbacks and device-reported `local_ip` values.

Candidate now resolves explicit IP selections to known device records, then sends UDP only to each device's fresh `udp_source_ip` observation. Device-reported `local_ip` may still identify a device for HTTP command queueing, but is not itself used as a UDP endpoint. Stale `last_valid_ip` remains a display/history hint only. Per-device UI buttons no longer fall back to `last_valid_ip`; when neither a report-provided local IP nor a fresh UDP observation exists, those direct controls are disabled rather than targeting an old address.

New differential coverage includes helper-level explicit target resolution, a real `POST /api/control` stale explicit-IP send-path test, and a UI source assertion. The pinned Baseline is expected to send the explicit stale IP; Candidate must not.
