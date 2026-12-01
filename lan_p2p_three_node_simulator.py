"""Deterministic three-node LAN P2P reference simulator.

The model keeps broadcast discovery, directed unicast reachability, path identity,
durable receiver persistence, ACK transmission, and sender ACK receipt separate.
It is a scenario oracle, not an Android or physical-router emulator.
"""
from __future__ import annotations

from dataclasses import dataclass, field
import ipaddress
from typing import Dict, Iterable, List, Optional, Set, Tuple


@dataclass(frozen=True)
class Path:
    identity: str
    ip: str
    subnet: str
    broadcast_domain: str
    broadcast_enabled: bool = True
    path_kind: str = "wifi_sta"


def has_unique_broadcast_ingress_subnet(
        candidate: Path, other_paths: Iterable[Path]) -> bool:
    """Fail closed unless an unrepresented AP subnet is uniquely attributable."""
    if candidate is None or not candidate.broadcast_enabled:
        return False
    try:
        candidate_network = ipaddress.ip_network(candidate.subnet, strict=False)
        if ipaddress.ip_address(candidate.ip) not in candidate_network:
            return False
    except (ValueError, TypeError):
        return False
    found_candidate = False
    for other in other_paths:
        if other is None:
            return False
        if other.identity == candidate.identity:
            if found_candidate or other != candidate:
                return False
            found_candidate = True
            continue
        try:
            other_network = ipaddress.ip_network(other.subnet, strict=False)
            if ipaddress.ip_address(other.ip) not in other_network:
                return False
        except (ValueError, TypeError):
            return False
        if candidate_network.overlaps(other_network):
            return False
    return found_candidate


@dataclass
class Route:
    peer_id: str
    path_id: str
    target_path_id: str
    endpoint_ip: str
    verified_at_ms: int
    expires_at_ms: int


@dataclass
class Node:
    peer_id: str
    paths: Dict[str, Path] = field(default_factory=dict)
    routes: Dict[Tuple[str, str], Route] = field(default_factory=dict)
    durable_messages: Set[str] = field(default_factory=set)
    duplicate_deliveries: Set[str] = field(default_factory=set)
    ack_sent: Set[str] = field(default_factory=set)
    dispatched: Set[str] = field(default_factory=set)
    outbox: Set[str] = field(default_factory=set)
    acked: Set[str] = field(default_factory=set)
    # Message delivery is per fixed recipient; aggregate sets above remain compatibility views.
    outbox_targets: Set[Tuple[str, str]] = field(default_factory=set)
    acked_targets: Set[Tuple[str, str]] = field(default_factory=set)
    dispatched_targets: Set[Tuple[str, str]] = field(default_factory=set)
    fixed_recipients: Dict[str, Set[str]] = field(default_factory=dict)
    recipient_discovery_deadlines: Dict[str, int] = field(default_factory=dict)
    outgoing_fragment_counts: Dict[Tuple[str, str], int] = field(default_factory=dict)
    fragment_ack_bitmaps: Dict[Tuple[str, str], Set[int]] = field(default_factory=dict)
    incoming_fragment_counts: Dict[Tuple[str, str], int] = field(default_factory=dict)
    incoming_fragments: Dict[Tuple[str, str], Set[int]] = field(default_factory=dict)


class ThreeNodeLanSimulator:
    """Logical-time simulator with independently controlled directed links."""

    def __init__(self, lease_ms: int = 120_000) -> None:
        if lease_ms <= 0:
            raise ValueError("lease_ms must be positive")
        self.now_ms = 0
        self.lease_ms = lease_ms
        self.nodes: Dict[str, Node] = {}
        # Explicit simulator persistence is separate from Node runtime objects.
        self.persistence: Dict[str, Dict[str, object]] = {}
        # No implicit unicast reachability: each directed path pair is explicit.
        self.unicast: Dict[Tuple[str, str, str, str], bool] = {}
        # Broadcast reachability is directional and independent from unicast.
        self.broadcast_blocked: Set[Tuple[str, str]] = set()
        # Optional directed broadcast ACL keyed by source/target peer and exact path IDs.
        # Missing entries retain the legacy same-broadcast-domain behavior.
        self.broadcast_reachability: Dict[Tuple[str, str, str, str], bool] = {}
        self.dropped_acks: Set[Tuple[str, str]] = set()
        self.duplicate_acks: Set[Tuple[str, str]] = set()
        self.ack_delay_ms = 0
        # ACK packets already sent but not yet received are network state,
        # independent from either endpoint's runtime object. ACK delivery must
        # still pass the directed reverse-unicast ACL at arrival time.
        self.pending_acks: List[Tuple[int, str, str, str, str, str]] = []
        self.discovery_cost_ms = 1_200
        self.reuse_cost_ms = 80
        # Deterministic logical operation counts, not device CPU/RSS/network measurements.
        self.metrics: Dict[str, int] = {
            "route_candidates_examined": 0,
            "discovery_path_candidates_examined": 0,
            "broadcast_candidate_checks": 0,
            "broadcast_probes": 0,
            "unicast_checks": 0,
            "route_reuse_hits": 0,
            "data_dispatches": 0,
            "ack_packets_queued": 0,
            "ack_packets_delivered": 0,
            "ack_packets_dropped": 0,
            "outbox_recovery_attempts": 0,
            "fragment_dispatches": 0,
            "fragment_retransmissions": 0,
            "fragment_ack_packets_sent": 0,
            "fragment_ack_packets_delivered": 0,
            "fragment_ack_packets_dropped": 0,
            "fragment_reassemblies": 0,
            "fragment_completion_probes": 0,
            "fragment_final_acks_sent": 0,
            "fragment_final_acks_delivered": 0,
            "fragment_final_acks_dropped": 0,
        }
        self.dropped_fragments: Set[Tuple[str, str, str, int]] = set()
        self.dropped_fragment_acks: Set[Tuple[str, str, str, int]] = set()
        self.dropped_fragment_final_acks: Set[Tuple[str, str, str]] = set()
        self.events: List[dict] = []

    def _load_persistent_state(self, node: Node) -> None:
        state = self.persistence.setdefault(node.peer_id, {
            "durable_messages": set(),
            "ack_sent": set(),
            "dispatched": set(),
            "outbox": set(),
            "acked": set(),
            "outbox_targets": set(),
            "acked_targets": set(),
            "dispatched_targets": set(),
            "fixed_recipients": {},
            "recipient_discovery_deadlines": {},
            "outgoing_fragment_counts": {},
            "fragment_ack_bitmaps": {},
            "incoming_fragment_counts": {},
            "incoming_fragments": {},
        })
        node.durable_messages = state["durable_messages"]
        node.ack_sent = state["ack_sent"]
        node.dispatched = state["dispatched"]
        node.outbox = state["outbox"]
        node.acked = state["acked"]
        node.outbox_targets = state["outbox_targets"]
        node.acked_targets = state["acked_targets"]
        node.dispatched_targets = state["dispatched_targets"]
        node.fixed_recipients = state["fixed_recipients"]
        node.recipient_discovery_deadlines = state["recipient_discovery_deadlines"]
        node.outgoing_fragment_counts = state["outgoing_fragment_counts"]
        node.fragment_ack_bitmaps = state["fragment_ack_bitmaps"]
        node.incoming_fragment_counts = state["incoming_fragment_counts"]
        node.incoming_fragments = state["incoming_fragments"]

    def add_node(self, peer_id: str) -> Node:
        if not peer_id:
            raise ValueError("peer_id must not be empty")
        node = self.nodes.get(peer_id)
        if node is None:
            node = Node(peer_id)
            self._load_persistent_state(node)
            self.nodes[peer_id] = node
        return node

    def restart_node(self, peer_id: str) -> Node:
        """Replace runtime state while reloading durable ledgers.

        Paths represent the external network snapshot and remain attached;
        verified routes and duplicate-delivery diagnostics are runtime state.
        """
        old = self.nodes[peer_id]
        restarted = Node(peer_id, paths=dict(old.paths))
        self._load_persistent_state(restarted)
        self.nodes[peer_id] = restarted
        self.events.append({"at": self.now_ms, "event": "node.restart",
                            "peer": peer_id})
        return restarted

    def attach_path(self, peer_id: str, path: Path) -> None:
        if not path.identity or not path.ip or not path.subnet or not path.broadcast_domain:
            raise ValueError("path identity, IP, subnet and broadcast domain are required")
        self.add_node(peer_id).paths[path.identity] = path
        self.events.append({"at": self.now_ms, "event": "path.add",
                            "peer": peer_id, "path": path.identity,
                            "path_kind": path.path_kind})

    def detach_path(self, peer_id: str, path_id: str) -> None:
        node = self.nodes[peer_id]
        node.paths.pop(path_id, None)
        # Retire routes using this path locally and routes targeting this exact
        # path identity on every remote node (IP equality is not path identity).
        for owner in self.nodes.values():
            for key, route in list(owner.routes.items()):
                if ((owner.peer_id == peer_id and route.path_id == path_id)
                        or (route.peer_id == peer_id
                            and route.target_path_id == path_id)):
                    owner.routes.pop(key, None)
        # An ACK is an ordinary in-flight datagram bound to the exact
        # endpoint paths used by the original message route. Retiring either
        # endpoint path drops that packet rather than letting it cross a
        # network transition it was never bound to.
        remaining_acks = []
        for packet in self.pending_acks:
            (due_at, ack_source, ack_target, message_id,
             ack_source_path_id, ack_target_path_id) = packet
            source_path_retired = (
                ack_source == peer_id and ack_source_path_id == path_id)
            target_path_retired = (
                ack_target == peer_id and ack_target_path_id == path_id)
            if source_path_retired or target_path_retired:
                self.metrics["ack_packets_dropped"] += 1
                self.events.append({
                    "at": self.now_ms,
                    "event": "ack.dropped_path_retired",
                    "source": ack_source,
                    "target": ack_target,
                    "id": message_id,
                    "retired_peer": peer_id,
                    "retired_path": path_id,
                })
            else:
                remaining_acks.append(packet)
        self.pending_acks = remaining_acks
        self.events.append({"at": self.now_ms, "event": "path.remove",
                            "peer": peer_id, "path": path_id})

    def allow_unicast(self, source: str, source_path: str,
                      target: str, target_path: str, allowed: bool = True) -> None:
        self.unicast[(source, source_path, target, target_path)] = allowed

    def advance_time(self, delta_ms: int) -> None:
        """Advance deterministic logical time without sleeping."""
        if delta_ms < 0:
            raise ValueError("delta_ms must not be negative")
        self.now_ms += delta_ms
        self.events.append({"at": self.now_ms, "event": "clock.advance",
                            "delta_ms": delta_ms})
        self._deliver_due_acks()

    def block_broadcast(self, source_domain: str, target_domain: str,
                        blocked: bool = True) -> None:
        pair = (source_domain, target_domain)
        if blocked:
            self.broadcast_blocked.add(pair)
        else:
            self.broadcast_blocked.discard(pair)

    def allow_broadcast(self, source: str, source_path: str,
                        target: str, target_path: str,
                        allowed: bool = True) -> None:
        """Set directional broadcast visibility for one exact peer/path pair."""
        self.broadcast_reachability[
            (source, source_path, target, target_path)
        ] = allowed

    def _can_unicast(self, source: str, source_path: str,
                     target: str, target_path: str) -> bool:
        self.metrics["unicast_checks"] += 1
        return self.unicast.get((source, source_path, target, target_path), False)

    def _can_discover(self, source: str, source_path: Path,
                      target: str, target_path: Path) -> bool:
        self.metrics["broadcast_candidate_checks"] += 1
        if not (source_path.broadcast_enabled and target_path.broadcast_enabled
                and source_path.broadcast_domain == target_path.broadcast_domain):
            return False
        key = (source, source_path.identity, target, target_path.identity)
        if key in self.broadcast_reachability:
            return self.broadcast_reachability[key]
        return ((source_path.broadcast_domain, target_path.broadcast_domain)
                not in self.broadcast_blocked)

    def _discover(self, source: str, target: str,
                  target_path: Path) -> Optional[Route]:
        source_node = self.nodes[source]
        for source_path in source_node.paths.values():
            self.metrics["discovery_path_candidates_examined"] += 1
            if not self._can_discover(source, source_path, target, target_path):
                continue
            self.metrics["broadcast_probes"] += 1
            self.now_ms += self.discovery_cost_ms
            self.events.append({"at": self.now_ms, "event": "peer.discovered",
                                "source": source, "target": target,
                                "source_path": source_path.identity,
                                "target_path": target_path.identity,
                                "source_path_kind": source_path.path_kind,
                                "target_path_kind": target_path.path_kind})
            if not self._can_unicast(source, source_path.identity,
                                     target, target_path.identity):
                continue
            route = Route(target, source_path.identity, target_path.identity,
                          target_path.ip, self.now_ms, self.now_ms + self.lease_ms)
            source_node.routes[(target, source_path.identity)] = route
            self.events.append({"at": self.now_ms, "event": "route.verified",
                                "source": source, "target": target,
                                "path": source_path.identity,
                                "target_path": target_path.identity})
            return route
        return None

    def freeze_message_recipients(self, source: str, message_id: str,
                                  recipients: Iterable[str]) -> bool:
        """Freeze the fixed recipient set before the first send attempt."""
        if not message_id:
            raise ValueError("message_id must not be empty")
        target_set = set(recipients)
        if not target_set or source in target_set:
            raise ValueError("recipient set must be non-empty and exclude the sender")
        if any(target not in self.nodes for target in target_set):
            raise ValueError("all fixed recipients must already exist")
        sender = self.nodes[source]
        existing = sender.fixed_recipients.get(message_id)
        if existing is not None:
            return existing == target_set
        if message_id in sender.dispatched or message_id in sender.outbox:
            return False
        sender.fixed_recipients[message_id] = target_set
        self.events.append({"at": self.now_ms, "event": "message.recipients_frozen",
                            "source": source, "id": message_id,
                            "recipients": sorted(target_set)})
        return True

    def begin_recipient_discovery_window(self, source: str, message_id: str,
                                         duration_ms: int) -> bool:
        """Open the bounded first-discovery window after the first broadcast dispatch."""
        if not message_id or duration_ms <= 0:
            raise ValueError("message_id and positive duration_ms are required")
        sender = self.nodes[source]
        existing = sender.fixed_recipients.get(message_id)
        if existing is not None:
            return (not existing and message_id in sender.recipient_discovery_deadlines
                    and self.now_ms < sender.recipient_discovery_deadlines[message_id])
        if message_id in sender.outbox or message_id in sender.dispatched:
            return False
        deadline = self.now_ms + duration_ms
        sender.fixed_recipients[message_id] = set()
        sender.recipient_discovery_deadlines[message_id] = deadline
        self.events.append({"at": self.now_ms, "event": "message.discovery_window_started",
                            "source": source, "id": message_id, "deadline": deadline})
        return True

    def admit_discovered_recipient(self, source: str, message_id: str,
                                   target: str) -> bool:
        """Join a verified peer only while this message's first-discovery window is open."""
        if not message_id or source == target or target not in self.nodes:
            return False
        sender = self.nodes[source]
        recipients = sender.fixed_recipients.get(message_id)
        deadline = sender.recipient_discovery_deadlines.get(message_id)
        if recipients is None or deadline is None:
            return False
        if target in recipients:
            return True
        if self.now_ms >= deadline:
            self.events.append({"at": self.now_ms, "event": "message.late_recipient_rejected",
                                "source": source, "target": target, "id": message_id})
            return False
        recipients.add(target)
        self.events.append({"at": self.now_ms, "event": "message.recipient_admitted",
                            "source": source, "target": target, "id": message_id})
        return True

    def _is_fixed_recipient(self, source: str, target: str,
                            message_id: str) -> bool:
        sender = self.nodes[source]
        recipients = sender.fixed_recipients.get(message_id)
        if recipients is None:
            # Backward-compatible single-target API: the first send attempt freezes one peer.
            recipients = {target}
            sender.fixed_recipients[message_id] = recipients
            self.events.append({"at": self.now_ms, "event": "message.recipients_frozen",
                                "source": source, "id": message_id,
                                "recipients": [target], "implicit": True})
        if target in recipients:
            return True
        self.events.append({"at": self.now_ms, "event": "message.late_recipient_rejected",
                            "source": source, "target": target, "id": message_id})
        return False

    @staticmethod
    def _refresh_message_aggregates(node: Node, message_id: str) -> None:
        if any(mid == message_id for _, mid in node.outbox_targets):
            node.outbox.add(message_id)
        else:
            node.outbox.discard(message_id)
        if any(mid == message_id for _, mid in node.acked_targets):
            node.acked.add(message_id)
        else:
            node.acked.discard(message_id)
        if any(mid == message_id for _, mid in node.dispatched_targets):
            node.dispatched.add(message_id)
        else:
            node.dispatched.discard(message_id)

    def _select_route(self, source: str, target: str) -> Optional[Route]:
        sender, receiver = self.nodes[source], self.nodes[target]
        candidates = sorted(
            (route for (peer, _), route in sender.routes.items()
             if peer == target and route.expires_at_ms > self.now_ms
             and route.path_id in sender.paths
             and route.target_path_id in receiver.paths),
            key=lambda route: route.verified_at_ms, reverse=True)

        selected: Optional[Route] = None
        for route in candidates:
            self.metrics["route_candidates_examined"] += 1
            if self._can_unicast(source, route.path_id,
                                 target, route.target_path_id):
                selected = route
                self.metrics["route_reuse_hits"] += 1
                self.now_ms += self.reuse_cost_ms
                break
            sender.routes.pop((target, route.path_id), None)

        if selected is None:
            for target_path in receiver.paths.values():
                selected = self._discover(source, target, target_path)
                if selected is not None:
                    break
        return selected

    def send(self, source: str, target: str,
             message_id: str) -> Tuple[bool, int]:
        if not message_id:
            raise ValueError("message_id must not be empty")
        started = self.now_ms
        sender, receiver = self.nodes[source], self.nodes[target]
        if not self._is_fixed_recipient(source, target, message_id):
            return False, 0
        target_key = (target, message_id)
        if target_key in sender.acked_targets:
            return True, 0
        sender.outbox_targets.add(target_key)
        self._refresh_message_aggregates(sender, message_id)

        selected = self._select_route(source, target)
        if selected is None:
            self.events.append({"at": self.now_ms, "event": "outbox.pending",
                                "source": source, "target": target,
                                "id": message_id})
            return False, self.now_ms - started

        # A successful UDP dispatch is distinct from durable persistence and ACK.
        self.metrics["data_dispatches"] += 1
        sender.dispatched_targets.add(target_key)
        self._refresh_message_aggregates(sender, message_id)
        if message_id in receiver.durable_messages:
            receiver.duplicate_deliveries.add(message_id)
            self.events.append({"at": self.now_ms, "event": "message.duplicate",
                                "source": source, "target": target,
                                "id": message_id})
        else:
            receiver.durable_messages.add(message_id)
            self.events.append({"at": self.now_ms, "event": "message.persisted",
                                "source": source, "target": target,
                                "id": message_id})
        receiver.ack_sent.add(message_id)
        if (source, target) not in self.dropped_acks:
            copies = 2 if (source, target) in self.duplicate_acks else 1
            for _ in range(copies):
                due_at = self.now_ms + self.ack_delay_ms
                self.pending_acks.append((
                    due_at, target, source, message_id,
                    selected.target_path_id, selected.path_id))
                self.metrics["ack_packets_queued"] += 1
            self.events.append({"at": self.now_ms, "event": "ack.sent",
                                "source": target, "target": source, "id": message_id,
                                "copies": copies, "delay_ms": self.ack_delay_ms})
            self._deliver_due_acks()
        else:
            self.metrics["ack_packets_dropped"] += 1
            self.events.append({"at": self.now_ms, "event": "ack.dropped",
                                "source": source, "target": target, "id": message_id})
        return True, self.now_ms - started

    def send_fragmented(self, source: str, target: str, message_id: str,
                        fragment_count: int,
                        fragment_indices: Optional[Iterable[int]] = None,
                        order: Optional[Iterable[int]] = None,
                        duplicate_indices: Iterable[int] = ()) -> Tuple[bool, int]:
        """Send one logical message as durable fragments with a separate final ACK."""
        if not message_id:
            raise ValueError("message_id must not be empty")
        if fragment_count < 1 or fragment_count > 1024:
            raise ValueError("fragment_count must be between 1 and 1024")
        started = self.now_ms
        sender, receiver = self.nodes[source], self.nodes[target]
        if not self._is_fixed_recipient(source, target, message_id):
            return False, 0
        key = (target, message_id)
        if key in sender.acked_targets:
            return True, 0

        key = (target, message_id)
        previous_count = sender.outgoing_fragment_counts.get(key)
        if previous_count is not None and previous_count != fragment_count:
            self.events.append({"at": self.now_ms, "event": "fragment.reject_count",
                                "source": source, "target": target, "id": message_id})
            return False, 0
        sender.outgoing_fragment_counts[key] = fragment_count
        ack_bitmap = sender.fragment_ack_bitmaps.setdefault(key, set())
        sender.outbox_targets.add(key)
        self._refresh_message_aggregates(sender, message_id)

        selected = self._select_route(source, target)
        if selected is None:
            self.events.append({"at": self.now_ms, "event": "outbox.pending",
                                "source": source, "target": target, "id": message_id})
            return False, self.now_ms - started

        receiver_key = (source, message_id)
        receiver_count = receiver.incoming_fragment_counts.get(receiver_key)
        if receiver_count is not None and receiver_count != fragment_count:
            self.events.append({"at": self.now_ms, "event": "fragment.reject_count",
                                "source": source, "target": target, "id": message_id})
            return False, self.now_ms - started
        receiver.incoming_fragment_counts.setdefault(receiver_key, fragment_count)
        received_parts = receiver.incoming_fragments.setdefault(receiver_key, set())

        indices = list(range(fragment_count)) if fragment_indices is None else list(fragment_indices)
        if order is not None:
            indices = list(order)
        indices.extend(list(duplicate_indices))
        if any(index < 0 or index >= fragment_count for index in indices):
            raise ValueError("fragment index outside declared message")
        dispatched_any = False
        reverse_reachable = self._can_unicast(
            target, selected.target_path_id, source, selected.path_id)

        for index in indices:
            fault_key = (source, target, message_id, index)
            if fault_key in self.dropped_fragments:
                self.events.append({"at": self.now_ms, "event": "fragment.dropped",
                                    "source": source, "target": target,
                                    "id": message_id, "index": index})
                continue

            dispatched_any = True
            self.metrics["fragment_dispatches"] += 1
            sender.dispatched_targets.add(key)
            self._refresh_message_aggregates(sender, message_id)
            if message_id in receiver.durable_messages:
                receiver.duplicate_deliveries.add(message_id)
                self.events.append({"at": self.now_ms, "event": "fragment.duplicate_after_complete",
                                    "source": source, "target": target,
                                    "id": message_id, "index": index})
            elif index in received_parts:
                self.events.append({"at": self.now_ms, "event": "fragment.duplicate",
                                    "source": source, "target": target,
                                    "id": message_id, "index": index})
            else:
                received_parts.add(index)
                self.events.append({"at": self.now_ms, "event": "fragment.persisted",
                                    "source": source, "target": target,
                                    "id": message_id, "index": index})

            self.metrics["fragment_ack_packets_sent"] += 1
            if fault_key in self.dropped_fragment_acks or not reverse_reachable:
                self.metrics["fragment_ack_packets_dropped"] += 1
                self.events.append({"at": self.now_ms, "event": "fragment.ack.dropped",
                                    "source": target, "target": source,
                                    "id": message_id, "index": index})
            else:
                ack_bitmap.add(index)
                self.metrics["fragment_ack_packets_delivered"] += 1
                self.events.append({"at": self.now_ms, "event": "fragment.ack.received",
                                    "source": target, "target": source,
                                    "id": message_id, "index": index})

            if message_id not in receiver.durable_messages and len(received_parts) == fragment_count:
                receiver.durable_messages.add(message_id)
                receiver.ack_sent.add(message_id)
                self.metrics["fragment_reassemblies"] += 1
                self.events.append({"at": self.now_ms, "event": "message.persisted",
                                    "source": source, "target": target,
                                    "id": message_id, "fragments": fragment_count})
                receiver.incoming_fragments.pop(receiver_key, None)
                receiver.incoming_fragment_counts.pop(receiver_key, None)

            if message_id in receiver.durable_messages:
                self.metrics["fragment_final_acks_sent"] += 1
                final_key = (source, target, message_id)
                if final_key in self.dropped_fragment_final_acks or not reverse_reachable:
                    self.metrics["fragment_final_acks_dropped"] += 1
                    self.events.append({"at": self.now_ms, "event": "fragment.final_ack.dropped",
                                        "source": target, "target": source, "id": message_id})
                else:
                    self.metrics["fragment_final_acks_delivered"] += 1
                    sender.acked_targets.add(key)
                    sender.outbox_targets.discard(key)
                    self._refresh_message_aggregates(sender, message_id)
                    self.events.append({"at": self.now_ms, "event": "message.acked",
                                        "source": target, "target": source, "id": message_id})
        return dispatched_any, self.now_ms - started

    def recover_fragmented(self, source: str, target: str,
                           message_id: str) -> int:
        """Retry only the first missing eight-fragment window, or probe completion."""
        sender = self.nodes[source]
        key = (target, message_id)
        if key in sender.acked_targets or key not in sender.outbox_targets:
            return 0
        fragment_count = sender.outgoing_fragment_counts.get(key)
        if fragment_count is None:
            return 0
        bitmap = sender.fragment_ack_bitmaps.setdefault(key, set())
        missing = [index for index in range(fragment_count) if index not in bitmap]
        if missing:
            first_missing = missing[0]
            window_start = (first_missing // 8) * 8
            window_end = min(fragment_count, window_start + 8)
            indices = [index for index in range(window_start, window_end)
                       if index not in bitmap]
        else:
            indices = [fragment_count - 1]
            self.metrics["fragment_completion_probes"] += 1
            self.events.append({"at": self.now_ms, "event": "fragment.completion_probe",
                                "source": source, "target": target, "id": message_id,
                                "index": fragment_count - 1})

        self.metrics["outbox_recovery_attempts"] += 1
        self.metrics["fragment_retransmissions"] += len(indices)
        self.send_fragmented(source, target, message_id, fragment_count,
                             fragment_indices=indices)
        return 1 if key in sender.acked_targets else 0

    def _deliver_due_acks(self) -> None:
        # Delivery order follows packet due time, not enqueue order. Stable
        # sorting preserves deterministic order for ACKs with equal deadlines.
        due_packets = sorted(self.pending_acks, key=lambda packet: packet[0])
        remaining = []
        for packet in due_packets:
            (due_at, ack_source, ack_target, message_id,
             ack_source_path_id, ack_target_path_id) = packet
            if due_at > self.now_ms:
                remaining.append(packet)
                continue
            sender = self.nodes[ack_target]
            if not self._can_unicast(
                    ack_source, ack_source_path_id,
                    ack_target, ack_target_path_id):
                self.metrics["ack_packets_dropped"] += 1
                self.events.append({
                    "at": self.now_ms,
                    "event": "ack.dropped_unicast_acl",
                    "source": ack_source,
                    "target": ack_target,
                    "id": message_id,
                    "source_path": ack_source_path_id,
                    "target_path": ack_target_path_id,
                })
                continue
            self.metrics["ack_packets_delivered"] += 1
            target_key = (ack_source, message_id)
            if target_key in sender.acked_targets:
                self.events.append({"at": self.now_ms, "event": "ack.duplicate",
                                    "source": ack_source, "target": ack_target,
                                    "id": message_id})
                continue
            sender.acked_targets.add(target_key)
            sender.outbox_targets.discard(target_key)
            self._refresh_message_aggregates(sender, message_id)
            self.events.append({"at": self.now_ms, "event": "message.acked",
                                "source": ack_source, "target": ack_target,
                                "id": message_id})
        self.pending_acks = remaining

    def recover_outbox(self, source: str, target: str) -> int:
        sender = self.nodes[source]
        recovered = 0
        for peer_id, message_id in sorted(
                key for key in tuple(sender.outbox_targets) if key[0] == target):
            if (peer_id, message_id) in sender.acked_targets:
                sender.outbox_targets.discard((peer_id, message_id))
                self._refresh_message_aggregates(sender, message_id)
                continue
            self.metrics["outbox_recovery_attempts"] += 1
            dispatched, _ = self.send(source, target, message_id)
            if dispatched and (peer_id, message_id) in sender.acked_targets:
                recovered += 1
        return recovered

    def metrics_snapshot(self) -> Dict[str, int]:
        """Return a copy of deterministic logical operation counters."""
        return dict(self.metrics)

    def assert_invariants(self) -> None:
        for node in self.nodes.values():
            assert not (node.acked_targets & node.outbox_targets), (
                "a target cannot be both ACKed and pending in the sender Outbox"
            )
            assert node.acked_targets <= node.dispatched_targets, (
                "sender cannot record a target ACK before successful dispatch"
            )
            assert node.dispatched_targets <= (
                node.acked_targets | node.outbox_targets), (
                "dispatched but unACKed targets must remain in Outbox"
            )
            for message_id in node.acked:
                assert any(mid == message_id for _, mid in node.acked_targets)
            for message_id in node.outbox:
                assert any(mid == message_id for _, mid in node.outbox_targets)
            for message_id in node.dispatched:
                assert any(mid == message_id for _, mid in node.dispatched_targets)
            assert node.ack_sent <= node.durable_messages, (
                "receiver cannot send ACK before durable persistence"
            )
            assert node.duplicate_deliveries <= node.durable_messages, (
                "duplicate delivery must refer to an already durable message"
            )
            for (peer_id, path_id), route in node.routes.items():
                assert peer_id == route.peer_id
                assert path_id == route.path_id
                assert path_id in node.paths, (
                    "route survived retirement of its source path"
                )
                assert peer_id in self.nodes
                assert route.target_path_id in self.nodes[peer_id].paths, (
                    "route survived retirement of its exact target path"
                )
            for target_key in (
                    node.outbox_targets | node.acked_targets | node.dispatched_targets):
                target, message_id = target_key
                assert target in node.fixed_recipients.get(message_id, set()), (
                    "target delivery state must belong to the immutable recipient snapshot"
                )
            for key, fragment_count in node.outgoing_fragment_counts.items():
                assert 1 <= fragment_count <= 1024
                bitmap = node.fragment_ack_bitmaps.get(key, set())
                assert all(0 <= index < fragment_count for index in bitmap)
            for key, fragment_count in node.incoming_fragment_counts.items():
                assert 1 <= fragment_count <= 1024
                fragments = node.incoming_fragments.get(key, set())
                assert all(0 <= index < fragment_count for index in fragments)
                assert len(fragments) < fragment_count, (
                    "a fully reassembled fragment session must be cleared"
                )
        for (due_at, ack_source, ack_target, message_id,
             ack_source_path_id, ack_target_path_id) in self.pending_acks:
            assert ack_source_path_id in self.nodes[ack_source].paths, (
                "in-flight ACK survived retirement of its source path"
            )
            assert ack_target_path_id in self.nodes[ack_target].paths, (
                "in-flight ACK survived retirement of its target path"
            )
        for source_id, sender in self.nodes.items():
            for message_id in sender.acked:
                assert any(
                    message_id in receiver.durable_messages
                    and message_id in receiver.ack_sent
                    for receiver_id, receiver in self.nodes.items()
                    if receiver_id != source_id
                ), "sender ACK ledger cannot outrun receiver persistence/ACK"


def reference_hotspot_asymmetric_topology() -> ThreeNodeLanSimulator:
    """ZTE hotspot host can receive client discovery, but cannot discover clients."""
    sim = ThreeNodeLanSimulator()
    for peer_id in ("zte", "note8", "r4x"):
        sim.add_node(peer_id)
    paths = {
        "zte": Path("zte-ap", "192.168.210.1", "192.168.210.0/24",
                    "zte-hotspot", True, "hotspot_ap"),
        "note8": Path("note8-hotspot", "192.168.210.2", "192.168.210.0/24",
                      "zte-hotspot", True, "hotspot_client"),
        "r4x": Path("r4x-hotspot", "192.168.210.3", "192.168.210.0/24",
                    "zte-hotspot", True, "hotspot_client"),
    }
    for peer_id, path in paths.items():
        sim.attach_path(peer_id, path)
    allowed = {
        ("note8", "zte"), ("r4x", "zte"),
        ("note8", "r4x"), ("r4x", "note8"),
    }
    for source, source_path in paths.items():
        for target, target_path in paths.items():
            if source == target:
                continue
            sim.allow_unicast(source, source_path.identity, target, target_path.identity)
            sim.allow_broadcast(
                source, source_path.identity, target, target_path.identity,
                (source, target) in allowed)
    return sim


def reference_vpn_asymmetric_topology() -> ThreeNodeLanSimulator:
    """VPN-affected ZTE STA path is discoverable by peers but cannot discover them."""
    sim = ThreeNodeLanSimulator()
    for peer_id in ("zte", "note8", "r4x"):
        sim.add_node(peer_id)
    paths = {
        "zte": Path("zte-sta-vpn", "192.168.1.8", "192.168.1.0/24",
                    "router2", True, "wifi_sta_vpn_active"),
        "note8": Path("note8-sta", "192.168.1.71", "192.168.1.0/24",
                      "router2", True, "wifi_sta"),
        "r4x": Path("r4x-router2", "192.168.1.42", "192.168.1.0/24",
                    "router2", True, "wifi_sta"),
    }
    for peer_id, path in paths.items():
        sim.attach_path(peer_id, path)
    allowed = {
        ("note8", "zte"), ("r4x", "zte"),
        ("note8", "r4x"), ("r4x", "note8"),
    }
    for source, source_path in paths.items():
        for target, target_path in paths.items():
            if source == target:
                continue
            sim.allow_unicast(source, source_path.identity, target, target_path.identity)
            sim.allow_broadcast(
                source, source_path.identity, target, target_path.identity,
                (source, target) in allowed)
    return sim


def reference_three_phone_topology() -> ThreeNodeLanSimulator:
    sim = ThreeNodeLanSimulator()
    for peer_id in ("zte", "note8", "r4x"):
        sim.add_node(peer_id)
    sim.attach_path("zte", Path(
        "zte-sta", "192.168.1.8", "192.168.1.0/24", "router2"))
    sim.attach_path("zte", Path(
        "zte-ap", "192.168.210.67", "192.168.210.0/24", "zte-hotspot"))
    sim.attach_path("note8", Path(
        "note8-sta", "192.168.1.71", "192.168.1.0/24", "router2"))
    sim.attach_path("r4x", Path(
        "r4x-router2", "192.168.1.42", "192.168.1.0/24", "router2"))

    # Explicit directed unicast matrix for the shared router2 segment.
    shared = (
        ("zte", "zte-sta", "note8", "note8-sta"),
        ("note8", "note8-sta", "zte", "zte-sta"),
        ("zte", "zte-sta", "r4x", "r4x-router2"),
        ("r4x", "r4x-router2", "zte", "zte-sta"),
        ("note8", "note8-sta", "r4x", "r4x-router2"),
        ("r4x", "r4x-router2", "note8", "note8-sta"),
    )
    for source, source_path, target, target_path in shared:
        sim.allow_unicast(source, source_path, target, target_path)
    return sim
