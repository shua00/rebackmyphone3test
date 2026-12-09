"""Characterize Server2's IP provenance and observed-UDP candidate boundary.

The same class is run against the Candidate checkout and the pinned production
Baseline by PythonProductionBaselineHarnessTests.
"""
import json
import os
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOT = Path(os.environ.get("TS_NET_SOURCE_ROOT", str(ROOT))).resolve()
sys.path.insert(0, str(SOURCE_ROOT))

import server2


class Server2IpProvenanceTests(unittest.TestCase):

    def test_http_proxy_source_and_self_reported_ips_do_not_become_udp_route(self):
        info = {
            "source_ip": "203.0.113.44",
            "local_ip": "192.168.1.55",
            "last_valid_ip": "192.168.1.55",
            "received_at": 1760000000000,
        }
        self.assertEqual((None, None), server2.resolve_device_udp_route(info, "192.168.1.3"))

    def test_stale_offline_udp_source_is_still_returned_as_observed_candidate(self):
        info = {
            "source_ip": "203.0.113.44",
            "local_ip": "192.168.1.55",
            "last_valid_ip": "192.168.1.55",
            "udp_source_ip": "198.51.100.27",
            "received_at": 1,
            "offline_alerted": True,
        }
        self.assertEqual(
            (None, "198.51.100.27"),
            server2.resolve_device_udp_route(info, "192.168.1.3"),
        )

    def test_invalid_udp_source_addresses_are_rejected(self):
        for address in ("127.0.0.1", "169.254.1.2", "224.0.0.1", "0.0.0.0"):
            with self.subTest(address=address):
                self.assertEqual((None, None), server2.resolve_device_udp_route(
                    {"udp_source_ip": address}, "192.168.1.3"))

    def test_udp_source_is_remote_candidate_even_when_server_subnet_differs(self):
        info = {"udp_source_ip": "10.40.0.23", "received_at": 1}
        self.assertEqual(
            (None, "10.40.0.23"),
            server2.resolve_device_udp_route(info, "192.168.1.3"),
        )


if __name__ == "__main__":
    unittest.main()
