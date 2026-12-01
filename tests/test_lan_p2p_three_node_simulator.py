import unittest

from lan_p2p_three_node_simulator import (
    Path,
    ThreeNodeLanSimulator,
    reference_three_phone_topology,
    reference_hotspot_asymmetric_topology,
    reference_vpn_asymmetric_topology,
    has_unique_broadcast_ingress_subnet,
)


class ThreeNodeLanSimulatorTest(unittest.TestCase):
    def test_single_path_route_reuse_has_constant_discovery_cost(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")

        self.assertTrue(sim.send("a", "b", "resource-warmup")[0])
        before = sim.metrics_snapshot()
        for index in range(100):
            self.assertTrue(sim.send("a", "b", "resource-reuse-%d" % index)[0])
        after = sim.metrics_snapshot()

        self.assertEqual(
            after["route_reuse_hits"] - before["route_reuse_hits"], 100)
        self.assertEqual(
            after["broadcast_probes"], before["broadcast_probes"])
        self.assertEqual(
            after["discovery_path_candidates_examined"],
            before["discovery_path_candidates_examined"])
        self.assertEqual(
            after["data_dispatches"] - before["data_dispatches"], 100)
        self.assertEqual(
            after["route_candidates_examined"] - before["route_candidates_examined"],
            100)
        sim.assert_invariants()

    def test_idle_outbox_window_creates_no_background_retry_or_discovery_work(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.block_broadcast("lan", "lan")
        self.assertFalse(sim.send("a", "b", "idle-pending")[0])
        before = sim.metrics_snapshot()

        sim.advance_time(60_000)

        after = sim.metrics_snapshot()
        self.assertEqual(after["outbox_recovery_attempts"],
                         before["outbox_recovery_attempts"])
        self.assertEqual(after["broadcast_candidate_checks"],
                         before["broadcast_candidate_checks"])
        self.assertEqual(after["broadcast_probes"], before["broadcast_probes"])
        self.assertEqual(after["data_dispatches"], before["data_dispatches"])
        self.assertIn("idle-pending", sim.nodes["a"].outbox)
        self.assertFalse(any(
            event["event"] == "peer.discovered"
            and event["at"] > before.get("last_event_at", -1)
            for event in sim.events[-1:]))
        sim.assert_invariants()

    def test_multi_path_discovery_reports_candidate_scan_cost(self):
        sim = ThreeNodeLanSimulator()
        for index in range(4):
            domain = "lan" if index == 3 else "isolated-%d" % index
            sim.attach_path("a", Path(
                "a-path-%d" % index, "10.%d.0.1" % index,
                "10.%d.0.0/24" % index, domain))
        sim.attach_path("b", Path(
            "b-wifi", "10.3.0.2", "10.3.0.0/24", "lan"))
        sim.allow_unicast("a", "a-path-3", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-path-3")

        self.assertTrue(sim.send("a", "b", "multi-path-scan-cost")[0])
        metrics = sim.metrics_snapshot()
        self.assertEqual(metrics["discovery_path_candidates_examined"], 4)
        self.assertEqual(metrics["broadcast_candidate_checks"], 4)
        self.assertEqual(metrics["broadcast_probes"], 1)
        self.assertEqual(metrics["data_dispatches"], 1)
        sim.assert_invariants()

    def test_fixed_recipient_snapshot_rejects_late_device_after_sender_restart(self):
        sim = ThreeNodeLanSimulator()
        for peer, ip, path in (
                ("sender", "10.0.2.1", "sender-wifi"),
                ("peer-b", "10.0.2.2", "peer-b-wifi"),
                ("peer-c", "10.0.2.3", "peer-c-wifi"),
                ("late-peer", "10.0.2.4", "late-peer-wifi")):
            sim.attach_path(peer, Path(path, ip, "10.0.2.0/24", "lan"))
        for source, source_path, target, target_path in (
                ("sender", "sender-wifi", "peer-b", "peer-b-wifi"),
                ("peer-b", "peer-b-wifi", "sender", "sender-wifi"),
                ("sender", "sender-wifi", "peer-c", "peer-c-wifi"),
                ("peer-c", "peer-c-wifi", "sender", "sender-wifi"),
                ("sender", "sender-wifi", "late-peer", "late-peer-wifi"),
                ("late-peer", "late-peer-wifi", "sender", "sender-wifi")):
            sim.allow_unicast(source, source_path, target, target_path)

        self.assertTrue(sim.freeze_message_recipients(
            "sender", "fixed-audience", {"peer-b", "peer-c"}))
        self.assertTrue(sim.send("sender", "peer-b", "fixed-audience")[0])
        sim.restart_node("sender")
        self.assertEqual(
            sim.nodes["sender"].fixed_recipients["fixed-audience"],
            {"peer-b", "peer-c"})

        # A peer discovered after message creation cannot join the old message.
        self.assertFalse(sim.send("sender", "late-peer", "fixed-audience")[0])
        self.assertNotIn(("late-peer", "fixed-audience"),
                         sim.nodes["sender"].outbox_targets)
        self.assertFalse(sim.nodes["late-peer"].durable_messages)

        self.assertTrue(sim.send("sender", "peer-c", "fixed-audience")[0])
        self.assertIn(("peer-c", "fixed-audience"),
                      sim.nodes["sender"].acked_targets)
        self.assertNotIn(("late-peer", "fixed-audience"),
                         sim.nodes["sender"].acked_targets)
        sim.assert_invariants()

    def test_implicit_first_send_freezes_single_recipient(self):
        sim = ThreeNodeLanSimulator()
        for peer, ip, path in (
                ("sender", "10.0.3.1", "sender-wifi"),
                ("peer-b", "10.0.3.2", "peer-b-wifi"),
                ("late-peer", "10.0.3.3", "late-peer-wifi")):
            sim.attach_path(peer, Path(path, ip, "10.0.3.0/24", "lan"))
        sim.allow_unicast("sender", "sender-wifi", "peer-b", "peer-b-wifi")
        sim.allow_unicast("peer-b", "peer-b-wifi", "sender", "sender-wifi")
        sim.allow_unicast("sender", "sender-wifi", "late-peer", "late-peer-wifi")

        self.assertTrue(sim.send("sender", "peer-b", "implicit-audience")[0])
        self.assertEqual(
            sim.nodes["sender"].fixed_recipients["implicit-audience"], {"peer-b"})
        self.assertFalse(sim.send("sender", "late-peer", "implicit-audience")[0])
        self.assertNotIn(("late-peer", "implicit-audience"),
                         sim.nodes["sender"].outbox_targets)
        self.assertTrue(any(
            event["event"] == "message.late_recipient_rejected"
            and event["target"] == "late-peer"
            for event in sim.events))
        sim.assert_invariants()

    def test_bounded_discovery_window_admits_verified_peers_then_freezes_after_restart(self):
        sim = ThreeNodeLanSimulator()
        for peer, ip, path in (
                ("sender", "10.0.4.1", "sender-wifi"),
                ("peer-b", "10.0.4.2", "peer-b-wifi"),
                ("peer-c", "10.0.4.3", "peer-c-wifi"),
                ("late-peer", "10.0.4.4", "late-peer-wifi")):
            sim.attach_path(peer, Path(path, ip, "10.0.4.0/24", "lan"))
        for target, target_path in (("peer-b", "peer-b-wifi"),
                                    ("peer-c", "peer-c-wifi"),
                                    ("late-peer", "late-peer-wifi")):
            sim.allow_unicast("sender", "sender-wifi", target, target_path)
            sim.allow_unicast(target, target_path, "sender", "sender-wifi")

        self.assertTrue(sim.begin_recipient_discovery_window("sender", "windowed", 100))
        self.assertEqual(sim.nodes["sender"].fixed_recipients["windowed"], set())
        self.assertTrue(sim.admit_discovered_recipient("sender", "windowed", "peer-b"))
        self.assertTrue(sim.admit_discovered_recipient("sender", "windowed", "peer-b"))
        sim.advance_time(50)
        self.assertTrue(sim.admit_discovered_recipient("sender", "windowed", "peer-c"))
        sim.restart_node("sender")
        self.assertEqual(sim.nodes["sender"].fixed_recipients["windowed"],
                         {"peer-b", "peer-c"})
        self.assertEqual(sim.nodes["sender"].recipient_discovery_deadlines["windowed"], 100)

        sim.advance_time(50)
        self.assertFalse(sim.admit_discovered_recipient("sender", "windowed", "late-peer"))
        self.assertFalse(sim.send("sender", "late-peer", "windowed")[0])
        self.assertTrue(sim.send("sender", "peer-b", "windowed")[0])
        self.assertTrue(sim.send("sender", "peer-c", "windowed")[0])
        self.assertNotIn(("late-peer", "windowed"), sim.nodes["sender"].outbox_targets)
        sim.assert_invariants()

    def test_message_ack_and_outbox_state_are_independent_per_fixed_recipient(self):
        sim = ThreeNodeLanSimulator()
        for peer, ip, path in (
                ("sender", "10.0.1.1", "sender-wifi"),
                ("peer-b", "10.0.1.2", "peer-b-wifi"),
                ("peer-c", "10.0.1.3", "peer-c-wifi")):
            sim.attach_path(peer, Path(path, ip, "10.0.1.0/24", "lan"))
        for source, source_path, target, target_path in (
                ("sender", "sender-wifi", "peer-b", "peer-b-wifi"),
                ("peer-b", "peer-b-wifi", "sender", "sender-wifi"),
                ("sender", "sender-wifi", "peer-c", "peer-c-wifi"),
                ("peer-c", "peer-c-wifi", "sender", "sender-wifi")):
            sim.allow_unicast(source, source_path, target, target_path)

        self.assertTrue(sim.freeze_message_recipients(
            "sender", "shared-short-message", {"peer-b", "peer-c"}))
        sim.dropped_acks.add(("sender", "peer-b"))
        self.assertTrue(sim.send("sender", "peer-b", "shared-short-message")[0])
        self.assertIn(("peer-b", "shared-short-message"),
                      sim.nodes["sender"].outbox_targets)
        self.assertNotIn(("peer-b", "shared-short-message"),
                         sim.nodes["sender"].acked_targets)

        self.assertTrue(sim.send("sender", "peer-c", "shared-short-message")[0])
        sender = sim.nodes["sender"]
        self.assertIn(("peer-c", "shared-short-message"), sender.acked_targets)
        self.assertIn(("peer-b", "shared-short-message"), sender.outbox_targets)
        # Aggregate compatibility views may legitimately overlap during partial delivery.
        self.assertIn("shared-short-message", sender.acked)
        self.assertIn("shared-short-message", sender.outbox)

        sim.dropped_acks.remove(("sender", "peer-b"))
        self.assertEqual(sim.recover_outbox("sender", "peer-b"), 1)
        sender = sim.nodes["sender"]
        self.assertIn(("peer-b", "shared-short-message"), sender.acked_targets)
        self.assertIn(("peer-c", "shared-short-message"), sender.acked_targets)
        self.assertFalse(sender.outbox_targets)
        self.assertNotIn("shared-short-message", sender.outbox)
        self.assertIn("shared-short-message",
                      sim.nodes["peer-b"].durable_messages)
        self.assertIn("shared-short-message",
                      sim.nodes["peer-c"].durable_messages)
        sim.assert_invariants()

    def test_fragment_ack_and_outbox_state_are_independent_per_fixed_recipient(self):
        sim = ThreeNodeLanSimulator()
        for peer, ip, path in (
                ("sender", "10.0.0.1", "sender-wifi"),
                ("peer-b", "10.0.0.2", "peer-b-wifi"),
                ("peer-c", "10.0.0.3", "peer-c-wifi")):
            sim.attach_path(peer, Path(path, ip, "10.0.0.0/24", "lan"))
        for source, source_path, target, target_path in (
                ("sender", "sender-wifi", "peer-b", "peer-b-wifi"),
                ("peer-b", "peer-b-wifi", "sender", "sender-wifi"),
                ("sender", "sender-wifi", "peer-c", "peer-c-wifi"),
                ("peer-c", "peer-c-wifi", "sender", "sender-wifi")):
            sim.allow_unicast(source, source_path, target, target_path)

        self.assertTrue(sim.freeze_message_recipients(
            "sender", "shared-message", {"peer-b", "peer-c"}))
        sim.dropped_fragments.add(("sender", "peer-b", "shared-message", 2))
        sim.dropped_fragments.add(("sender", "peer-c", "shared-message", 7))
        self.assertTrue(sim.send_fragmented(
            "sender", "peer-b", "shared-message", 10)[0])
        self.assertTrue(sim.send_fragmented(
            "sender", "peer-c", "shared-message", 10)[0])

        sender = sim.nodes["sender"]
        bitmap_b = set(sender.fragment_ack_bitmaps[("peer-b", "shared-message")])
        bitmap_c = set(sender.fragment_ack_bitmaps[("peer-c", "shared-message")])
        self.assertNotIn(2, bitmap_b)
        self.assertNotIn(7, bitmap_c)
        self.assertIn(("peer-b", "shared-message"), sender.outbox_targets)
        self.assertIn(("peer-c", "shared-message"), sender.outbox_targets)

        # Recreate sender runtime to prove per-recipient bitmaps and pending rows persist.
        sim.restart_node("sender")
        sim.dropped_fragments.remove(("sender", "peer-b", "shared-message", 2))
        self.assertEqual(sim.recover_fragmented(
            "sender", "peer-b", "shared-message"), 1)
        sender = sim.nodes["sender"]
        self.assertIn(("peer-b", "shared-message"), sender.acked_targets)
        self.assertNotIn(("peer-b", "shared-message"), sender.outbox_targets)
        self.assertIn(("peer-c", "shared-message"), sender.outbox_targets)
        self.assertEqual(
            sender.fragment_ack_bitmaps[("peer-c", "shared-message")], bitmap_c)

        sim.dropped_fragments.remove(("sender", "peer-c", "shared-message", 7))
        sim.dropped_fragment_final_acks.add(
            ("sender", "peer-c", "shared-message"))
        # Peer B's message-level aggregate ACK must not make Peer C look delivered.
        self.assertIn("shared-message", sender.acked)
        self.assertEqual(sim.recover_fragmented(
            "sender", "peer-c", "shared-message"), 0)
        self.assertIn(("peer-c", "shared-message"), sender.outbox_targets)
        self.assertNotIn(("peer-c", "shared-message"), sender.acked_targets)

        sim.dropped_fragment_final_acks.remove(
            ("sender", "peer-c", "shared-message"))
        self.assertEqual(sim.recover_fragmented(
            "sender", "peer-c", "shared-message"), 1)
        sender = sim.nodes["sender"]
        self.assertIn(("peer-c", "shared-message"), sender.acked_targets)
        self.assertFalse(sender.outbox_targets)
        self.assertNotIn("shared-message", sender.outbox)
        self.assertIn("shared-message", sender.acked)
        self.assertIn("shared-message", sim.nodes["peer-b"].durable_messages)
        self.assertIn("shared-message", sim.nodes["peer-c"].durable_messages)
        sim.assert_invariants()

    def test_fragment_loss_selectively_recovers_only_missing_index_after_node_restarts(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")
        sim.dropped_fragments.add(("a", "b", "long-loss", 3))

        self.assertTrue(sim.send_fragmented("a", "b", "long-loss", 10)[0])
        self.assertEqual(len(sim.nodes["b"].incoming_fragments[("a", "long-loss")]), 9)
        self.assertEqual(len(sim.nodes["a"].fragment_ack_bitmaps[("b", "long-loss")]), 9)
        self.assertIn("long-loss", sim.nodes["a"].outbox)
        self.assertNotIn("long-loss", sim.nodes["b"].durable_messages)

        # Partial receiver fragments and sender ACK bitmap are durable across runtime restart.
        sim.restart_node("a")
        sim.restart_node("b")
        sim.dropped_fragments.remove(("a", "b", "long-loss", 3))
        self.assertEqual(sim.recover_fragmented("a", "b", "long-loss"), 1)

        self.assertIn("long-loss", sim.nodes["a"].acked)
        self.assertNotIn("long-loss", sim.nodes["a"].outbox)
        self.assertIn("long-loss", sim.nodes["b"].durable_messages)
        self.assertNotIn(("a", "long-loss"), sim.nodes["b"].incoming_fragments)
        self.assertEqual(sim.metrics["fragment_retransmissions"], 1)
        self.assertEqual(sim.metrics["fragment_dispatches"], 10)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "long-loss"]), 1)
        sim.assert_invariants()

    def test_fragment_ack_loss_and_final_ack_loss_recover_same_message_id(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")
        sim.dropped_fragment_acks.add(("a", "b", "long-ack-loss", 2))
        sim.dropped_fragment_final_acks.add(("a", "b", "long-ack-loss"))

        self.assertTrue(sim.send_fragmented("a", "b", "long-ack-loss", 10)[0])
        self.assertIn("long-ack-loss", sim.nodes["b"].durable_messages)
        self.assertNotIn(2, sim.nodes["a"].fragment_ack_bitmaps[("b", "long-ack-loss")])
        self.assertIn("long-ack-loss", sim.nodes["a"].outbox)

        sim.dropped_fragment_acks.remove(("a", "b", "long-ack-loss", 2))
        sim.dropped_fragment_final_acks.remove(("a", "b", "long-ack-loss"))
        self.assertEqual(sim.recover_fragmented("a", "b", "long-ack-loss"), 1)
        self.assertIn("long-ack-loss", sim.nodes["a"].acked)
        self.assertIn("long-ack-loss", sim.nodes["b"].duplicate_deliveries)
        self.assertEqual(sim.metrics["fragment_retransmissions"], 1)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "long-ack-loss"]), 1)
        sim.assert_invariants()

    def test_all_fragment_acks_without_final_ack_use_last_fragment_completion_probe(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")
        sim.dropped_fragment_final_acks.add(("a", "b", "long-final-ack"))

        self.assertTrue(sim.send_fragmented("a", "b", "long-final-ack", 4)[0])
        self.assertEqual(
            sim.nodes["a"].fragment_ack_bitmaps[("b", "long-final-ack")],
            {0, 1, 2, 3})
        self.assertIn("long-final-ack", sim.nodes["a"].outbox)
        sim.dropped_fragment_final_acks.remove(("a", "b", "long-final-ack"))

        self.assertEqual(sim.recover_fragmented("a", "b", "long-final-ack"), 1)
        self.assertIn("long-final-ack", sim.nodes["a"].acked)
        self.assertEqual(sim.metrics["fragment_completion_probes"], 1)
        self.assertEqual(sim.metrics["fragment_retransmissions"], 1)
        self.assertEqual(sim.metrics["fragment_dispatches"], 5)
        self.assertIn("long-final-ack", sim.nodes["b"].duplicate_deliveries)
        sim.assert_invariants()

    def test_out_of_order_and_duplicate_fragments_reassemble_once(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")

        order = [9, 2, 0, 1, 4, 3, 5, 6, 7, 8]
        self.assertTrue(sim.send_fragmented(
            "a", "b", "long-reordered", 10,
            order=order, duplicate_indices=[2, 8])[0])
        self.assertIn("long-reordered", sim.nodes["a"].acked)
        self.assertIn("long-reordered", sim.nodes["b"].durable_messages)
        self.assertIn("long-reordered", sim.nodes["b"].duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "long-reordered"]), 1)
        self.assertEqual(sim.metrics["fragment_dispatches"], 12)
        sim.assert_invariants()

    def test_first_message_discovers_and_second_reuses_verified_route(self):
        sim = reference_three_phone_topology()
        ok1, first_ms = sim.send("note8", "zte", "m-1")
        ok2, second_ms = sim.send("note8", "zte", "m-2")
        self.assertTrue(ok1)
        self.assertTrue(ok2)
        self.assertGreater(first_ms, second_ms)
        self.assertEqual(second_ms, sim.reuse_cost_ms)
        sim.assert_invariants()

    def test_verified_route_reuse_and_expiry_are_deterministic(self):
        sim = ThreeNodeLanSimulator(lease_ms=2_000)
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")

        first_ok, first_ms = sim.send("a", "b", "lease-first")
        route = sim.nodes["a"].routes[("b", "a-wifi")]
        second_ok, second_ms = sim.send("a", "b", "lease-reuse")
        self.assertTrue(first_ok)
        self.assertTrue(second_ok)
        self.assertEqual(first_ms, sim.discovery_cost_ms)
        self.assertEqual(second_ms, sim.reuse_cost_ms)

        sim.advance_time(route.expires_at_ms - sim.now_ms)
        third_ok, third_ms = sim.send("a", "b", "lease-renew")
        self.assertTrue(third_ok)
        self.assertEqual(third_ms, sim.discovery_cost_ms)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "route.verified"]), 2
        )
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "clock.advance"]), 1
        )
        sim.assert_invariants()

    def test_all_six_directions_on_shared_lan_are_independent_and_work(self):
        sim = reference_three_phone_topology()
        directions = [
            ("zte", "note8"), ("note8", "zte"),
            ("zte", "r4x"), ("r4x", "zte"),
            ("note8", "r4x"), ("r4x", "note8"),
        ]
        for index, (source, target) in enumerate(directions):
            delivered, _ = sim.send(source, target, "matrix-%d" % index)
            self.assertTrue(delivered, "%s -> %s" % (source, target))
        sim.assert_invariants()

    def test_same_ip_subnet_does_not_imply_same_broadcast_domain(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "192.168.1.10",
                                  "192.168.1.0/24", "vlan-a"))
        sim.attach_path("b", Path("b-wifi", "192.168.1.20",
                                  "192.168.1.0/24", "vlan-b"))
        delivered, _ = sim.send("a", "b", "isolated")
        self.assertFalse(delivered)
        self.assertIn("isolated", sim.nodes["a"].outbox)

    def test_broadcast_discovery_does_not_imply_unicast_reachability(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        delivered, _ = sim.send("a", "b", "no-unicast")
        self.assertFalse(delivered)
        self.assertTrue(any(e["event"] == "peer.discovered" for e in sim.events))
        self.assertFalse(any(e["event"] == "route.verified" for e in sim.events))

    def test_unicast_reachability_does_not_imply_broadcast_discovery(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.block_broadcast("lan", "lan")
        delivered, _ = sim.send("a", "b", "no-broadcast")
        self.assertFalse(delivered)
        self.assertIn("no-broadcast", sim.nodes["a"].outbox)

    def test_broadcast_discovery_is_directional_between_peers_on_same_domain(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-wifi", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")
        sim.allow_broadcast("a", "a-wifi", "b", "b-wifi", True)
        sim.allow_broadcast("b", "b-wifi", "a", "a-wifi", False)

        self.assertTrue(sim.send("a", "b", "broadcast-forward")[0])
        self.assertFalse(sim.send("b", "a", "broadcast-reverse")[0])
        self.assertIn("broadcast-reverse", sim.nodes["b"].outbox)
        self.assertFalse(any(
            event["event"] == "peer.discovered"
            and event["source"] == "b" and event["target"] == "a"
            for event in sim.events))

        # Enabling the reverse discovery direction permits the same queued ID
        # to recover; the already successful forward direction stays isolated.
        sim.allow_broadcast("b", "b-wifi", "a", "a-wifi")
        self.assertEqual(sim.recover_outbox("b", "a"), 1)
        self.assertIn("broadcast-reverse", sim.nodes["b"].acked)
        self.assertNotIn("broadcast-reverse", sim.nodes["b"].outbox)
        sim.assert_invariants()

    def test_hotspot_clients_can_discover_each_other_but_host_cannot_discover_clients(self):
        sim = reference_hotspot_asymmetric_topology()

        self.assertFalse(sim.send("zte", "note8", "hotspot-host-to-client")[0])
        self.assertTrue(sim.send("note8", "zte", "hotspot-client-to-host")[0])
        self.assertTrue(sim.send("r4x", "zte", "hotspot-second-client-to-host")[0])
        self.assertTrue(sim.send("note8", "r4x", "hotspot-client-peer")[0])
        self.assertTrue(sim.send("r4x", "note8", "hotspot-peer-reverse")[0])
        self.assertEqual(sim.nodes["zte"].paths["zte-ap"].path_kind, "hotspot_ap")
        self.assertEqual(
            sim.nodes["note8"].paths["note8-hotspot"].path_kind,
            "hotspot_client")
        self.assertIn("hotspot-host-to-client", sim.nodes["zte"].outbox)
        sim.assert_invariants()

    def test_vpn_affected_wifi_path_is_discoverable_but_cannot_discover_peers(self):
        sim = reference_vpn_asymmetric_topology()

        self.assertFalse(sim.send("zte", "note8", "vpn-zte-to-note8")[0])
        self.assertTrue(sim.send("note8", "zte", "vpn-note8-to-zte")[0])
        self.assertFalse(sim.send("zte", "r4x", "vpn-zte-to-r4x")[0])
        self.assertTrue(sim.send("r4x", "zte", "vpn-r4x-to-zte")[0])
        self.assertTrue(sim.send("note8", "r4x", "vpn-clients-peer")[0])
        self.assertEqual(
            sim.nodes["zte"].paths["zte-sta-vpn"].path_kind,
            "wifi_sta_vpn_active")
        self.assertIn("vpn-zte-to-note8", sim.nodes["zte"].outbox)
        sim.assert_invariants()

    def test_moving_r4x_to_primary_router_isolates_all_cross_router_directions(self):
        sim = reference_three_phone_topology()
        sim.detach_path("r4x", "r4x-router2")
        sim.attach_path("r4x", Path(
            "r4x-router1", "192.168.1.42", "192.168.1.0/24", "router1"))

        self.assertFalse(sim.send("r4x", "zte", "router1-r4x-to-zte")[0])
        self.assertFalse(sim.send("zte", "r4x", "router2-zte-to-r4x")[0])
        self.assertFalse(sim.send("r4x", "note8", "router1-r4x-to-note8")[0])
        self.assertFalse(sim.send("note8", "r4x", "router2-note8-to-r4x")[0])
        self.assertTrue(sim.send("zte", "note8", "router2-zte-note8-still-works")[0])
        self.assertTrue(sim.send("note8", "zte", "router2-note8-zte-still-works")[0])
        sim.assert_invariants()

    def test_asymmetric_unicast_is_not_misreported_as_bidirectional(self):
        sim = reference_three_phone_topology()
        sim.allow_unicast("r4x", "r4x-router2", "zte", "zte-sta", False)
        sent, _ = sim.send("r4x", "zte", "one-way-fail")
        reverse, _ = sim.send("zte", "r4x", "reverse-ok")
        self.assertFalse(sent)
        self.assertTrue(reverse)
        sim.assert_invariants()

    def test_route_targets_exact_path_identity_not_just_ip(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path("a-wifi", "10.0.0.1",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-sta", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path("b-ap", "10.0.0.2",
                                  "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-sta")
        sim.allow_unicast("b", "b-sta", "a", "a-wifi")
        self.assertTrue(sim.send("a", "b", "path-bound")[0])
        route = sim.nodes["a"].routes[("b", "a-wifi")]
        self.assertEqual(route.target_path_id, "b-sta")
        sim.detach_path("b", "b-sta")
        self.assertNotIn(("b", "a-wifi"), sim.nodes["a"].routes)
        sim.assert_invariants()

    def test_r4x_network_switch_retires_only_its_old_path(self):
        sim = reference_three_phone_topology()
        self.assertTrue(sim.send("note8", "zte", "before-switch")[0])
        sim.detach_path("r4x", "r4x-router2")
        sim.attach_path("r4x", Path(
            "r4x-router1", "192.168.1.42", "192.168.1.0/24", "router1"
        ))
        self.assertTrue(sim.send("note8", "zte", "note-zte-still-works")[0])
        self.assertFalse(sim.send("r4x", "zte", "r4x-now-isolated")[0])
        sim.assert_invariants()

    def test_outbox_recovers_after_path_returns_and_is_idempotent(self):
        sim = reference_three_phone_topology()
        sim.allow_unicast("r4x", "r4x-router2", "zte", "zte-sta", False)
        delivered, _ = sim.send("r4x", "zte", "queued-1")
        self.assertFalse(delivered)
        sim.allow_unicast("r4x", "r4x-router2", "zte", "zte-sta", True)
        self.assertEqual(sim.recover_outbox("r4x", "zte"), 1)
        self.assertIn("queued-1", sim.nodes["zte"].durable_messages)
        self.assertIn("queued-1", sim.nodes["r4x"].acked)
        self.assertNotIn("queued-1", sim.nodes["r4x"].outbox)
        self.assertEqual(sim.recover_outbox("r4x", "zte"), 0)
        sim.assert_invariants()

    def test_ack_is_dropped_when_reverse_unicast_acl_is_blocked(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path(
            "a-wifi", "10.0.0.1", "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path(
            "b-wifi", "10.0.0.2", "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")

        dispatched, _ = sim.send("a", "b", "reverse-acl-blocked-ack")

        self.assertTrue(dispatched)
        self.assertIn("reverse-acl-blocked-ack",
                      sim.nodes["b"].durable_messages)
        self.assertIn("reverse-acl-blocked-ack", sim.nodes["a"].outbox)
        self.assertNotIn("reverse-acl-blocked-ack", sim.nodes["a"].acked)
        self.assertTrue(any(
            event["event"] == "ack.dropped_unicast_acl"
            and event["id"] == "reverse-acl-blocked-ack"
            for event in sim.events))
        sim.assert_invariants()

    def test_ack_in_flight_is_dropped_if_reverse_acl_is_withdrawn(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 500
        self.assertTrue(sim.send("note8", "zte", "reverse-acl-revoked")[0])
        self.assertEqual(len(sim.pending_acks), 1)

        # The data route remains available; only the reverse ACK direction
        # is withdrawn before the packet reaches its destination.
        sim.allow_unicast(
            "zte", "zte-sta", "note8", "note8-sta", False)
        sim.advance_time(500)

        self.assertIn("reverse-acl-revoked", sim.nodes["zte"].durable_messages)
        self.assertIn("reverse-acl-revoked", sim.nodes["note8"].outbox)
        self.assertNotIn("reverse-acl-revoked", sim.nodes["note8"].acked)
        self.assertFalse(sim.pending_acks)
        self.assertTrue(any(
            event["event"] == "ack.dropped_unicast_acl"
            and event["id"] == "reverse-acl-revoked"
            for event in sim.events))

        # Reopening the reverse ACL permits an idempotent retry and ACK.
        sim.allow_unicast(
            "zte", "zte-sta", "note8", "note8-sta", True)
        sim.ack_delay_ms = 0
        self.assertEqual(sim.recover_outbox("note8", "zte"), 1)
        self.assertIn("reverse-acl-revoked", sim.nodes["note8"].acked)
        self.assertNotIn("reverse-acl-revoked", sim.nodes["note8"].outbox)
        sim.assert_invariants()

    def test_ack_loss_separates_dispatch_persistence_ack_send_and_ack_receipt(self):
        sim = reference_three_phone_topology()
        sim.dropped_acks.add(("note8", "zte"))
        dispatched, _ = sim.send("note8", "zte", "ack-lost")
        self.assertTrue(dispatched)  # UDP dispatch/delivery happened
        sender = sim.nodes["note8"]
        receiver = sim.nodes["zte"]
        self.assertIn("ack-lost", sender.dispatched)
        self.assertIn("ack-lost", receiver.durable_messages)
        self.assertIn("ack-lost", receiver.ack_sent)
        self.assertNotIn("ack-lost", sender.acked)
        self.assertIn("ack-lost", sender.outbox)
        sim.assert_invariants()

        sim.dropped_acks.remove(("note8", "zte"))
        self.assertEqual(sim.recover_outbox("note8", "zte"), 1)
        self.assertEqual(len(receiver.durable_messages), 1)
        self.assertIn("ack-lost", receiver.duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "ack-lost"]), 1
        )
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.duplicate"
                 and event["id"] == "ack-lost"]), 1
        )
        self.assertIn("ack-lost", sender.acked)
        self.assertNotIn("ack-lost", sender.outbox)
        sim.assert_invariants()

    def test_sender_restart_restores_unacked_outbox_and_recovers(self):
        sim = reference_three_phone_topology()
        sim.dropped_acks.add(("note8", "zte"))
        self.assertTrue(sim.send("note8", "zte", "sender-restart")[0])
        old_sender = sim.nodes["note8"]
        self.assertIn("sender-restart", old_sender.outbox)

        restarted = sim.restart_node("note8")
        self.assertIsNot(restarted, old_sender)
        self.assertIn("sender-restart", restarted.outbox)
        self.assertNotIn("sender-restart", restarted.acked)
        self.assertEqual(restarted.routes, {})  # routes are runtime state

        sim.dropped_acks.remove(("note8", "zte"))
        self.assertEqual(sim.recover_outbox("note8", "zte"), 1)
        self.assertIn("sender-restart", restarted.acked)
        self.assertNotIn("sender-restart", restarted.outbox)
        sim.assert_invariants()

    def test_receiver_restart_preserves_deduplication_before_ack_retry(self):
        sim = reference_three_phone_topology()
        sim.dropped_acks.add(("note8", "zte"))
        self.assertTrue(sim.send("note8", "zte", "receiver-restart")[0])
        old_receiver = sim.nodes["zte"]
        self.assertIn("receiver-restart", old_receiver.durable_messages)

        restarted = sim.restart_node("zte")
        self.assertIsNot(restarted, old_receiver)
        self.assertIn("receiver-restart", restarted.durable_messages)
        self.assertIn("receiver-restart", restarted.ack_sent)
        self.assertEqual(restarted.duplicate_deliveries, set())

        sim.dropped_acks.remove(("note8", "zte"))
        self.assertEqual(sim.recover_outbox("note8", "zte"), 1)
        self.assertIn("receiver-restart", restarted.duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "receiver-restart"]), 1
        )
        self.assertIn("receiver-restart", sim.nodes["note8"].acked)
        sim.assert_invariants()

    def test_delayed_ack_keeps_outbox_until_logical_delivery(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 500
        self.assertTrue(sim.send("note8", "zte", "ack-delayed")[0])
        sender = sim.nodes["note8"]
        self.assertIn("ack-delayed", sender.dispatched)
        self.assertNotIn("ack-delayed", sender.acked)
        self.assertIn("ack-delayed", sender.outbox)
        self.assertEqual(len(sim.pending_acks), 1)

        sim.advance_time(499)
        self.assertIn("ack-delayed", sender.outbox)
        self.assertNotIn("ack-delayed", sender.acked)
        sim.advance_time(1)
        self.assertIn("ack-delayed", sender.acked)
        self.assertNotIn("ack-delayed", sender.outbox)
        self.assertEqual(len(sim.pending_acks), 0)
        sim.assert_invariants()

    def test_multiple_message_acks_deliver_by_due_time_not_enqueue_order(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 500
        self.assertTrue(sim.send("note8", "zte", "ack-slow-first")[0])
        sim.ack_delay_ms = 100
        self.assertTrue(sim.send("note8", "zte", "ack-fast-second")[0])

        sender = sim.nodes["note8"]
        self.assertIn("ack-slow-first", sender.outbox)
        self.assertIn("ack-fast-second", sender.outbox)
        sim.advance_time(500)

        acked_order = [
            event["id"] for event in sim.events
            if event["event"] == "message.acked"
            and event["id"] in ("ack-slow-first", "ack-fast-second")
        ]
        self.assertEqual(acked_order, ["ack-fast-second", "ack-slow-first"])
        self.assertEqual(sender.acked & {
            "ack-slow-first", "ack-fast-second"
        }, {"ack-slow-first", "ack-fast-second"})
        self.assertFalse(sender.outbox & {
            "ack-slow-first", "ack-fast-second"
        })
        self.assertEqual(sim.pending_acks, [])
        sim.assert_invariants()

    def test_receiver_restart_does_not_lose_ack_already_in_flight(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 250
        self.assertTrue(sim.send("note8", "zte", "ack-receiver-restart")[0])
        old_receiver = sim.nodes["zte"]
        self.assertIn("ack-receiver-restart", old_receiver.durable_messages)
        self.assertEqual(len(sim.pending_acks), 1)

        restarted = sim.restart_node("zte")
        self.assertIsNot(old_receiver, restarted)
        self.assertIn("ack-receiver-restart", restarted.durable_messages)
        self.assertIn("ack-receiver-restart", restarted.ack_sent)

        sim.advance_time(250)
        sender = sim.nodes["note8"]
        self.assertIn("ack-receiver-restart", sender.acked)
        self.assertNotIn("ack-receiver-restart", sender.outbox)
        self.assertEqual(sim.pending_acks, [])
        sim.assert_invariants()

    def test_ack_in_flight_survives_sender_restart_and_updates_new_runtime(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 300
        self.assertTrue(sim.send("note8", "zte", "ack-sender-restart")[0])
        old_sender = sim.nodes["note8"]
        restarted = sim.restart_node("note8")
        self.assertIsNot(old_sender, restarted)
        self.assertIn("ack-sender-restart", restarted.outbox)
        self.assertNotIn("ack-sender-restart", restarted.acked)

        sim.advance_time(300)
        self.assertIn("ack-sender-restart", restarted.acked)
        self.assertNotIn("ack-sender-restart", restarted.outbox)
        self.assertTrue(any(event["event"] == "message.acked"
                            and event["id"] == "ack-sender-restart"
                            for event in sim.events))
        sim.assert_invariants()

    def test_duplicate_ack_is_idempotent_and_clears_outbox_once(self):
        sim = reference_three_phone_topology()
        sim.duplicate_acks.add(("note8", "zte"))
        self.assertTrue(sim.send("note8", "zte", "ack-duplicate")[0])
        sender = sim.nodes["note8"]
        self.assertIn("ack-duplicate", sender.acked)
        self.assertNotIn("ack-duplicate", sender.outbox)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.acked"
                 and event["id"] == "ack-duplicate"]), 1
        )
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "ack.duplicate"
                 and event["id"] == "ack-duplicate"]), 1
        )
        sim.assert_invariants()

    def test_in_flight_ack_is_dropped_when_either_endpoint_path_retires(self):
        cases = (
            ("zte", "zte-sta", Path(
                "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2")),
            ("note8", "note8-sta", Path(
                "note8-sta", "192.168.1.71", "192.168.1.0/24", "router2")),
        )
        for retired_peer, retired_path, restored_path in cases:
            with self.subTest(retired_peer=retired_peer):
                sim = reference_three_phone_topology()
                sim.ack_delay_ms = 500
                self.assertTrue(sim.send(
                    "note8", "zte", "ack-path-retirement")[0])
                sender = sim.nodes["note8"]
                self.assertEqual(len(sim.pending_acks), 1)

                sim.detach_path(retired_peer, retired_path)
                self.assertEqual(sim.pending_acks, [])
                sim.advance_time(500)
                self.assertNotIn("ack-path-retirement", sender.acked)
                self.assertIn("ack-path-retirement", sender.outbox)
                self.assertEqual(
                    len([event for event in sim.events
                         if event["event"] == "ack.dropped_path_retired"
                         and event["id"] == "ack-path-retirement"]), 1)

                sim.attach_path(retired_peer, restored_path)
                self.assertEqual(
                    sim.recover_outbox("note8", "zte"), 0)
                self.assertEqual(len(sim.pending_acks), 1)
                sim.advance_time(500)
                self.assertIn("ack-path-retirement", sender.acked)
                self.assertNotIn("ack-path-retirement", sender.outbox)
                sim.assert_invariants()

    def test_path_retirement_drops_only_bound_ack_and_recovery_survives_restarts(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 5_000
        self.assertTrue(sim.send("note8", "zte", "path-bound-ack")[0])
        self.assertTrue(sim.send("note8", "r4x", "unrelated-ack")[0])
        sender = sim.nodes["note8"]
        zte = sim.nodes["zte"]
        r4x = sim.nodes["r4x"]
        self.assertEqual(len(sim.pending_acks), 2)
        self.assertIn("path-bound-ack", zte.durable_messages)
        self.assertIn("unrelated-ack", r4x.durable_messages)

        # Retiring ZTE's exact endpoint drops only the ACK bound to that path.
        sim.detach_path("zte", "zte-sta")
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertEqual(sim.pending_acks[0][3], "unrelated-ack")
        sim.restart_node("note8")
        sim.restart_node("zte")
        sim.advance_time(5_000)

        sender = sim.nodes["note8"]
        self.assertIn("unrelated-ack", sender.acked)
        self.assertNotIn("unrelated-ack", sender.outbox)
        self.assertNotIn("path-bound-ack", sender.acked)
        self.assertIn("path-bound-ack", sender.outbox)
        self.assertEqual(len(sim.nodes["zte"].durable_messages), 1)

        # Restore the endpoint, retry the same message ID, and receive a new ACK.
        sim.attach_path("zte", Path(
            "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2"))
        sim.ack_delay_ms = 500
        self.assertEqual(sim.recover_outbox("note8", "zte"), 0)
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertIn("path-bound-ack", sim.nodes["zte"].duplicate_deliveries)
        sim.advance_time(500)

        self.assertIn("path-bound-ack", sender.acked)
        self.assertNotIn("path-bound-ack", sender.outbox)
        self.assertEqual(len(sim.nodes["zte"].durable_messages), 1)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "path-bound-ack"]), 1)
        sim.assert_invariants()

    def test_dual_broadcast_domains_use_independent_paths_with_directional_acl(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path(
            "a-lan1", "10.1.0.1", "10.1.0.0/24", "lan1"))
        sim.attach_path("a", Path(
            "a-lan2", "10.2.0.1", "10.2.0.0/24", "lan2"))
        sim.attach_path("b", Path(
            "b-lan1", "10.1.0.2", "10.1.0.0/24", "lan1"))
        sim.attach_path("b", Path(
            "b-lan2", "10.2.0.2", "10.2.0.0/24", "lan2"))

        # LAN1 allows A -> B only; LAN2 initially has no reverse ACL either.
        sim.allow_unicast("a", "a-lan1", "b", "b-lan1")
        sim.allow_unicast("a", "a-lan2", "b", "b-lan2")
        self.assertTrue(sim.send("a", "b", "dual-route-primary")[0])
        primary = sim.nodes["a"].routes[("b", "a-lan1")]
        self.assertEqual(primary.target_path_id, "b-lan1")
        # Data dispatch succeeds, but its ACK cannot return until the reverse
        # ACL is explicitly allowed.
        self.assertIn("dual-route-primary", sim.nodes["a"].outbox)
        self.assertTrue(any(
            event["event"] == "ack.dropped_unicast_acl"
            and event["id"] == "dual-route-primary"
            for event in sim.events))

        # Reachability is directional: B cannot infer its reverse route from
        # A -> B success, and discovery on LAN2 cannot cross into LAN1.
        self.assertFalse(sim.send("b", "a", "reverse-acl-blocked")[0])
        self.assertNotIn(("a", "b-lan1"), sim.nodes["b"].routes)

        # Open only the reverse direction on LAN2. B -> A now uses that path.
        sim.allow_unicast("b", "b-lan2", "a", "a-lan2")
        self.assertTrue(sim.send("b", "a", "reverse-via-lan2")[0])
        reverse = sim.nodes["b"].routes[("a", "b-lan2")]
        self.assertEqual(reverse.target_path_id, "a-lan2")

        # Withdraw the cached LAN1 forward ACL. A must retire the unusable
        # route and rediscover via its independent LAN2 path, not reuse LAN1.
        sim.allow_unicast("a", "a-lan1", "b", "b-lan1", False)
        self.assertTrue(sim.send("a", "b", "dual-route-failover")[0])
        fallback = sim.nodes["a"].routes[("b", "a-lan2")]
        self.assertEqual(fallback.target_path_id, "b-lan2")
        self.assertNotIn(("b", "a-lan1"), sim.nodes["a"].routes)
        sim.assert_invariants()

    def test_sta_and_ap_paths_are_isolated_and_independently_recoverable(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("zte", Path(
            "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2"))
        sim.attach_path("zte", Path(
            "zte-ap", "192.168.210.1", "192.168.210.0/24", "zte-hotspot"))
        sim.attach_path("note8", Path(
            "note8-sta", "192.168.1.71", "192.168.1.0/24", "router2"))
        sim.attach_path("r4x", Path(
            "r4x-hotspot", "192.168.210.2", "192.168.210.0/24", "zte-hotspot"))
        sim.allow_unicast("note8", "note8-sta", "zte", "zte-sta")
        sim.allow_unicast("zte", "zte-sta", "note8", "note8-sta")
        sim.allow_unicast("r4x", "r4x-hotspot", "zte", "zte-ap")
        sim.allow_unicast("zte", "zte-ap", "r4x", "r4x-hotspot")

        # STA and AP are distinct broadcast domains and must resolve to
        # different exact path identities on the same physical peer.
        self.assertTrue(sim.send("note8", "zte", "sta-path-message")[0])
        self.assertTrue(sim.send("r4x", "zte", "ap-path-message")[0])
        sta_route = sim.nodes["note8"].routes[("zte", "note8-sta")]
        ap_route = sim.nodes["r4x"].routes[("zte", "r4x-hotspot")]
        self.assertEqual(sta_route.target_path_id, "zte-sta")
        self.assertEqual(ap_route.target_path_id, "zte-ap")

        # Retiring the AP path must not invalidate the independent STA route.
        sim.detach_path("zte", "zte-ap")
        self.assertFalse(sim.send("r4x", "zte", "ap-path-unavailable")[0])
        self.assertTrue(sim.send("note8", "zte", "sta-path-still-live")[0])
        self.assertNotIn(("zte", "r4x-hotspot"), sim.nodes["r4x"].routes)

        # Reattaching the AP identity restores only the AP-side candidate.
        sim.attach_path("zte", Path(
            "zte-ap", "192.168.210.1", "192.168.210.0/24", "zte-hotspot"))
        self.assertTrue(sim.send("r4x", "zte", "ap-path-restored")[0])
        sim.assert_invariants()

    def test_sta_ap_parallel_delivery_isolates_retired_ack_and_recovers_idempotently(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("zte", Path(
            "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2"))
        sim.attach_path("zte", Path(
            "zte-ap", "192.168.210.1", "192.168.210.0/24", "zte-hotspot"))
        sim.attach_path("note8", Path(
            "note8-sta", "192.168.1.71", "192.168.1.0/24", "router2"))
        sim.attach_path("r4x", Path(
            "r4x-hotspot", "192.168.210.2", "192.168.210.0/24", "zte-hotspot"))

        # Explicit bidirectional ACLs on two independent paths to the same peer.
        sim.allow_unicast("note8", "note8-sta", "zte", "zte-sta")
        sim.allow_unicast("zte", "zte-sta", "note8", "note8-sta")
        sim.allow_unicast("r4x", "r4x-hotspot", "zte", "zte-ap")
        sim.allow_unicast("zte", "zte-ap", "r4x", "r4x-hotspot")

        # AP ACK is slower; STA ACK is faster and must remain unaffected.
        # Discovery itself advances logical time by 1,200ms per new route;
        # keep the first ACK deadline beyond the second route's discovery.
        sim.ack_delay_ms = 5_000
        self.assertTrue(sim.send("r4x", "zte", "ap-delayed-message")[0])
        sim.ack_delay_ms = 100
        self.assertTrue(sim.send("note8", "zte", "sta-fast-message")[0])
        self.assertEqual(len(sim.pending_acks), 2)

        sim.detach_path("zte", "zte-ap")
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertEqual(sim.pending_acks[0][3], "sta-fast-message")
        sim.advance_time(100)

        self.assertIn("sta-fast-message", sim.nodes["note8"].acked)
        self.assertNotIn("sta-fast-message", sim.nodes["note8"].outbox)
        self.assertIn("ap-delayed-message", sim.nodes["r4x"].outbox)
        self.assertNotIn("ap-delayed-message", sim.nodes["r4x"].acked)
        self.assertTrue(any(
            event["event"] == "ack.dropped_path_retired"
            and event["id"] == "ap-delayed-message"
            for event in sim.events))

        # The old AP ACK deadline cannot revive the retired packet.
        sim.advance_time(3_700)
        self.assertNotIn("ap-delayed-message", sim.nodes["r4x"].acked)
        self.assertIn("ap-delayed-message", sim.nodes["r4x"].outbox)

        # Restore only AP, retry the same ID, and complete its ACK immediately.
        sim.attach_path("zte", Path(
            "zte-ap", "192.168.210.1", "192.168.210.0/24", "zte-hotspot"))
        sim.ack_delay_ms = 0
        self.assertEqual(sim.recover_outbox("r4x", "zte"), 1)
        self.assertIn("ap-delayed-message", sim.nodes["r4x"].acked)
        self.assertNotIn("ap-delayed-message", sim.nodes["r4x"].outbox)
        self.assertIn(
            "ap-delayed-message", sim.nodes["zte"].duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "ap-delayed-message"]), 1)
        self.assertTrue(sim.nodes["note8"].paths)
        sim.assert_invariants()

    def test_invariant_rejects_ack_without_dispatch(self):
        sim = reference_three_phone_topology()
        sim.nodes["note8"].acked.add("impossible")
        with self.assertRaises(AssertionError):
            sim.assert_invariants()

    def test_invariant_rejects_unacked_dispatch_missing_from_outbox(self):
        sim = reference_three_phone_topology()
        sim.nodes["note8"].dispatched.add("lost-from-outbox")
        with self.assertRaises(AssertionError):
            sim.assert_invariants()

    def test_ap_broadcast_ingress_requires_unique_non_overlapping_subnet(self):
        ap = Path("zte-ap", "192.168.210.67", "192.168.210.0/24", "hotspot")
        sta = Path("zte-sta", "192.168.1.8", "192.168.1.0/24", "router")
        self.assertTrue(has_unique_broadcast_ingress_subnet(ap, [ap, sta]))

    def test_ap_broadcast_ingress_rejects_same_and_overlapping_subnets(self):
        ap = Path("zte-ap", "192.168.1.8", "192.168.1.0/24", "hotspot")
        same = Path("zte-sta", "192.168.1.71", "192.168.1.0/24", "router")
        overlap = Path("wide-sta", "192.168.1.1", "192.168.0.0/16", "router")
        self.assertFalse(has_unique_broadcast_ingress_subnet(ap, [ap, same]))
        self.assertFalse(has_unique_broadcast_ingress_subnet(ap, [ap, overlap]))

    def test_ap_broadcast_ingress_fails_closed_on_invalid_snapshot(self):
        ap = Path("zte-ap", "192.168.210.67", "invalid-cidr", "hotspot")
        sta = Path("zte-sta", "192.168.1.8", "192.168.1.0/24", "router")
        self.assertFalse(has_unique_broadcast_ingress_subnet(ap, [ap, sta]))

    def test_ap_broadcast_ingress_requires_candidate_in_complete_path_set(self):
        ap = Path("zte-ap", "192.168.210.67", "192.168.210.0/24", "hotspot")
        sta = Path("zte-sta", "192.168.1.8", "192.168.1.0/24", "router")
        self.assertFalse(has_unique_broadcast_ingress_subnet(ap, [sta]))


    def test_ack_reordering_path_retirement_and_dual_restart_are_isolated(self):
        sim = reference_three_phone_topology()

        # The first ACK is deliberately slower and bound to ZTE's path.
        sim.ack_delay_ms = 5_000
        self.assertTrue(sim.send(
            "note8", "zte", "ack-slow-retired-path")[0])

        # A later message to another peer receives an earlier ACK.
        sim.ack_delay_ms = 100
        self.assertTrue(sim.send(
            "note8", "r4x", "ack-fast-independent")[0])
        self.assertEqual(len(sim.pending_acks), 2)

        # Retiring ZTE's exact path drops only its delayed ACK.
        sim.detach_path("zte", "zte-sta")
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertEqual(sim.pending_acks[0][3], "ack-fast-independent")

        # Both endpoints of the lost ACK are restarted before the other ACK
        # becomes due. The independent ACK must still complete on schedule.
        sim.restart_node("note8")
        sim.restart_node("zte")
        sender = sim.nodes["note8"]
        sim.advance_time(100)
        self.assertIn("ack-fast-independent", sender.acked)
        self.assertNotIn("ack-fast-independent", sender.outbox)
        self.assertNotIn("ack-slow-retired-path", sender.acked)
        self.assertIn("ack-slow-retired-path", sender.outbox)

        # Passing the old ACK deadline must not resurrect the retired packet.
        sim.advance_time(4_900)
        self.assertNotIn("ack-slow-retired-path", sender.acked)
        self.assertIn("ack-slow-retired-path", sender.outbox)

        # Restore the exact path and retry the same ID. Receiver persistence
        # survives restart, so this is a duplicate delivery, not a second save.
        sim.attach_path("zte", Path(
            "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2"))
        sim.ack_delay_ms = 500
        self.assertEqual(sim.recover_outbox("note8", "zte"), 0)
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertIn(
            "ack-slow-retired-path",
            sim.nodes["zte"].duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "ack-slow-retired-path"]), 1)

        sim.advance_time(500)
        self.assertIn("ack-slow-retired-path", sender.acked)
        self.assertNotIn("ack-slow-retired-path", sender.outbox)
        self.assertEqual(len(sim.pending_acks), 0)
        sim.assert_invariants()


    def test_verified_unicast_route_survives_broadcast_discovery_outage_until_lease_expiry(self):
        sim = ThreeNodeLanSimulator(lease_ms=2_000)
        sim.attach_path("a", Path(
            "a-wifi", "10.0.0.1", "10.0.0.0/24", "lan"))
        sim.attach_path("b", Path(
            "b-wifi", "10.0.0.2", "10.0.0.0/24", "lan"))
        sim.allow_unicast("a", "a-wifi", "b", "b-wifi")
        sim.allow_unicast("b", "b-wifi", "a", "a-wifi")

        self.assertTrue(sim.send("a", "b", "before-discovery-outage")[0])
        route = sim.nodes["a"].routes[("b", "a-wifi")]
        discovered_before = len([
            event for event in sim.events
            if event["event"] == "peer.discovered"
        ])

        # Discovery is now unavailable, but the already verified unicast
        # route remains independently usable while its lease is valid.
        sim.block_broadcast("lan", "lan")
        self.assertTrue(sim.send("a", "b", "cached-route-during-outage")[0])
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]),
            discovered_before)
        self.assertIn(("b", "a-wifi"), sim.nodes["a"].routes)

        # Once the lease expires, the same broadcast outage prevents renewal.
        sim.advance_time(route.expires_at_ms - sim.now_ms)
        self.assertFalse(sim.send("a", "b", "expired-route-during-outage")[0])
        self.assertIn("expired-route-during-outage", sim.nodes["a"].outbox)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]),
            discovered_before)
        sim.assert_invariants()

    def test_same_peer_parallel_messages_isolate_path_retirement_and_recover_one_id(self):
        sim = ThreeNodeLanSimulator()
        sim.attach_path("a", Path(
            "a-lan1", "10.1.0.1", "10.1.0.0/24", "lan1"))
        sim.attach_path("a", Path(
            "a-lan2", "10.2.0.1", "10.2.0.0/24", "lan2"))
        sim.attach_path("b", Path(
            "b-lan1", "10.1.0.2", "10.1.0.0/24", "lan1"))
        sim.attach_path("b", Path(
            "b-lan2", "10.2.0.2", "10.2.0.0/24", "lan2"))
        for source_path, target_path in (
                ("a-lan1", "b-lan1"), ("a-lan2", "b-lan2")):
            sim.allow_unicast("a", source_path, "b", target_path)
            sim.allow_unicast("b", target_path, "a", source_path)

        # First message is dispatched on LAN1 and leaves its ACK in flight.
        sim.ack_delay_ms = 5_000
        self.assertTrue(sim.send("a", "b", "same-peer-lan1")[0])
        first_route = sim.nodes["a"].routes[("b", "a-lan1")]
        self.assertEqual(first_route.target_path_id, "b-lan1")

        # Withdraw only LAN1 forward reachability. The next message must
        # discover and use LAN2 while the first LAN1 ACK remains in flight.
        sim.allow_unicast("a", "a-lan1", "b", "b-lan1", False)
        self.assertTrue(sim.send("a", "b", "same-peer-lan2")[0])
        second_route = sim.nodes["a"].routes[("b", "a-lan2")]
        self.assertEqual(second_route.target_path_id, "b-lan2")
        self.assertEqual(len(sim.pending_acks), 2)

        # Retiring B's LAN1 path drops only the first message's ACK.
        sim.detach_path("b", "b-lan1")
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertEqual(sim.pending_acks[0][3], "same-peer-lan2")
        sim.advance_time(5_000)
        self.assertIn("same-peer-lan2", sim.nodes["a"].acked)
        self.assertNotIn("same-peer-lan2", sim.nodes["a"].outbox)
        self.assertIn("same-peer-lan1", sim.nodes["a"].outbox)
        self.assertNotIn("same-peer-lan1", sim.nodes["a"].acked)

        # Restore LAN1 and retry only the unacknowledged message ID.
        sim.attach_path("b", Path(
            "b-lan1", "10.1.0.2", "10.1.0.0/24", "lan1"))
        sim.allow_unicast("a", "a-lan1", "b", "b-lan1", True)
        sim.ack_delay_ms = 0
        self.assertEqual(sim.recover_outbox("a", "b"), 1)
        self.assertIn("same-peer-lan1", sim.nodes["a"].acked)
        self.assertNotIn("same-peer-lan1", sim.nodes["a"].outbox)
        self.assertIn("same-peer-lan1", sim.nodes["b"].duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "same-peer-lan1"]), 1)
        sim.assert_invariants()


    def test_multiple_verified_paths_prefer_newest_and_fallback_without_rediscovery(self):
        sim = ThreeNodeLanSimulator()
        for peer, path_id, ip, subnet, domain in (
                ("a", "a-lan1", "10.1.0.1", "10.1.0.0/24", "lan1"),
                ("a", "a-lan2", "10.2.0.1", "10.2.0.0/24", "lan2"),
                ("b", "b-lan1", "10.1.0.2", "10.1.0.0/24", "lan1"),
                ("b", "b-lan2", "10.2.0.2", "10.2.0.0/24", "lan2")):
            sim.attach_path(peer, Path(path_id, ip, subnet, domain))
        for source_path, target_path in (
                ("a-lan1", "b-lan1"), ("a-lan2", "b-lan2")):
            sim.allow_unicast("a", source_path, "b", target_path)
            sim.allow_unicast("b", target_path, "a", source_path)

        # Verify both paths while both ACLs are open. This deliberately seeds
        # two live cache candidates without first invalidating either one.
        lan1 = sim._discover("a", "b", sim.nodes["b"].paths["b-lan1"])
        lan2 = sim._discover("a", "b", sim.nodes["b"].paths["b-lan2"])
        self.assertIsNotNone(lan1)
        self.assertIsNotNone(lan2)
        self.assertGreater(lan2.verified_at_ms, lan1.verified_at_ms)

        # Both candidates are valid; newest verification wins without discovery.
        discovered_before = len([
            event for event in sim.events if event["event"] == "peer.discovered"])
        self.assertTrue(sim.send("a", "b", "prefer-newest-lan2")[0])
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]), discovered_before)

        # If preferred LAN2 fails, evict it and reuse still-valid cached LAN1.
        sim.allow_unicast("a", "a-lan2", "b", "b-lan2", False)
        self.assertTrue(sim.send("a", "b", "fallback-lan1")[0])
        self.assertNotIn(("b", "a-lan2"), sim.nodes["a"].routes)
        self.assertIn(("b", "a-lan1"), sim.nodes["a"].routes)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]), discovered_before)
        sim.assert_invariants()


    def test_multiple_path_leases_expire_independently_and_rediscover_after_all_expire(self):
        sim = ThreeNodeLanSimulator(lease_ms=3_000)
        for peer, path_id, ip, subnet, domain in (
                ("a", "a-lan1", "10.1.0.1", "10.1.0.0/24", "lan1"),
                ("a", "a-lan2", "10.2.0.1", "10.2.0.0/24", "lan2"),
                ("b", "b-lan1", "10.1.0.2", "10.1.0.0/24", "lan1"),
                ("b", "b-lan2", "10.2.0.2", "10.2.0.0/24", "lan2")):
            sim.attach_path(peer, Path(path_id, ip, subnet, domain))
        for source_path, target_path in (
                ("a-lan1", "b-lan1"), ("a-lan2", "b-lan2")):
            sim.allow_unicast("a", source_path, "b", target_path)
            sim.allow_unicast("b", target_path, "a", source_path)

        # Seed LAN1 first, then LAN2 500ms later. Their lease deadlines differ.
        lan1 = sim._discover("a", "b", sim.nodes["b"].paths["b-lan1"])
        self.assertIsNotNone(lan1)
        sim.advance_time(500)
        lan2 = sim._discover("a", "b", sim.nodes["b"].paths["b-lan2"])
        self.assertIsNotNone(lan2)
        self.assertLess(lan1.expires_at_ms, lan2.expires_at_ms)
        discovered_before = len([
            event for event in sim.events if event["event"] == "peer.discovered"])

        # At LAN1's exact expiry, LAN2 remains a valid candidate and must be
        # reused without broadcasting or refreshing the expired LAN1 lease.
        sim.advance_time(lan1.expires_at_ms - sim.now_ms)
        self.assertTrue(sim.send("a", "b", "use-only-live-lease")[0])
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]), discovered_before)
        self.assertEqual(
            sim.nodes["a"].routes[("b", "a-lan2")].expires_at_ms,
            lan2.expires_at_ms)

        # Once LAN2 also expires, an outage prevents both stale candidates
        # from being reused. Restoring broadcast permits a fresh discovery.
        sim.advance_time(lan2.expires_at_ms - sim.now_ms)
        sim.block_broadcast("lan1", "lan1")
        sim.block_broadcast("lan2", "lan2")
        self.assertFalse(sim.send("a", "b", "rediscover-after-all-expire")[0])
        self.assertIn("rediscover-after-all-expire", sim.nodes["a"].outbox)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]), discovered_before)

        sim.block_broadcast("lan1", "lan1", False)
        sim.block_broadcast("lan2", "lan2", False)
        self.assertTrue(sim.send("a", "b", "rediscover-after-all-expire")[0])
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "peer.discovered"]), discovered_before + 1)
        refreshed = sim.nodes["a"].routes[("b", "a-lan1")]
        self.assertGreater(refreshed.expires_at_ms, lan2.expires_at_ms)
        self.assertIn("rediscover-after-all-expire", sim.nodes["a"].acked)
        self.assertNotIn("rediscover-after-all-expire", sim.nodes["a"].outbox)
        sim.assert_invariants()


    def test_restored_path_gets_fresh_route_and_outcompetes_older_cached_path(self):
        sim = ThreeNodeLanSimulator(lease_ms=10_000)
        for peer, path_id, ip, subnet, domain in (
                ("a", "a-lan1", "10.1.0.1", "10.1.0.0/24", "lan1"),
                ("a", "a-lan2", "10.2.0.1", "10.2.0.0/24", "lan2"),
                ("b", "b-lan1", "10.1.0.2", "10.1.0.0/24", "lan1"),
                ("b", "b-lan2", "10.2.0.2", "10.2.0.0/24", "lan2")):
            sim.attach_path(peer, Path(path_id, ip, subnet, domain))
        for source_path, target_path in (
                ("a-lan1", "b-lan1"), ("a-lan2", "b-lan2")):
            sim.allow_unicast("a", source_path, "b", target_path)
            sim.allow_unicast("b", target_path, "a", source_path)

        # Establish the older LAN1 route first. LAN2 is added to the verified
        # candidate set later, while the old route remains valid.
        self.assertTrue(sim.send("a", "b", "seed-old-route")[0])
        old_route = sim.nodes["a"].routes[("b", "a-lan1")]
        sim.advance_time(500)
        new_route = sim._discover("a", "b", sim.nodes["b"].paths["b-lan2"])
        self.assertIsNotNone(new_route)
        self.assertGreater(new_route.verified_at_ms, old_route.verified_at_ms)

        before = sim.now_ms
        self.assertTrue(sim.send("a", "b", "newer-route-wins")[0])
        self.assertEqual(sim.now_ms - before, sim.reuse_cost_ms)
        self.assertIn(("b", "a-lan1"), sim.nodes["a"].routes)
        self.assertIn(("b", "a-lan2"), sim.nodes["a"].routes)

        # Retiring LAN2 removes only that exact cached candidate. LAN1 remains
        # usable without discovery while the restored LAN2 endpoint is absent.
        sim.detach_path("b", "b-lan2")
        self.assertNotIn(("b", "a-lan2"), sim.nodes["a"].routes)
        before = sim.now_ms
        self.assertTrue(sim.send("a", "b", "older-route-fallback")[0])
        self.assertEqual(sim.now_ms - before, sim.reuse_cost_ms)

        # Reattach the same path identity with a changed endpoint snapshot.
        # The old route must not silently revive; a fresh discovery creates a
        # new lease, which then outranks the still-valid older LAN1 route.
        sim.attach_path("b", Path(
            "b-lan2", "10.2.0.22", "10.2.0.0/24", "lan2"))
        restored = sim._discover("a", "b", sim.nodes["b"].paths["b-lan2"])
        self.assertIsNotNone(restored)
        self.assertEqual(restored.endpoint_ip, "10.2.0.22")
        self.assertGreater(restored.verified_at_ms, old_route.verified_at_ms)
        before = sim.now_ms
        self.assertTrue(sim.send("a", "b", "restored-route-wins")[0])
        self.assertEqual(sim.now_ms - before, sim.reuse_cost_ms)
        self.assertEqual(
            sim.nodes["a"].routes[("b", "a-lan2")].endpoint_ip,
            "10.2.0.22")
        sim.assert_invariants()


    def test_hotspot_topology_recovers_original_message_after_ack_loss_and_reverse_visibility_returns(self):
        sim = reference_hotspot_asymmetric_topology()
        sim.dropped_acks.add(("note8", "zte"))

        self.assertTrue(sim.send("note8", "zte", "hotspot-ack-loss")[0])
        sender = sim.nodes["note8"]
        receiver = sim.nodes["zte"]
        self.assertIn("hotspot-ack-loss", sender.outbox)
        self.assertIn("hotspot-ack-loss", receiver.durable_messages)
        self.assertNotIn("hotspot-ack-loss", sender.acked)

        sim.dropped_acks.remove(("note8", "zte"))
        self.assertEqual(sim.recover_outbox("note8", "zte"), 1)
        self.assertIn("hotspot-ack-loss", sender.acked)
        self.assertIn("hotspot-ack-loss", receiver.duplicate_deliveries)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "hotspot-ack-loss"]), 1)

        # The reverse host-to-client discovery direction is initially blocked.
        self.assertFalse(sim.send("zte", "note8", "hotspot-reverse-queued")[0])
        sim.allow_broadcast("zte", "zte-ap", "note8", "note8-hotspot", True)
        self.assertEqual(sim.recover_outbox("zte", "note8"), 1)
        self.assertIn("hotspot-reverse-queued", sim.nodes["zte"].acked)
        self.assertFalse(sender.outbox)
        sim.assert_invariants()

    def test_vpn_topology_recovers_queued_message_when_discovery_filter_is_removed(self):
        sim = reference_vpn_asymmetric_topology()

        self.assertFalse(sim.send("zte", "note8", "vpn-message-queued")[0])
        self.assertIn("vpn-message-queued", sim.nodes["zte"].outbox)
        sim.allow_broadcast(
            "zte", "zte-sta-vpn", "note8", "note8-sta", True)
        self.assertEqual(sim.recover_outbox("zte", "note8"), 1)
        self.assertIn("vpn-message-queued", sim.nodes["zte"].acked)
        self.assertIn("vpn-message-queued", sim.nodes["note8"].durable_messages)
        sim.assert_invariants()

    def test_router_move_preserves_outbox_and_recovers_same_message_id_on_return(self):
        sim = reference_three_phone_topology()
        sim.detach_path("r4x", "r4x-router2")
        sim.attach_path("r4x", Path(
            "r4x-router1", "192.168.1.42", "192.168.1.0/24", "router1"))

        self.assertFalse(sim.send("note8", "r4x", "router-move-pending")[0])
        self.assertIn("router-move-pending", sim.nodes["note8"].outbox)

        sim.detach_path("r4x", "r4x-router1")
        sim.attach_path("r4x", Path(
            "r4x-router2", "192.168.1.42", "192.168.1.0/24", "router2"))
        self.assertEqual(sim.recover_outbox("note8", "r4x"), 1)
        self.assertIn("router-move-pending", sim.nodes["note8"].acked)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "router-move-pending"]), 1)
        sim.assert_invariants()

    def test_multi_message_outbox_recovers_selectively_after_peer_path_outage(self):
        sim = reference_three_phone_topology()
        sim.ack_delay_ms = 10_000

        # Two independent messages target ZTE; a third targets R4X. All three
        # are durably delivered and have ACKs in flight on distinct paths.
        self.assertTrue(sim.send("note8", "zte", "outage-zte-1")[0])
        self.assertTrue(sim.send("note8", "zte", "outage-zte-2")[0])
        self.assertTrue(sim.send("note8", "r4x", "outage-r4x-1")[0])
        sender = sim.nodes["note8"]
        self.assertEqual(sender.outbox, {
            "outage-zte-1", "outage-zte-2", "outage-r4x-1"})
        self.assertEqual(len(sim.pending_acks), 3)
        self.assertEqual(len(sim.nodes["zte"].durable_messages), 2)
        self.assertEqual(len(sim.nodes["r4x"].durable_messages), 1)

        # ZTE's STA path disappears. Only the two ACKs bound to that exact
        # endpoint are dropped; the unrelated R4X ACK remains in flight.
        sim.detach_path("zte", "zte-sta")
        self.assertEqual(len(sim.pending_acks), 1)
        self.assertEqual(sim.pending_acks[0][3], "outage-r4x-1")
        self.assertIn("outage-zte-1", sender.outbox)
        self.assertIn("outage-zte-2", sender.outbox)
        self.assertIn("outage-r4x-1", sender.outbox)
        sim.assert_invariants()

        # The unaffected recipient completes independently during the outage.
        sim.advance_time(10_000)
        self.assertIn("outage-r4x-1", sender.acked)
        self.assertNotIn("outage-r4x-1", sender.outbox)
        self.assertNotIn("outage-zte-1", sender.acked)
        self.assertNotIn("outage-zte-2", sender.acked)
        self.assertEqual(len(sim.nodes["zte"].durable_messages), 2)

        # Restore ZTE with the same path identity and recover only its pending
        # messages. The receiver deduplicates both retransmissions and ACKs
        # each original message ID; the unrelated R4X delivery is not repeated.
        sim.attach_path("zte", Path(
            "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2"))
        sim.ack_delay_ms = 0
        self.assertEqual(sim.recover_outbox("note8", "zte"), 2)
        self.assertEqual(sim.recover_outbox("note8", "zte"), 0)
        for message_id in ("outage-zte-1", "outage-zte-2", "outage-r4x-1"):
            self.assertIn(message_id, sender.acked)
            self.assertNotIn(message_id, sender.outbox)
        for message_id in ("outage-zte-1", "outage-zte-2"):
            self.assertIn(message_id, sim.nodes["zte"].duplicate_deliveries)
            self.assertEqual(
                len([event for event in sim.events
                     if event["event"] == "message.persisted"
                     and event["id"] == message_id]), 1)
        self.assertEqual(
            len([event for event in sim.events
                 if event["event"] == "message.persisted"
                 and event["id"] == "outage-r4x-1"]), 1)
        self.assertEqual(len(sim.nodes["zte"].durable_messages), 2)
        self.assertEqual(len(sim.nodes["r4x"].durable_messages), 1)
        self.assertFalse(sim.pending_acks)
        sim.assert_invariants()


if __name__ == "__main__":
    unittest.main()
