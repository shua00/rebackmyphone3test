"""Static contract for event-driven LAN file-transfer path reconciliation."""

from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
SERVICE = ROOT / "app/src/main/java/com/example/devicefinder/TrackingService.java"


class LanTransferEventDrivenContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = SERVICE.read_text(encoding="utf-8")

    def _method(self, signature, next_signature):
        start = self.source.index(signature)
        end = self.source.index(next_signature, start)
        return self.source[start:end]

    def test_no_unconditional_periodic_path_reconciliation_remains(self):
        self.assertNotIn("lanTransferPathRefreshRunnable", self.source)
        self.assertNotIn("periodic LAN path reconciliation", self.source)
        self.assertNotIn("postDelayed(lanTransferPathRefreshRunnable", self.source)

    def test_service_startup_seeds_transfer_resources_once(self):
        start = self.source.index("// Seed the initial plan once;")
        end = self.source.index("startLocationUpdates();", start)
        startup = self.source[start:end]
        self.assertIn("lan-transfer-startup-path-refresh", startup)
        self.assertIn('refreshLanTransferTcpListener("service startup")', startup)

    def test_hotspot_and_tethering_events_refresh_chat_and_transfer_paths(self):
        receiver = self._method(
            "private void registerLanHotspotStateReceiver(",
            "private void registerNetworkCallback(",
        )
        self.assertIn("android.net.wifi.WIFI_AP_STATE_CHANGED", receiver)
        self.assertIn("android.net.conn.TETHER_STATE_CHANGED", receiver)
        self.assertIn("refreshLanChatListenerPathPlan(cm, reason)", receiver)
        self.assertIn("refreshLanTransferTcpListener(reason)", receiver)

    def test_wifi_network_events_still_reconcile_transfer_resources(self):
        start = self.source.index("private void refreshWifiLanTransport(")
        end = self.source.index("/** User-triggered refresh;", start)
        refresh = self.source[start:end]
        self.assertIn("refreshLanTransferTcpListener(reason)", refresh)
        start = self.source.index("private static final class WifiLanNetworkCallback")
        end = self.source.index("private boolean unregisterNetworkCallbackSafely", start)
        callbacks = self.source[start:end]
        self.assertIn("refreshWifiLanTransport(\"Wi-Fi available\")", callbacks)
        self.assertIn("refreshWifiLanTransport(\"Wi-Fi lost\")", callbacks)
        self.assertIn("refreshWifiLanTransport(\"Wi-Fi link properties changed\")", callbacks)


if __name__ == "__main__":
    unittest.main()
