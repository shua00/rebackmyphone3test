from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/com/example/devicefinder"


class LanTransferDiscoveryIsolationTests(unittest.TestCase):
    def read(self, name):
        return (JAVA / name).read_text(encoding="utf-8")

    def extract_java_method(self, source, signature):
        start = source.index(signature)
        brace = source.index("{", start)
        depth = 0
        for index in range(brace, len(source)):
            if source[index] == "{":
                depth += 1
            elif source[index] == "}":
                depth -= 1
                if depth == 0:
                    return source[start:index + 1]
        raise AssertionError(f"Unclosed Java method: {signature}")

    def test_directory_is_owned_by_file_transfer_and_never_authenticates(self):
        source = self.read("LanTransferPeerDirectory.java")
        self.assertIn('PREFS = "lan_transfer_peer_directory_v1"', source)
        self.assertNotIn("LanChat", source)
        self.assertNotIn("LanTransferAuthenticator", source)
        self.assertIn("isAuthenticated() { return false; }", source)
        self.assertIn("ENDPOINT_TTL_MS = 120_000L", source)

    def test_chat_discovery_is_optional_hint_only(self):
        source = self.read("LanTransferPeerDirectory.java")
        self.assertIn("recordChatDiscoveryHint", source)
        self.assertIn("recordFileDiscoveryCandidate", source)
        self.assertIn("isAuthenticated() { return false; }", source)

    def test_discovery_uses_dedicated_udp_port_and_never_chat_socket(self):
        source = self.read("LanTransferDiscovery.java")
        self.assertIn("UDP_PORT = 38472", source)
        self.assertNotIn("LanChat", source)
        self.assertNotIn("8888", source)
        self.assertIn("recordFileDiscoveryCandidate", source)
        self.assertIn("unauthenticated LAN candidate discovery", source)
        self.assertIn("BeaconDispatcher", source)
        announce = self.extract_java_method(source, "private void announce(boolean userRequested)")
        self.assertIn("dispatcher.send(pathOwner.pathVersion(), pathOwner, sender, packet", announce)
        self.assertIn("pathSnapshot == snapshot", announce)
        owned = announce[announce.index("if (pathOwner != null)"):announce.index("} else {")]
        self.assertIn("dispatcher.send(pathOwner.pathVersion(), pathOwner, sender, packet", owned)
        self.assertNotIn("sender.send(packet)", owned)
        self.assertIn("pathSnapshot == snapshot", owned)
        self.assertIn("sender.send(packet)", announce)  # legacy ownerless compatibility only

    def test_endpoint_lookup_is_current_network_scoped(self):
        source = self.read("LanTransferPeerDirectory.java")
        self.assertIn("activateNetwork", source)
        self.assertIn("findCurrent", source)
        self.assertIn("loadCurrent", source)
        self.assertIn("item.networkFingerprint.equals(network)", source)
        self.assertIn("now-item.lastSeenAtMs<=ENDPOINT_TTL_MS", source)

    def test_chat_path_listener_binding_is_exact_and_separate_from_ephemeral_sender_binding(self):
        source = self.read("LanSocketBinding.java")
        self.assertIn("bindDatagramListenerSocket", source)
        self.assertIn("new java.net.InetSocketAddress(path.localAddress, port)", source)
        self.assertIn("requireAndroidNetwork(path)", source)
        self.assertIn("Listener socket must be open and unbound", source)
        self.assertIn("socket.getLocalPort() != port", source)

    def test_pairing_control_is_independent_per_path_and_uses_all_fresh_endpoints(self):
        service = self.read("TrackingService.java")
        directory = self.read("LanTransferPeerDirectory.java")
        self.assertIn("lanTransferPairingControlHosts", service)
        self.assertIn("createLanTransferPairingControlHost(owner)", service)
        self.assertIn("findLanTransferPairingHost(sessionId, peerId)", service)
        self.assertIn("closeLanTransferPairingInitiatorsForMissingPaths(desiredFingerprints)", service)
        self.assertIn("LanTransferPeerDirectory.findCurrentAll", service)
        self.assertIn("pathsByFingerprint.get(candidate.networkFingerprint)", service)
        self.assertIn("public static List<Candidate> findCurrentAll", directory)
        self.assertIn("private void stopLanTransferPairingControlHost()", service)
        pairing_stop = self.extract_java_method(service, "private void stopLanTransferPairingControlHost()")
        self.assertIn("lanDispatchGate.withPathWrites(identities, detach)", pairing_stop)
        self.assertIn("host.pathOwner().revoke()", pairing_stop)
        self.assertLess(pairing_stop.index("withPathWrites"), pairing_stop.index("host.close()"))
        self.assertNotIn("lanTransferPairingControlFingerprint", service)

    def test_pairing_refresh_uses_two_phase_owner_gated_replacement(self):
        service = self.read("TrackingService.java")
        refresh = self.extract_java_method(
            service, "private void refreshLanTransferPairingControlHost(String reason)"
        )
        self.assertIn("lanDispatchGate.withPathWrites(retire, detachRetired)", refresh)
        self.assertIn("old.pathOwner().revoke()", refresh)
        self.assertIn("lanTransferPairingControlHosts.remove(identity, old)", refresh)
        self.assertLess(refresh.index("withPathWrites(retire"), refresh.index("old.close()"))
        self.assertIn("new LanPathResourceOwner(version, lanPathLifecycle)", refresh)
        self.assertIn("lanPathLifecycle.isCurrent(version)", refresh)
        self.assertIn("lanTransferPairingControlHosts.put(identity, host)", refresh)
        self.assertIn("host.start(path, path.localAddress", refresh)
        self.assertLess(refresh.index("lanTransferPairingControlHosts.put(identity, host)"),
                        refresh.index("host.start(path, path.localAddress"))
        self.assertIn("remove(identity, host)", refresh)
        self.assertLess(refresh.index("closeLanTransferPairingInitiatorsForMissingPaths(desiredFingerprints)"),
                        refresh.index("resumePendingLanPairingCommits()"))
        self.assertNotIn("existing.close()", refresh)

    def test_file_sender_uses_all_fresh_endpoints_on_their_exact_active_paths(self):
        service = self.read("LanTransferSenderService.java")
        worker = self.read("LanTransferSenderWorker.java")
        self.assertIn("LanTransferPeerDirectory.findCurrentAll", service)
        self.assertIn("candidate.networkFingerprint", service)
        self.assertIn("currentLanNetworkPaths()", service)
        self.assertIn("LanTransferPathSet.select(wifi,localCandidates,excludedInterfaces)", service)
        self.assertIn("TRANSPORT_CELLULAR", service)
        self.assertIn("TRANSPORT_VPN", service)
        self.assertIn("currentLanNetworkPaths()", worker)
        self.assertIn("endpoint.networkFingerprint.equals(path.diagnosticFingerprint())", worker)
        self.assertIn("sendOfferAcrossCurrentPaths()", worker)
        self.assertIn("connectAndSendAcrossCurrentPaths()", worker)
        self.assertIn("bounded.size() < 4", worker)
        self.assertIn("No active endpoint/path pair", worker)


    def test_discovery_refresh_uses_gated_two_phase_resource_lifecycle(self):
        service = self.read("TrackingService.java")
        refresh = self.extract_java_method(
            service, "private void refreshLanTransferDiscovery(String reason)"
        )
        self.assertEqual(refresh.count("lanDispatchGate.withPathWrites(java.util.Collections.singleton(identity)"), 2)
        self.assertIn("existing.updatePathSnapshot(path, fingerprint)", refresh)
        self.assertIn("existing.pathOwner().isActive()", refresh)
        self.assertIn("lanDispatchGate.withPathWrites(retire, detachRetired)", refresh)
        self.assertIn("old.pathOwner().revoke()", refresh)
        self.assertIn("lanTransferDiscoveries.remove(identity, old)", refresh)
        self.assertLess(refresh.index("withPathWrites(retire"), refresh.index("old.close()"))
        self.assertIn("new LanPathResourceOwner(version, lanPathLifecycle)", refresh)
        self.assertIn("lanPathLifecycle.isCurrent(version)", refresh)
        self.assertIn("lanTransferDiscoveries.put(identity, discovery)", refresh)
        self.assertLess(refresh.index("lanTransferDiscoveries.put(identity, discovery)"),
                        refresh.index("discovery.start()"))
        self.assertIn("remove(identity, discovery)", refresh)
        self.assertIn("activeFingerprints", refresh)
        self.assertIn("LanTransferPeerDirectory.deactivateNetwork(this, oldFingerprint)", refresh)

    def test_discovery_snapshot_publication_is_atomic_per_operation(self):
        source = self.read("LanTransferDiscovery.java")
        self.assertIn("private volatile PathSnapshot pathSnapshot;", source)
        update = self.extract_java_method(
            source, "public synchronized void updatePathSnapshot(LanNetworkPath path, String fingerprint)"
        )
        self.assertIn("pathSnapshot = new PathSnapshot(path, fingerprint);", update)

        announce = self.extract_java_method(source, "private void announce(boolean userRequested)")
        self.assertEqual(announce.count("PathSnapshot snapshot = pathSnapshot;"), 1)
        self.assertNotIn("pathSnapshot.", announce)
        self.assertIn("snapshot.path", announce)
        self.assertIn("snapshot.broadcastAddress", announce)

        accept = self.extract_java_method(source, "private void acceptCandidate(DatagramPacket packet)")
        self.assertEqual(accept.count("PathSnapshot snapshot = pathSnapshot;"), 1)
        self.assertNotIn("pathSnapshot.", accept)
        self.assertIn("snapshot.path", accept)
        self.assertIn("snapshot.fingerprint", accept)

    def test_discovery_start_rechecks_owner_after_socket_bind_and_thread_start(self):
        source = self.read("LanTransferDiscovery.java")
        start = self.extract_java_method(source, "public synchronized void start()")
        self.assertGreaterEqual(start.count("!ownerActive()"), 3)
        self.assertIn("Discovery path owner revoked during bind", start)
        self.assertIn("Discovery path owner revoked during start", start)

    def test_tracking_service_owns_discovery_lifecycle_and_feature_gate(self):
        service = self.read("TrackingService.java")
        self.assertIn("refreshLanTransferDiscovery(reason);", service)
        self.assertIn("private void refreshLanTransferDiscovery(String reason)", service)
        self.assertIn("LanTransferDiscovery discovery;", service)
        self.assertIn("discovery = new LanTransferDiscovery", service)
        self.assertIn("this::dispatchLanTransferDiscoveryBeacon", service)
        dispatcher = self.extract_java_method(service, "private void dispatchLanTransferDiscoveryBeacon(")
        self.assertIn("lanDispatchGate.dispatch(version, owner, lanPathLifecycle", dispatcher)
        self.assertIn("snapshotGuard.isCurrent()", dispatcher)
        self.assertIn("sender.send(packet);", dispatcher)
        self.assertIn("private void stopLanTransferDiscovery()", service)
        discovery_stop = self.extract_java_method(service, "private void stopLanTransferDiscovery()")
        self.assertIn("lanDispatchGate.withPathWrites(identities, detach)", discovery_stop)
        self.assertIn("discovery.pathOwner().revoke()", discovery_stop)
        self.assertLess(discovery_stop.index("withPathWrites"), discovery_stop.index("discovery.close()"))
        self.assertIn("LanTransferPeerDirectory.activatePath(this, fingerprint);", service)
        self.assertIn("currentLanTransferPathSet(cm)", service)
        self.assertIn("lanTransferDiscoveries", service)
        self.assertIn("lanTransferTcpListeners", service)
        self.assertIn("lanTransferPairingControlHosts", service)
        self.assertIn("createLanTransferPairingControlHost(owner)", service)
        self.assertIn("findLanTransferPairingHost(sessionId, peerId)", service)
        self.assertIn("private void closeLanTransferResources()", service)


if __name__ == "__main__":
    unittest.main()
