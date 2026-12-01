"""Deterministic, transport-free Rescue2 diagnostic reference model (RDS-1).

This models only post-verification consent transitions and the local batch spool.
It is not a network transport, cryptographic verifier, Android persistence adapter,
or claim that the archived remote diagnostic workflow is connected.
"""
from __future__ import annotations

from copy import deepcopy
import json
from pathlib import Path
from typing import Any

FIXTURE_VERSION = 1
EVENT_TYPES = frozenset({
    "TASK_REGISTER", "REPLAY_CONSUME", "CONSENT_REGISTER", "CONSENT_APPROVE",
    "CONSENT_REJECT", "CONSENT_CANCEL", "CONSENT_COMPLETE", "CLOCK_ADVANCE",
    "OUTBOX_ENQUEUE", "FLUSH_ONE", "RECEIVE_DELIVERIES", "RECEIVE_EVENT",
    "ADAPTER_CHECK_APPROVED", "PROBE_START", "PROBE_FINISH",
    "HISTORY_SAVE", "TASK_MARK_COMPLETED",
    "PROBE_WORKER_START", "PROBE_CALL_RETURN", "PROBE_WORKER_INTERRUPT",
    "PROBE_WORKER_EXIT", "EXECUTOR_RETURN",
    "REPLAY_INSTANCE_READ", "REPLAY_INSTANCE_COMMIT",
    "CONSENT_INSTANCE_READ", "CONSENT_INSTANCE_COMMIT",
    "CONSENT_TRANSITION_READ", "CONSENT_TRANSITION_COMMIT",
    "PROCESS_CRASH", "PROCESS_RESTART", "TASK_VERIFY", "CAPACITY_SEED", "SNAPSHOT",
})


def validate_fixture(value: Any) -> dict[str, Any]:
    """Validate the version-1 JSONL scenario envelope without executing it."""
    required = {
        "fixtureVersion", "scenarioId", "seed", "clockStartEpochMs",
        "events", "expected", "tags",
    }
    if not isinstance(value, dict) or set(value) != required:
        raise ValueError("fixture fields do not match RDS fixture v1")
    if value["fixtureVersion"] != FIXTURE_VERSION:
        raise ValueError("unsupported fixture version")
    if not isinstance(value["scenarioId"], str) or not value["scenarioId"]:
        raise ValueError("scenarioId is required")
    for field in ("seed", "clockStartEpochMs"):
        if isinstance(value[field], bool) or not isinstance(value[field], int):
            raise ValueError(f"{field} must be an integer")
    if value["clockStartEpochMs"] <= 0:
        raise ValueError("clockStartEpochMs must be positive")
    if not isinstance(value["events"], list) or not value["events"]:
        raise ValueError("events must be a non-empty list")
    previous_seq = 0
    previous_at = -1
    for event in value["events"]:
        if not isinstance(event, dict) or not {"seq", "atMs", "type"} <= set(event):
            raise ValueError("event requires seq, atMs and type")
        seq, at_ms = event["seq"], event["atMs"]
        if isinstance(seq, bool) or not isinstance(seq, int) or seq != previous_seq + 1:
            raise ValueError("event seq must be contiguous and start at 1")
        if isinstance(at_ms, bool) or not isinstance(at_ms, int) or at_ms < previous_at:
            raise ValueError("event atMs must be a non-decreasing integer")
        if event["type"] not in EVENT_TYPES:
            raise ValueError(f"unknown event type: {event['type']}")
        previous_seq, previous_at = seq, at_ms
    if not isinstance(value["expected"], dict):
        raise ValueError("expected must be an object")
    if not isinstance(value["tags"], list) or any(not isinstance(x, str) for x in value["tags"]):
        raise ValueError("tags must be a list of strings")
    return deepcopy(value)


def load_jsonl(path: str | Path) -> list[dict[str, Any]]:
    scenarios = []
    seen = set()
    with Path(path).open("r", encoding="utf-8") as stream:
        for line_no, line in enumerate(stream, 1):
            if not line.strip():
                continue
            try:
                scenario = validate_fixture(json.loads(line))
            except (json.JSONDecodeError, ValueError) as exc:
                raise ValueError(f"{path}:{line_no}: {exc}") from exc
            if scenario["scenarioId"] in seen:
                raise ValueError(f"{path}:{line_no}: duplicate scenarioId")
            seen.add(scenario["scenarioId"])
            scenarios.append(scenario)
    return scenarios


class Rescue2DiagnosticReferenceModel:
    """Single-process, single-store current-behavior model for deterministic fixtures.

    Signature verification and cross-instance races are intentionally outside this
    first vertical slice. Durable fields survive simulated process restart.
    """

    def __init__(self, clock_start_epoch_ms: int):
        if clock_start_epoch_ms <= 0:
            raise ValueError("clock start must be positive")
        self.now_ms = clock_start_epoch_ms
        self.consent: dict[str, dict[str, Any]] = {}
        self.replay: dict[str, int] = {}
        self.store_reads: dict[str, dict[str, Any]] = {}
        self.store_results: dict[str, str] = {}
        self.outcomes: dict[str, str] = {}
        self.calls: dict[str, dict[str, Any]] = {}
        self.history: dict[str, str] = {}
        self.history_order: dict[str, int] = {}
        self.probe_start_count = 0
        self.history_save_attempts = 0
        self.completion_success_count = 0
        self.probe_workers: dict[str, dict[str, Any]] = {}
        self.executor_return_active_workers: list[int] = []
        self.outbox: dict[str, bool] = {}
        self.transport_deliveries: list[str] = []
        self.inbox: dict[str, dict[str, int]] = {}
        self.receive_attempts: dict[str, int] = {}
        self.receive_results: dict[str, str] = {}
        self.trace: list[dict[str, Any]] = []

    def state(self, task_id: str) -> str | None:
        row = self.consent.get(task_id)
        if row is None:
            return None
        if row["state"] in ("PENDING", "APPROVED") and row["expiresAtMs"] <= self.now_ms:
            return "EXPIRED"
        return row["state"]

    def apply(self, event: dict[str, Any]) -> None:
        kind = event["type"]
        self.now_ms = max(self.now_ms, self._clock_start + event["atMs"]) if hasattr(self, "_clock_start") else self.now_ms
        outcome = "APPLIED"
        if kind == "CLOCK_ADVANCE":
            delta = event.get("deltaMs")
            if isinstance(delta, bool) or not isinstance(delta, int) or delta < 0:
                raise ValueError("CLOCK_ADVANCE requires non-negative deltaMs")
            self.now_ms += delta
        elif kind == "CAPACITY_SEED":
            store, count = event.get("store"), event.get("count")
            if store not in ("replay", "consent_active", "consent_retained", "outbox", "inbox", "history"):
                raise ValueError("CAPACITY_SEED requires a supported store")
            if isinstance(count, bool) or not isinstance(count, int) or count < 0:
                raise ValueError("CAPACITY_SEED requires a non-negative count")
            expiry = self.now_ms + 1_000_000
            if store == "replay":
                for i in range(count):
                    self.replay["task:capacity-seed-" + str(i)] = expiry
            elif store in ("consent_active", "consent_retained"):
                state = "PENDING" if store == "consent_active" else "REJECTED"
                for i in range(count):
                    self.consent["capacity-seed-" + str(i)] = {"state": state, "expiresAtMs": expiry}
            elif store == "outbox":
                for i in range(count):
                    self.outbox["capacity-seed-" + str(i)] = False
            elif store == "inbox":
                for i in range(count):
                    key = "capacity-seed-" + str(i)
                    self.inbox[key] = {"createdAtMs": self.now_ms - count + i, "sequenceNo": i}
            elif store == "history":
                for i in range(count):
                    key = "capacity-seed-" + str(i)
                    self.history[key] = "capacity-seed"
                    self.history_order[key] = self.now_ms - count + i
            outcome = "CAPACITY_SEEDED"
        elif kind == "TASK_VERIFY":
            task_id = event.get("taskId")
            created, expiry = event.get("createdAtMs"), event.get("expiresAtMs")
            if not isinstance(task_id, str) or not task_id or any(
                    isinstance(x, bool) or not isinstance(x, int) for x in (created, expiry)):
                raise ValueError("TASK_VERIFY requires taskId, createdAtMs and expiresAtMs")
            outcome = ("TASK_VERIFY_ACCEPTED"
                       if created <= self.now_ms < expiry else "TASK_VERIFY_REJECTED")
        elif kind == "TASK_REGISTER":
            task_id, expiry = event.get("taskId"), event.get("expiresAtMs")
            if not isinstance(task_id, str) or not task_id or not isinstance(expiry, int):
                raise ValueError("TASK_REGISTER requires taskId and expiresAtMs")
            if expiry <= self.now_ms or task_id in self.consent:
                raise ValueError("task cannot be registered")
            self.consent[task_id] = {"state": "PENDING", "expiresAtMs": expiry}
        elif kind == "REPLAY_CONSUME":
            task_id, nonce, expiry = event.get("taskId"), event.get("nonce"), event.get("expiresAtMs")
            if not all(isinstance(x, str) and x for x in (task_id, nonce)) or not isinstance(expiry, int):
                raise ValueError("REPLAY_CONSUME requires taskId, nonce and expiresAtMs")
            self.replay = {key: value for key, value in self.replay.items() if value > self.now_ms}
            task_key, nonce_key = "task:" + task_id, "nonce:" + nonce
            if expiry <= self.now_ms:
                outcome = "REPLAY_REJECTED_EXPIRED"
            elif task_key in self.replay or nonce_key in self.replay:
                outcome = "REPLAY_REJECTED"
            elif len(self.replay) + 2 > 1024:
                outcome = "REPLAY_REJECTED_CAPACITY"
            else:
                self.replay[task_key] = expiry
                self.replay[nonce_key] = expiry
                outcome = "REPLAY_CONSUMED"
        elif kind == "REPLAY_INSTANCE_READ":
            instance, task_id, nonce, expiry = (
                event.get("instance"), event.get("taskId"), event.get("nonce"), event.get("expiresAtMs"))
            if not all(isinstance(x, str) and x for x in (instance, task_id, nonce)) or not isinstance(expiry, int):
                raise ValueError("REPLAY_INSTANCE_READ requires instance, taskId, nonce and expiresAtMs")
            task_key, nonce_key = "task:" + task_id, "nonce:" + nonce
            snapshot = {key: value for key, value in self.replay.items() if value > self.now_ms}
            duplicate = task_key in snapshot or nonce_key in snapshot
            self.store_reads[instance] = {
                "kind": "REPLAY", "taskKey": task_key, "nonceKey": nonce_key,
                "expiry": expiry, "duplicate": duplicate,
            }
            outcome = "REPLAY_READ_DUPLICATE" if duplicate else "REPLAY_READ_CLEAR"
        elif kind == "REPLAY_INSTANCE_COMMIT":
            instance = event.get("instance")
            read = self.store_reads.get(instance)
            if read is None or read["kind"] != "REPLAY":
                outcome = "STORE_COMMIT_WITHOUT_READ"
            elif read["duplicate"] or read["expiry"] <= self.now_ms:
                self.store_results[instance] = "REJECTED"
                outcome = "REPLAY_INSTANCE_REJECTED"
            else:
                # Deliberately commit the stale per-instance decision without a shared CAS.
                self.replay[read["taskKey"]] = read["expiry"]
                self.replay[read["nonceKey"]] = read["expiry"]
                self.store_results[instance] = "ACCEPTED"
                outcome = "REPLAY_INSTANCE_ACCEPTED"
        elif kind == "CONSENT_TRANSITION_READ":
            instance, task_id = event.get("instance"), event.get("taskId")
            expected, target = event.get("expectedState"), event.get("targetState")
            if not isinstance(instance, str) or not instance or not isinstance(task_id, str):
                raise ValueError("CONSENT_TRANSITION_READ requires instance and taskId")
            if expected not in ("PENDING", "APPROVED") or target not in ("CANCELLED", "COMPLETED"):
                raise ValueError("CONSENT_TRANSITION_READ requires supported state transition")
            current = self.state(task_id)
            self.store_reads[instance] = {
                "kind": "CONSENT_TRANSITION", "taskId": task_id,
                "expected": expected, "target": target,
                "allowed": current == expected,
            }
            outcome = "TRANSITION_READ_EXPECTED" if current == expected else "TRANSITION_READ_REJECTED"
        elif kind == "CONSENT_TRANSITION_COMMIT":
            instance = event.get("instance")
            read = self.store_reads.get(instance)
            if read is None or read["kind"] != "CONSENT_TRANSITION":
                outcome = "STORE_COMMIT_WITHOUT_READ"
            elif not read["allowed"]:
                self.store_results[instance] = "REJECTED"
                outcome = "TRANSITION_COMMIT_REJECTED"
            else:
                # Model the production read-then-write transition across independent instance locks.
                row = self.consent.get(read["taskId"])
                if row is None:
                    self.store_results[instance] = "REJECTED"
                    outcome = "TRANSITION_COMMIT_MISSING_ROW"
                else:
                    row["state"] = read["target"]
                    self.store_results[instance] = "ACCEPTED"
                    outcome = "TRANSITION_COMMITTED_" + read["target"]
        elif kind == "CONSENT_INSTANCE_READ":
            instance, task_id, expiry = event.get("instance"), event.get("taskId"), event.get("expiresAtMs")
            if not isinstance(instance, str) or not instance or not isinstance(task_id, str) or not isinstance(expiry, int):
                raise ValueError("CONSENT_INSTANCE_READ requires instance, taskId and expiresAtMs")
            row = self.consent.get(task_id)
            self.store_reads[instance] = {
                "kind": "CONSENT", "taskId": task_id, "expiry": expiry,
                "absent": row is None or row["expiresAtMs"] <= self.now_ms,
            }
            outcome = "CONSENT_READ_ABSENT" if self.store_reads[instance]["absent"] else "CONSENT_READ_EXISTS"
        elif kind == "CONSENT_INSTANCE_COMMIT":
            instance = event.get("instance")
            read = self.store_reads.get(instance)
            if read is None or read["kind"] != "CONSENT":
                outcome = "STORE_COMMIT_WITHOUT_READ"
            elif not read["absent"] or read["expiry"] <= self.now_ms:
                self.store_results[instance] = "REJECTED"
                outcome = "CONSENT_INSTANCE_REJECTED"
            else:
                # Both instances may persist PENDING after independently observing absence.
                self.consent[read["taskId"]] = {"state": "PENDING", "expiresAtMs": read["expiry"]}
                self.store_results[instance] = "ACCEPTED"
                outcome = "CONSENT_INSTANCE_ACCEPTED"
        elif kind == "CONSENT_REGISTER":
            task_id, expiry = event.get("taskId"), event.get("expiresAtMs")
            if not isinstance(task_id, str) or not task_id or not isinstance(expiry, int):
                raise ValueError("CONSENT_REGISTER requires taskId and expiresAtMs")
            if event.get("storageResult", "SUCCESS") == "FAILURE":
                outcome = "CONSENT_STORE_FAILURE"
            else:
                self.consent = {key: row for key, row in self.consent.items() if row["expiresAtMs"] > self.now_ms}
                active = sum(1 for row in self.consent.values() if row["state"] in ("PENDING", "APPROVED"))
                retained = len(self.consent)
                if (not event.get("replayProtected", True) or expiry <= self.now_ms
                        or task_id in self.consent or active >= 64 or retained >= 256):
                    outcome = "CONSENT_REGISTER_REJECTED"
                else:
                    self.consent[task_id] = {"state": "PENDING", "expiresAtMs": expiry}
                    outcome = "CONSENT_REGISTERED"
        elif kind in ("CONSENT_APPROVE", "CONSENT_REJECT", "CONSENT_CANCEL", "CONSENT_COMPLETE"):
            task_id = event.get("taskId")
            current = self.state(task_id)
            transitions = {
                "CONSENT_APPROVE": ("PENDING", "APPROVED"),
                "CONSENT_REJECT": ("PENDING", "REJECTED"),
                "CONSENT_CANCEL": (("PENDING", "APPROVED"), "CANCELLED"),
                "CONSENT_COMPLETE": ("APPROVED", "COMPLETED"),
            }
            expected, target = transitions[kind]
            allowed = current in expected if isinstance(expected, tuple) else current == expected
            if not allowed:
                raise ValueError(f"invalid transition {current} via {kind}")
            self.consent[task_id]["state"] = target
        elif kind == "ADAPTER_CHECK_APPROVED":
            call_id, task_id = event.get("callId"), event.get("taskId")
            if not isinstance(call_id, str) or not call_id or not isinstance(task_id, str):
                raise ValueError("ADAPTER_CHECK_APPROVED requires callId and taskId")
            allowed = self.state(task_id) == "APPROVED"
            self.calls[call_id] = {"taskId": task_id, "allowed": allowed, "started": False, "finished": False}
            outcome = "APPROVED_CHECK_PASSED" if allowed else "APPROVED_CHECK_REJECTED"
        elif kind == "PROBE_START":
            call = self.calls.get(event.get("callId"))
            if call is None or not call["allowed"] or call["started"]:
                outcome = "PROBE_START_REJECTED"
            else:
                call["started"] = True
                self.probe_start_count += 1
                outcome = "PROBE_STARTED"
        elif kind == "PROBE_FINISH":
            call = self.calls.get(event.get("callId"))
            if call is None or not call["started"] or call["finished"]:
                outcome = "PROBE_FINISH_REJECTED"
            else:
                call["finished"] = True
                outcome = "PROBE_FINISHED"
        elif kind == "HISTORY_SAVE":
            call = self.calls.get(event.get("callId"))
            run_id, fingerprint = event.get("runId"), event.get("reportFingerprint")
            if call is None or not call["finished"] or not isinstance(run_id, str) or not isinstance(fingerprint, str):
                outcome = "HISTORY_SAVE_REJECTED"
            else:
                self.history_save_attempts += 1
                if run_id in self.history and self.history[run_id] != fingerprint:
                    outcome = "HISTORY_CONFLICT"
                elif run_id in self.history:
                    outcome = "HISTORY_DUPLICATE"
                else:
                    self.history[run_id] = fingerprint
                    self.history_order[run_id] = event.get("startedAtMs", self.now_ms)
                    if len(self.history) > 100:
                        oldest = min(self.history_order, key=lambda key: (self.history_order[key], key))
                        del self.history[oldest]
                        del self.history_order[oldest]
                    outcome = "HISTORY_SAVED"
        elif kind == "TASK_MARK_COMPLETED":
            task_id = event.get("taskId")
            if self.state(task_id) == "APPROVED":
                self.consent[task_id]["state"] = "COMPLETED"
                self.completion_success_count += 1
                outcome = "COMPLETED"
            else:
                outcome = "COMPLETION_REJECTED"
        elif kind == "PROBE_WORKER_START":
            worker_id, call_id = event.get("workerId"), event.get("callId")
            if not isinstance(worker_id, str) or not worker_id or worker_id in self.probe_workers:
                raise ValueError("PROBE_WORKER_START requires a unique workerId")
            if not isinstance(call_id, str) or not call_id:
                raise ValueError("PROBE_WORKER_START requires callId")
            self.probe_workers[worker_id] = {
                "callId": call_id, "daemon": True, "interruptRequested": False,
                "ignoresInterrupt": bool(event.get("ignoresInterrupt", False)),
                "exited": False,
            }
            outcome = "WORKER_STARTED"
        elif kind == "PROBE_CALL_RETURN":
            worker_id, status = event.get("workerId"), event.get("status")
            worker = self.probe_workers.get(worker_id)
            if worker is None or worker["exited"] or status not in ("TIMEOUT", "CANCELLED"):
                outcome = "CALL_RETURN_REJECTED"
            else:
                worker["interruptRequested"] = True
                outcome = status + "_RETURNED_INTERRUPT_REQUESTED"
        elif kind == "PROBE_WORKER_INTERRUPT":
            worker = self.probe_workers.get(event.get("workerId"))
            if worker is None or worker["exited"] or not worker["interruptRequested"]:
                outcome = "INTERRUPT_NOT_PENDING"
            elif worker["ignoresInterrupt"]:
                outcome = "INTERRUPT_IGNORED_WORKER_STILL_RUNNING"
            else:
                worker["exited"] = True
                outcome = "INTERRUPT_OBSERVED_WORKER_EXITED"
        elif kind == "PROBE_WORKER_EXIT":
            worker = self.probe_workers.get(event.get("workerId"))
            if worker is None or worker["exited"]:
                outcome = "WORKER_EXIT_REJECTED"
            else:
                worker["exited"] = True
                outcome = "WORKER_EXITED"
        elif kind == "EXECUTOR_RETURN":
            active = self.active_daemon_worker_count
            self.executor_return_active_workers.append(active)
            outcome = "EXECUTOR_RETURNED_WITH_ACTIVE_WORKERS" if active else "EXECUTOR_RETURNED_NO_ACTIVE_WORKERS"
        elif kind == "OUTBOX_ENQUEUE":
            event_id = event.get("eventId")
            if not isinstance(event_id, str) or not event_id or event_id in self.outbox:
                raise ValueError("invalid or duplicate eventId")
            if self.pending_outbox_count >= 128:
                outcome = "OUTBOX_REJECTED_CAPACITY"
            else:
                self.outbox[event_id] = False
                outcome = "OUTBOX_ENQUEUED"
        elif kind == "FLUSH_ONE":
            pending = next((key for key, delivered in self.outbox.items() if not delivered), None)
            if pending is not None:
                if event.get("sendResult", "SUCCESS") == "SUCCESS":
                    self.transport_deliveries.append(pending)
                    if not event.get("crashAfterSend", False):
                        self.outbox[pending] = True
                elif event.get("sendResult") != "FAILURE":
                    raise ValueError("sendResult must be SUCCESS or FAILURE")
        elif kind == "RECEIVE_EVENT":
            event_id = event.get("eventId")
            storage_result = event.get("storageResult", "SUCCESS")
            if not isinstance(event_id, str) or not event_id or event_id not in self.transport_deliveries:
                raise ValueError("RECEIVE_EVENT requires an eventId previously sent by transport")
            if storage_result not in ("SUCCESS", "FAILURE"):
                raise ValueError("storageResult must be SUCCESS or FAILURE")
            self.receive_attempts[event_id] = self.receive_attempts.get(event_id, 0) + 1
            if storage_result == "FAILURE":
                # No inbox row is durable and nothing is exposed to the aggregator.
                outcome = "INBOX_PERSISTENCE_FAILED"
                self.receive_results[event_id] = outcome
            elif event_id in self.inbox:
                outcome = "RECEIVE_DUPLICATE"
                self.receive_results[event_id] = outcome
            else:
                if len(self.inbox) >= 512:
                    oldest = min(self.inbox, key=lambda key: (self.inbox[key]["createdAtMs"], self.inbox[key]["sequenceNo"]))
                    del self.inbox[oldest]
                self.inbox[event_id] = {
                    "createdAtMs": event.get("createdAtMs", self.now_ms),
                    "sequenceNo": event.get("sequenceNo", event["seq"]),
                }
                outcome = "RECEIVE_ACCEPTED_DURABLE"
                self.receive_results[event_id] = outcome
        elif kind == "RECEIVE_DELIVERIES":
            for event_id in self.transport_deliveries:
                if event_id not in self.inbox:
                    if len(self.inbox) >= 512:
                        oldest = min(self.inbox, key=lambda key: (self.inbox[key]["createdAtMs"], self.inbox[key]["sequenceNo"]))
                        del self.inbox[oldest]
                    self.inbox[event_id] = {"createdAtMs": self.now_ms, "sequenceNo": event["seq"]}
        elif kind in ("PROCESS_CRASH", "PROCESS_RESTART", "SNAPSHOT"):
            pass
        self.outcomes[str(event["seq"])] = outcome
        self.trace.append({
            "seq": event["seq"], "type": kind, "atMs": event["atMs"],
            "outcome": outcome,
            "pendingOutbox": self.pending_outbox_count,
            "transportSendCount": len(self.transport_deliveries),
            "uniqueInboxEventCount": len(self.inbox),
            "activeDaemonWorkerCount": self.active_daemon_worker_count,
        })

    @property
    def active_daemon_worker_count(self) -> int:
        return sum(1 for worker in self.probe_workers.values() if worker["daemon"] and not worker["exited"])

    @property
    def pending_outbox_count(self) -> int:
        return sum(1 for delivered in self.outbox.values() if not delivered)

    def run(self, scenario: dict[str, Any]) -> dict[str, Any]:
        scenario = validate_fixture(scenario)
        self._clock_start = scenario["clockStartEpochMs"]
        self.now_ms = self._clock_start
        for event in scenario["events"]:
            self.apply(event)
        return {
            "scenarioId": scenario["scenarioId"],
            "consent": {key: self.state(key) for key in sorted(self.consent)},
            "replayTaskKeys": sorted(key for key in self.replay if key.startswith("task:")),
            "replayNonceKeys": sorted(key for key in self.replay if key.startswith("nonce:")),
            "replayEntryCount": len(self.replay),
            "storeResults": dict(sorted(self.store_results.items())),
            "outcomes": dict(sorted(self.outcomes.items())),
            "pendingOutboxCount": self.pending_outbox_count,
            "transportSendCount": len(self.transport_deliveries),
            "uniqueInboxEventCount": len(self.inbox),
            "inboxEventIds": sorted(self.inbox),
            "receiveAttempts": dict(sorted(self.receive_attempts.items())),
            "receiveResults": dict(sorted(self.receive_results.items())),
            "probeStartCount": self.probe_start_count,
            "historySaveAttempts": self.history_save_attempts,
            "uniqueHistoryRunCount": len(self.history),
            "historyRunIds": sorted(self.history),
            "completionSuccessCount": self.completion_success_count,
            "activeDaemonWorkerCount": self.active_daemon_worker_count,
            "executorReturnActiveWorkers": list(self.executor_return_active_workers),
            "trace": deepcopy(self.trace),
        }
