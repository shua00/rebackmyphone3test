"""Differential characterization for Server2 IP provenance and report ordering."""
import os
import time
import unittest
from unittest.mock import patch

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SOURCE_ROOT = os.path.abspath(os.environ.get("TS_NET_SOURCE_ROOT", ROOT))
import sys
sys.path.insert(0, SOURCE_ROOT)
import server2

BASELINE = os.environ.get("TS_NET_EXPECT_PRODUCTION_BASELINE") == "1"


class Server2IpProvenanceTests(unittest.TestCase):

    def test_http_proxy_source_is_not_a_device_ip_match_candidate(self):
        info = {
            "source_ip": "203.0.113.44",
            "local_ip": "192.168.1.55",
            "network": {"local_ip": "192.168.1.55"},
        }
        with patch.dict(server2.ALL_DEVICES_STATUS, {"device-a": info}, clear=True):
            if BASELINE:
                self.assertEqual(["device-a"], server2.resolve_target_devices("203.0.113.44"))
            else:
                self.assertEqual([], server2.resolve_target_devices("203.0.113.44"))
            self.assertEqual(["device-a"], server2.resolve_target_devices("192.168.1.55"))

    def test_http_source_and_self_reported_ip_do_not_become_udp_route(self):
        info = {
            "source_ip": "203.0.113.44",
            "local_ip": "192.168.1.55",
            "last_valid_ip": "192.168.1.55",
        }
        self.assertEqual((None, None), server2.resolve_device_udp_route(info, "192.168.1.3"))

    def test_stale_or_unstamped_udp_source_is_not_a_candidate(self):
        info = {
            "udp_source_ip": "198.51.100.27",
            "udp_source_received_at": int(time.time() * 1000) - 60 * 60 * 1000,
            "received_at": 1,
            "offline_alerted": True,
        }
        expected = (None, "198.51.100.27") if BASELINE else (None, None)
        self.assertEqual(expected, server2.resolve_device_udp_route(info, "192.168.1.3"))
        unstamped = {"udp_source_ip": "198.51.100.27"}
        expected_unstamped = (None, "198.51.100.27") if BASELINE else (None, None)
        self.assertEqual(expected_unstamped, server2.resolve_device_udp_route(unstamped, "192.168.1.3"))

    def test_fresh_udp_observation_is_eligible_for_remote_route(self):
        info = {
            "udp_source_ip": "10.40.0.23",
            "udp_source_received_at": int(time.time() * 1000) - 1000,
            "received_at": 1,
        }
        self.assertEqual((None, "10.40.0.23"),
                         server2.resolve_device_udp_route(info, "192.168.1.3"))

    def test_future_udp_observation_is_rejected(self):
        info = {
            "udp_source_ip": "10.40.0.23",
            "udp_source_received_at": int(time.time() * 1000) + 60_000,
        }
        expected = (None, "10.40.0.23") if BASELINE else (None, None)
        self.assertEqual(expected, server2.resolve_device_udp_route(info, "192.168.1.3"))

    def test_invalid_udp_source_addresses_are_rejected(self):
        for address in ("127.0.0.1", "169.254.1.2", "224.0.0.1", "0.0.0.0"):
            with self.subTest(address=address):
                info = {
                    "udp_source_ip": address,
                    "udp_source_received_at": int(time.time() * 1000),
                }
                self.assertEqual((None, None),
                                 server2.resolve_device_udp_route(info, "192.168.1.3"))

    @unittest.skipIf(BASELINE, "the pinned production baseline has no report ordering gate")
    def test_report_state_ordering_rejects_delayed_old_report_and_accepts_reboot_with_new_clock(self):
        base_ms = 1_800_000_000_000
        current = {"timestamp": base_ms + 2_000, "uptime_ms": 200, "received_at": base_ms + 3_000}
        delayed = {"timestamp": base_ms + 1_000, "uptime_ms": 1000, "received_at": base_ms + 4_000}
        rebooted = {"timestamp": base_ms + 3_000, "uptime_ms": 10, "received_at": base_ms + 4_000}
        same_time_newer_uptime = {"timestamp": base_ms + 3_000, "uptime_ms": 20, "received_at": base_ms + 5_000}
        same_time_older_uptime = {"timestamp": base_ms + 3_000, "uptime_ms": 5, "received_at": base_ms + 6_000}
        self.assertFalse(server2._is_report_state_newer(current, delayed))
        self.assertTrue(server2._is_report_state_newer(current, rebooted))
        self.assertTrue(server2._is_report_state_newer(rebooted, same_time_newer_uptime))
        self.assertFalse(server2._is_report_state_newer(same_time_newer_uptime, same_time_older_uptime))

    @unittest.skipIf(BASELINE, "the pinned production baseline has no report ordering gate")
    def test_seconds_and_far_future_timestamps_are_not_ordering_keys(self):
        now_ms = int(time.time() * 1000)
        current = {"timestamp": now_ms - 10_000, "received_at": now_ms - 9_000, "uptime_ms": 10}
        seconds_timestamp = {"timestamp": now_ms // 1000, "received_at": now_ms + 1, "uptime_ms": 20}
        far_future = {"timestamp": now_ms + 2 * 86400000, "received_at": now_ms + 2, "uptime_ms": 20}
        self.assertFalse(server2._is_report_state_newer(current, seconds_timestamp))
        self.assertFalse(server2._is_report_state_newer(current, far_future))

    @unittest.skipIf(BASELINE, "the pinned production baseline has no report ordering gate")
    def test_http_report_is_not_compared_against_udp_only_server_receive_time(self):
        now_ms = int(time.time() * 1000)
        udp_only_state = {
            "received_at": now_ms,
            "udp_source_ip": "10.40.0.23",
            "udp_source_received_at": now_ms,
        }
        report = {
            "timestamp": now_ms - 5_000,
            "received_at": now_ms + 1,
            "uptime_ms": 500_000,
        }
        self.assertTrue(server2._is_report_state_newer(udp_only_state, report))

    @unittest.skipIf(BASELINE, "the pinned production baseline has no report ordering gate")
    def test_report_without_device_timestamp_cannot_replace_timestamped_state(self):
        now_ms = int(time.time() * 1000)
        current = {"timestamp": now_ms - 10_000, "uptime_ms": 200, "received_at": now_ms - 9_000}
        incoming_without_timestamp = {"received_at": now_ms + 1, "uptime_ms": 300}
        self.assertFalse(server2._is_report_state_newer(current, incoming_without_timestamp))

    @unittest.skipIf(BASELINE, "the pinned production baseline has no atomic report publisher")
    def test_stale_report_does_not_replace_current_state_and_http_source_stays_non_routable(self):
        now_ms = int(time.time() * 1000)
        current = {
            "timestamp": now_ms - 10_000,
            "uptime_ms": 200,
            "received_at": now_ms - 9_000,
            "network": {"local_ip": "192.168.1.55"},
            "udp_source_ip": "10.40.0.23",
            "udp_source_received_at": int(time.time() * 1000),
            "last_chat": 2_100_000,
        }
        with patch.dict(server2.ALL_DEVICES_STATUS, {"device-a": current}, clear=True):
            self.assertFalse(server2._publish_report_state(
                "device-a",
                {"timestamp": now_ms - 20_000, "uptime_ms": 100, "received_at": now_ms + 1,
                 "network": {"local_ip": "192.168.1.99"}},
                "203.0.113.44"))
            self.assertEqual("192.168.1.55", server2.ALL_DEVICES_STATUS["device-a"]["network"]["local_ip"])
            self.assertTrue(server2._publish_report_state(
                "device-a",
                {"timestamp": now_ms - 5_000, "uptime_ms": 10, "received_at": now_ms + 2,
                 "network": {"local_ip": "192.168.1.99"}},
                "203.0.113.44"))
            merged = server2.ALL_DEVICES_STATUS["device-a"]
            self.assertEqual("203.0.113.44", merged["source_ip"])
            self.assertEqual("10.40.0.23", merged["udp_source_ip"])
            self.assertEqual("192.168.1.99", merged["local_ip"])
            self.assertEqual([], server2.resolve_target_devices("203.0.113.44"))


    @unittest.skipIf(BASELINE, "the pinned production baseline sends explicit IPs without route provenance")
    def test_explicit_udp_targets_require_fresh_observation_not_last_valid_or_local_ip(self):
        now_ms = int(time.time() * 1000)
        info = {
            "local_ip": "192.168.1.55",
            "network": {"local_ip": "192.168.1.55"},
            "last_valid_ip": "10.40.0.23",
            "udp_source_ip": "10.40.0.23",
            "udp_source_received_at": now_ms - 11 * 60 * 1000,
            "offline_alerted": True,
        }
        with patch.dict(server2.ALL_DEVICES_STATUS, {"device-a": info}, clear=True):
            self.assertEqual([], server2.resolve_explicit_udp_targets("10.40.0.23"))
            self.assertEqual([], server2.resolve_explicit_udp_targets("192.168.1.55"))
            fresh = dict(info)
            fresh["udp_source_received_at"] = now_ms
            fresh["offline_alerted"] = False
            with patch.dict(server2.ALL_DEVICES_STATUS, {"device-a": fresh}, clear=True):
                self.assertEqual(["10.40.0.23"],
                                 server2.resolve_explicit_udp_targets("192.168.1.55"))
                self.assertEqual(["10.40.0.23"],
                                 server2.resolve_explicit_udp_targets("10.40.0.23"))



if __name__ == "__main__":
    unittest.main()
