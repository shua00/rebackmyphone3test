import json
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parent
sys.path.insert(0, str(ROOT.parent / "tools"))

from rescue2_diagnostic_simulator import (
    Rescue2DiagnosticReferenceModel, load_jsonl, validate_fixture,
)


FIXTURES = ROOT / "fixtures" / "rescue2_rds"


class Rescue2DiagnosticSimulatorTests(unittest.TestCase):
    def test_batch_crash_after_send_retries_and_receiver_deduplicates(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C06"))
        model = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"])
        result = model.run(scenario)
        self.assertEqual(scenario["expected"]["transportSendCount"], result["transportSendCount"])
        self.assertEqual(scenario["expected"]["uniqueInboxEventCount"], result["uniqueInboxEventCount"])
        self.assertEqual(scenario["expected"]["pendingOutboxCount"], result["pendingOutboxCount"])
        self.assertEqual(2, result["transportSendCount"])
        self.assertEqual(1, result["uniqueInboxEventCount"])

    def test_task_expiry_is_derived_and_half_open(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-task"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual("EXPIRED", result["consent"]["task-01"])

    def test_c08_task_verification_uses_left_closed_right_open_expiry(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C08"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual("TASK_VERIFY_REJECTED", result["outcomes"]["1"])
        self.assertEqual("TASK_VERIFY_ACCEPTED", result["outcomes"]["2"])
        self.assertEqual("TASK_VERIFY_ACCEPTED", result["outcomes"]["3"])
        self.assertEqual("TASK_VERIFY_REJECTED", result["outcomes"]["4"])

    def test_replay_consumed_before_consent_store_failure_blocks_retry(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C02"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertNotIn("task-02", result["consent"])
        self.assertIn("task:task-02", result["replayTaskKeys"])
        self.assertIn("nonce:nonce-02", result["replayNonceKeys"])
        self.assertEqual("REPLAY_REJECTED", result["outcomes"]["5"])

    def test_interleaved_adapters_can_both_start_probes_before_completion(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C01"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual(2, result["probeStartCount"])
        self.assertEqual(2, result["historySaveAttempts"])
        self.assertEqual(1, result["uniqueHistoryRunCount"])
        self.assertEqual(1, result["completionSuccessCount"])
        self.assertEqual("COMPLETED", result["consent"]["task-03"])
        self.assertEqual("COMPLETION_REJECTED", result["outcomes"]["12"])

    def test_same_fixture_and_seed_produce_identical_trace(self):
        scenario = load_jsonl(FIXTURES / "rds1_initial.jsonl")[0]
        first = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        second = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual(first, second)

    def test_fixture_rejects_unknown_events_and_non_monotonic_sequences(self):
        scenario = {
            "fixtureVersion": 1, "scenarioId": "invalid", "seed": 1,
            "clockStartEpochMs": 1800000000000,
            "events": [{"seq": 2, "atMs": 0, "type": "NO_SUCH_EVENT"}],
            "expected": {}, "tags": [],
        }
        with self.assertRaises(ValueError):
            validate_fixture(scenario)

    def test_fixture_rejects_boolean_seed_and_clock(self):
        scenario = {
            "fixtureVersion": 1, "scenarioId": "invalid", "seed": True,
            "clockStartEpochMs": 1800000000000,
            "events": [{"seq": 1, "atMs": 0, "type": "SNAPSHOT"}],
            "expected": {}, "tags": [],
        }
        with self.assertRaises(ValueError):
            validate_fixture(scenario)

    def test_timeout_and_cancel_can_return_while_daemon_workers_ignore_interrupt(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C04"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual([2, 1], result["executorReturnActiveWorkers"])
        self.assertEqual(0, result["activeDaemonWorkerCount"])
        self.assertEqual("TIMEOUT_RETURNED_INTERRUPT_REQUESTED", result["outcomes"]["2"])
        self.assertEqual("INTERRUPT_IGNORED_WORKER_STILL_RUNNING", result["outcomes"]["3"])
        self.assertEqual("CANCELLED_RETURNED_INTERRUPT_REQUESTED", result["outcomes"]["5"])
        self.assertEqual("INTERRUPT_IGNORED_WORKER_STILL_RUNNING", result["outcomes"]["6"])
        self.assertEqual("WORKER_EXITED", result["outcomes"]["8"])
        self.assertEqual("WORKER_EXITED", result["outcomes"]["10"])

    def test_two_store_instances_can_commit_stale_shared_preference_reads(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C03"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual({"replay-A": "ACCEPTED", "replay-B": "ACCEPTED"},
                         {k: v for k, v in result["storeResults"].items() if k.startswith("replay-")})
        self.assertEqual({"consent-A": "ACCEPTED", "consent-B": "ACCEPTED"},
                         {k: v for k, v in result["storeResults"].items() if k.startswith("consent-")})
        self.assertEqual(["task:task-c03"], result["replayTaskKeys"])
        self.assertEqual(["nonce:nonce-c03"], result["replayNonceKeys"])
        self.assertEqual({"task-c03": "PENDING"}, result["consent"])

    def test_cancel_complete_cross_instance_race_follows_last_commit(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C05"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual("COMPLETED", result["consent"]["task-c05-a"])
        self.assertEqual("CANCELLED", result["consent"]["task-c05-b"])
        self.assertEqual("ACCEPTED", result["storeResults"]["cancel-A"])
        self.assertEqual("ACCEPTED", result["storeResults"]["complete-A"])
        self.assertEqual("ACCEPTED", result["storeResults"]["complete-B"])
        self.assertEqual("ACCEPTED", result["storeResults"]["cancel-B"])

    
    def test_receiver_persistence_failure_is_retried_before_exposure_and_deduplicated(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C07"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual(1, result["transportSendCount"])
        self.assertEqual(3, result["receiveAttempts"]["evt-c07"])
        self.assertEqual("INBOX_PERSISTENCE_FAILED", result["outcomes"]["3"])
        self.assertEqual("RECEIVE_ACCEPTED_DURABLE", result["outcomes"]["4"])
        self.assertEqual("RECEIVE_DUPLICATE", result["outcomes"]["5"])
        self.assertEqual(1, result["uniqueInboxEventCount"])

    def test_report_saved_but_mark_completed_failure_leaves_partial_success(self):
        scenarios = load_jsonl(FIXTURES / "rds1_initial.jsonl")
        scenario = next(x for x in scenarios if x["scenarioId"].startswith("RDS-C10"))
        result = Rescue2DiagnosticReferenceModel(scenario["clockStartEpochMs"]).run(scenario)
        self.assertEqual(1, result["uniqueHistoryRunCount"])
        self.assertEqual(1, result["historySaveAttempts"])
        self.assertEqual("CANCELLED", result["consent"]["task-c10"])
        self.assertEqual("COMPLETION_REJECTED", result["outcomes"]["8"])

    def test_c09_capacity_boundaries_match_store_admission_and_eviction_policies(self):
        scenarios = [x for x in load_jsonl(FIXTURES / "rds1_initial.jsonl")
                     if x["scenarioId"].startswith("RDS-C09-")]
        self.assertEqual(7, len(scenarios))
        results = {scenario["scenarioId"]: Rescue2DiagnosticReferenceModel(
            scenario["clockStartEpochMs"]).run(scenario) for scenario in scenarios}
        fit = results["RDS-C09-replay-exact-fit"]
        self.assertEqual("REPLAY_CONSUMED", fit["outcomes"]["2"])
        self.assertEqual(1024, fit["replayEntryCount"])
        overflow = results["RDS-C09-replay-overflow"]
        self.assertEqual("REPLAY_REJECTED_CAPACITY", overflow["outcomes"]["2"])
        self.assertEqual(1023, overflow["replayEntryCount"])
        active = results["RDS-C09-consent-active-full"]
        self.assertEqual("CONSENT_REGISTER_REJECTED", active["outcomes"]["2"])
        self.assertEqual(64, len(active["consent"]))
        retained = results["RDS-C09-consent-retained-full"]
        self.assertEqual("CONSENT_REGISTER_REJECTED", retained["outcomes"]["2"])
        self.assertEqual(256, len(retained["consent"]))
        outbox = results["RDS-C09-outbox-full"]
        self.assertEqual("OUTBOX_REJECTED_CAPACITY", outbox["outcomes"]["2"])
        self.assertEqual(128, outbox["pendingOutboxCount"])
        inbox = results["RDS-C09-inbox-full-evicts-oldest"]
        self.assertEqual("RECEIVE_ACCEPTED_DURABLE", inbox["outcomes"]["4"])
        self.assertEqual(512, inbox["uniqueInboxEventCount"])
        self.assertNotIn("capacity-seed-0", inbox["inboxEventIds"])
        self.assertIn("evt-c09-inbox-new", inbox["inboxEventIds"])
        history = results["RDS-C09-history-full-keeps-newest"]
        self.assertEqual("HISTORY_SAVED", history["outcomes"]["7"])
        self.assertEqual(100, history["uniqueHistoryRunCount"])
        self.assertNotIn("capacity-seed-0", history["historyRunIds"])
        self.assertIn("run-c09-new", history["historyRunIds"])

    def test_c11_replay_and_inbox_deduplication_survive_process_restart(self):
        scenarios = [x for x in load_jsonl(FIXTURES / "rds1_initial.jsonl")
                     if x["scenarioId"].startswith("RDS-C11-")]
        self.assertEqual(2, len(scenarios))
        results = {scenario["scenarioId"]: Rescue2DiagnosticReferenceModel(
            scenario["clockStartEpochMs"]).run(scenario) for scenario in scenarios}
        replay = results["RDS-C11-replay-persists-across-restart"]
        self.assertEqual("REPLAY_CONSUMED", replay["outcomes"]["1"])
        self.assertEqual("REPLAY_REJECTED", replay["outcomes"]["4"])
        self.assertEqual(2, replay["replayEntryCount"])
        self.assertEqual(["task:task-c11"], replay["replayTaskKeys"])
        self.assertEqual(["nonce:nonce-c11"], replay["replayNonceKeys"])
        inbox = results["RDS-C11-inbox-deduplicates-after-restart"]
        self.assertEqual("RECEIVE_ACCEPTED_DURABLE", inbox["outcomes"]["3"])
        self.assertEqual("RECEIVE_DUPLICATE", inbox["outcomes"]["6"])
        self.assertEqual(2, inbox["receiveAttempts"]["evt-c11"])
        self.assertEqual(1, inbox["uniqueInboxEventCount"])
        self.assertEqual(["evt-c11"], inbox["inboxEventIds"])

if __name__ == "__main__":
    unittest.main()
