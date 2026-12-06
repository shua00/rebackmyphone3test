"""Real two-process durability checks for the Python LAN P2P outbox.

The production lan_p2p_core storage functions run against a temporary SQLite
database. Process A exits after durable commit; process B reopens the same DB
and exercises the production recovery query. This is not an end-to-end delivery
or real listener restart test.
"""
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def _run_child(script, db_path, expected_returncode=0):
    env = os.environ.copy()
    env["PYTHONPATH"] = str(ROOT) + os.pathsep + env.get("PYTHONPATH", "")
    completed = subprocess.run(
        [sys.executable, "-c", script, str(db_path)],
        cwd=str(ROOT),
        env=env,
        text=True,
        capture_output=True,
        timeout=15,
    )
    if completed.returncode != expected_returncode:
        raise AssertionError(
            "child process failed\nstdout:\n{}\nstderr:\n{}".format(
                completed.stdout, completed.stderr
            )
        )


class OutboxProcessRestartRecoveryTests(unittest.TestCase):
    def test_committed_outbox_and_fixed_recipient_snapshot_survive_process_restart(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            db_path = Path(temp_dir) / "restart-outbox.sqlite3"
            producer = r"""
import sys
from lan_p2p_core import persist_outgoing_message, record_peer
db = sys.argv[1]
assert record_peer(db, "chat.py", "peer-A", "rescue2.py", "svc-A",
                   "192.0.2.10", 8888, status="active")
assert persist_outgoing_message(
    db, "chat.py", "chat-service", "msg-restart-001",
    "durable body", ["peer-A"], created_at_ms=1700000000000)
# A retry with an expanded target list must not mutate the original snapshot.
assert persist_outgoing_message(
    db, "chat.py", "chat-service", "msg-restart-001",
    "durable body", ["peer-A", "peer-B"], created_at_ms=1700000000000)
import os
os._exit(23)
"""
            _run_child(producer, db_path, expected_returncode=23)

            # A distinct interpreter represents a restarted service process.
            consumer = r"""
import sqlite3
import sys
from lan_p2p_core import load_pending_outgoing_for_peer, record_peer
db = sys.argv[1]
assert record_peer(db, "chat.py", "peer-B", "rescue2.py", "svc-B",
                   "192.0.2.11", 8888, status="active")
rows_a = load_pending_outgoing_for_peer(db, "chat.py", "peer-A")
rows_b = load_pending_outgoing_for_peer(db, "chat.py", "peer-B")
assert len(rows_a) == 1, rows_a
assert rows_a[0]["message_id"] == "msg-restart-001", rows_a
assert rows_a[0]["body"] == "durable body", rows_a
assert rows_a[0]["endpoint_ip"] == "192.0.2.10", rows_a
assert rows_b == [], rows_b
conn = sqlite3.connect(db)
try:
    targets = conn.execute(
        "SELECT peer_id,status,attempt_count FROM lan_outbox_targets "
        "WHERE message_id=? ORDER BY peer_id", ("msg-restart-001",)
    ).fetchall()
    assert targets == [("peer-A", "pending", 0)], targets
    outbox = conn.execute(
        "SELECT state,body FROM lan_outbox WHERE message_id=?",
        ("msg-restart-001",)
    ).fetchone()
    assert outbox == ("pending", "durable body"), outbox
finally:
    conn.close()
"""
            _run_child(consumer, db_path)


    def test_attempt_and_ack_ledger_survive_two_process_boundaries(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            db_path = Path(temp_dir) / "restart-attempt-ack.sqlite3"
            producer = r"""
import sys
from lan_p2p_core import mark_outgoing_attempt, persist_outgoing_message, record_peer
db = sys.argv[1]
assert record_peer(db, "server2.py", "peer-A", "chat.py", "svc-A",
                   "192.0.2.20", 8888, status="active")
assert persist_outgoing_message(
    db, "server2.py", "server-service", "msg-attempt-001",
    "attempt survives", ["peer-A"], created_at_ms=1700000000000)
assert mark_outgoing_attempt(
    db, "msg-attempt-001", "peer-A", "192.0.2.20", 8888)
"""
            _run_child(producer, db_path)

            ack_process = r"""
import sqlite3
import sys
from lan_p2p_core import acknowledge_outgoing_message, load_pending_outgoing_for_peer
db = sys.argv[1]
conn = sqlite3.connect(db)
try:
    row = conn.execute(
        "SELECT status,attempt_count,last_endpoint FROM lan_outbox_targets "
        "WHERE message_id=? AND peer_id=?", ("msg-attempt-001", "peer-A")
    ).fetchone()
    assert row is not None and row[0] == "sent" and row[1] == 1, row
    assert row[2] == "192.0.2.20:8888", row
finally:
    conn.close()
# Immediately after restart, persisted backoff prevents an eager duplicate send.
assert load_pending_outgoing_for_peer(
    db, "server2.py", "peer-A") == []
assert acknowledge_outgoing_message(
    db, "server2.py", "msg-attempt-001", "peer-A")
"""
            _run_child(ack_process, db_path)

            verifier = r"""
import sqlite3
import sys
from lan_p2p_core import acknowledge_outgoing_message, load_pending_outgoing_for_peer
db = sys.argv[1]
# Duplicate ACK is idempotent after another process has reopened the DB.
assert acknowledge_outgoing_message(
    db, "server2.py", "msg-attempt-001", "peer-A")
assert load_pending_outgoing_for_peer(db, "server2.py", "peer-A") == []
conn = sqlite3.connect(db)
try:
    target = conn.execute(
        "SELECT status,attempt_count FROM lan_outbox_targets "
        "WHERE message_id=? AND peer_id=?", ("msg-attempt-001", "peer-A")
    ).fetchone()
    aggregate = conn.execute(
        "SELECT state FROM lan_outbox WHERE message_id=?", ("msg-attempt-001",)
    ).fetchone()
    assert target == ("acked", 1), target
    assert aggregate == ("delivered",), aggregate
finally:
    conn.close()
"""
            _run_child(verifier, db_path)


    def test_chat_message_claim_and_history_survive_process_restart(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_chat_module = temp_root / "chat_restart_probe.py"
            shutil.copyfile(ROOT / "chat.py", isolated_chat_module)

            producer = r"""
import importlib.util
import sys
spec = importlib.util.spec_from_file_location("chat_restart_probe", sys.argv[1])
chat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(chat)
claim = chat._claim_chat_message("sender-peer", "msg-inbox-restart-001",
                                 "inbox durable body")
assert claim is True, claim
import os
os._exit(23)
"""
            _run_child(producer, isolated_chat_module, expected_returncode=23)

            # Importing the isolated production module in a new interpreter
            # reopens its same on-disk SQLite file and rebuilds CHAT_MESSAGES.
            consumer = r"""
import importlib.util
import sys
spec = importlib.util.spec_from_file_location("chat_restart_probe", sys.argv[1])
chat = importlib.util.module_from_spec(spec)
spec.loader.exec_module(chat)
matches = [item for item in chat.CHAT_MESSAGES
           if item.get("sender") == "sender-peer"
           and item.get("content") == "inbox durable body"]
assert len(matches) == 1, chat.CHAT_MESSAGES
duplicate = chat._claim_chat_message("sender-peer", "msg-inbox-restart-001",
                                     "inbox durable body")
assert duplicate is False, duplicate
conflict = chat._claim_chat_message("sender-peer", "msg-inbox-restart-001",
                                    "different payload")
assert conflict is None, conflict
assert len([item for item in chat._load_chat_history()
            if item.get("sender") == "sender-peer"]) == 1
"""
            _run_child(consumer, isolated_chat_module)


    def test_server2_http_command_queue_restores_from_sqlite_after_restart(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_server_module = temp_root / "server2_restart_probe.py"
            shutil.copyfile(ROOT / "server2.py", isolated_server_module)

            producer = r"""
import importlib.util
import os
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
assert server.enqueue_command(
    "device-restart-01", "custom_msg", {"message": "persisted command"})
queued = server.get_pending_commands("device-restart-01")
assert len(queued) == 1, queued
assert queued[0]["payload"] == {"message": "persisted command"}, queued
import os
os._exit(23)
"""
            _run_child(producer, isolated_server_module, expected_returncode=23)

            consumer = r"""
import importlib.util
import os
import sqlite3
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
restored = server.get_pending_commands("device-restart-01")
assert len(restored) == 1, restored
command_id = restored[0]["id"]
assert command_id and restored[0]["type"] == "custom_msg", restored
assert restored[0]["payload"] == {"message": "persisted command"}, restored
server.process_executed_commands("device-restart-01", [command_id])
assert server.get_pending_commands("device-restart-01") == []
conn = sqlite3.connect("track_history.db")
try:
    rows = conn.execute(
        "SELECT id FROM pending_commands WHERE device_id=?",
        ("device-restart-01",)
    ).fetchall()
    assert rows == [], rows
finally:
    conn.close()
"""
            _run_child(consumer, isolated_server_module)


    def test_server2_does_not_ack_outbox_when_succeeded_feedback_was_rejected_by_terminal_state(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_server_module = temp_root / "server2_feedback_probe.py"
            shutil.copyfile(ROOT / "server2.py", isolated_server_module)
            script = r"""
import importlib.util
import json
import os
import sqlite3
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_feedback_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
server.CHAT_DEDUP_DB = os.path.join(os.getcwd(), "feedback-chat-dedup.sqlite3")
payload = server.encode_chat_http_fallback_payload(
    "msg-feedback-terminal-001", "server-peer", "Server", "body")
assert server.persist_outgoing_message(
    server.CHAT_DEDUP_DB, "server2", "server-peer",
    "msg-feedback-terminal-001", "body", ["peer-A"])
assert server.enqueue_command("peer-A", "chat_msg", payload)
command_id = server.get_pending_commands("peer-A")[0]["id"]
conn = sqlite3.connect("track_history.db")
try:
    conn.execute(
        "INSERT INTO command_feedback "
        "(command_id,device_id,action,status,detail,created_at,updated_at) "
        "VALUES(?,?,?,?,?,?,?)",
        (command_id, "peer-A", "chat_msg", "failed",
         "previous terminal result", 1.0, 1.0))
    conn.commit()
finally:
    conn.close()
# Existing terminal failed state wins over this late succeeded update.
assert server.process_command_feedback("peer-A", [{
    "command_id": command_id, "action": "chat_msg",
    "status": "succeeded", "detail": "late success"
}]) == 1
conn = sqlite3.connect("track_history.db")
try:
    feedback = conn.execute(
        "SELECT status FROM command_feedback WHERE command_id=? AND device_id=?",
        (command_id, "peer-A")).fetchone()
    pending = conn.execute(
        "SELECT id FROM pending_commands WHERE device_id=? AND action='chat_msg'",
        ("peer-A",)).fetchall()
finally:
    conn.close()
outbox = sqlite3.connect(server.CHAT_DEDUP_DB)
try:
    target = outbox.execute(
        "SELECT status FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
        ("msg-feedback-terminal-001", "peer-A")).fetchone()
finally:
    outbox.close()
assert feedback == ("failed",), feedback
assert len(pending) == 1, pending
assert target == ("pending",), target
"""
            _run_child(script, isolated_server_module)

    def test_server2_retries_chat_feedback_reconciliation_after_outbox_ack_was_unavailable(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_server_module = temp_root / "server2_feedback_retry_probe.py"
            shutil.copyfile(ROOT / "server2.py", isolated_server_module)
            script = r"""
import importlib.util
import os
import sqlite3
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_feedback_retry_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
server.CHAT_DEDUP_DB = os.path.join(os.getcwd(), "feedback-retry-chat.sqlite3")
payload = server.encode_chat_http_fallback_payload(
    "msg-feedback-retry-001", "server-peer", "Server", "retry body")
assert server.enqueue_command("peer-B", "chat_msg", payload)
command_id = server.get_pending_commands("peer-B")[0]["id"]
feedback = [{
    "command_id": command_id, "action": "chat_msg",
    "status": "accepted", "detail": "accepted"
}]
assert server.process_command_feedback("peer-B", feedback) == 1
assert len(server.get_pending_commands("peer-B")) == 1
# The accepted feedback is durable, but the matching Outbox row is not yet present.
conn = sqlite3.connect("track_history.db")
try:
    saved = conn.execute(
        "SELECT status FROM command_feedback WHERE command_id=? AND device_id=?",
        (command_id, "peer-B")).fetchone()
    assert saved == ("accepted",), saved
finally:
    conn.close()
assert server.persist_outgoing_message(
    server.CHAT_DEDUP_DB, "server2", "server-peer",
    "msg-feedback-retry-001", "retry body", ["peer-B"])
# Re-delivery of the same feedback must reconcile the ACK and retire fallback.
assert server.process_command_feedback("peer-B", feedback) == 1
assert server.get_pending_commands("peer-B") == []
outbox = sqlite3.connect(server.CHAT_DEDUP_DB)
try:
    target = outbox.execute(
        "SELECT status FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
        ("msg-feedback-retry-001", "peer-B")).fetchone()
    aggregate = outbox.execute(
        "SELECT state FROM lan_outbox WHERE message_id=?",
        ("msg-feedback-retry-001",)).fetchone()
finally:
    outbox.close()
assert target == ("acked",), target
assert aggregate == ("delivered",), aggregate
"""
            _run_child(script, isolated_server_module)


    def test_server2_inbox_claim_and_history_survive_abrupt_process_restart(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_module = temp_root / "server2_inbox_restart_probe.py"
            shutil.copyfile(ROOT / "server2.py", isolated_module)
            producer = r"""
import importlib.util
import os
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_inbox_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
assert server._claim_chat_message("sender-peer", "server2-inbox-001",
                                  "server2 durable inbox") is True
os._exit(23)
"""
            _run_child(producer, isolated_module, expected_returncode=23)
            consumer = r"""
import importlib.util
import os
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_inbox_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
rows = [row for row in server._restore_chat_history()
        if row.get("sender") == "sender-peer"
        and row.get("content") == "server2 durable inbox"]
assert len(rows) == 1, rows
assert server._claim_chat_message("sender-peer", "server2-inbox-001",
                                  "server2 durable inbox") is False
assert server._claim_chat_message("sender-peer", "server2-inbox-001",
                                  "conflicting payload") is None
assert len(server._restore_chat_history()) == 1
"""
            _run_child(consumer, isolated_module)

    def test_rescue2_inbox_claim_and_history_survive_abrupt_process_restart(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_module = temp_root / "rescue2_inbox_restart_probe.py"
            shutil.copyfile(ROOT / "rescue2.py", isolated_module)
            producer = r"""
import importlib.util
import os
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("rescue2_inbox_restart_probe", sys.argv[1])
rescue = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rescue)
assert rescue._claim_chat_message("sender-peer", "rescue2-inbox-001",
                                  "rescue2 durable inbox") is True
os._exit(23)
"""
            _run_child(producer, isolated_module, expected_returncode=23)
            consumer = r"""
import importlib.util
import os
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("rescue2_inbox_restart_probe", sys.argv[1])
rescue = importlib.util.module_from_spec(spec)
spec.loader.exec_module(rescue)
rows = [row for row in rescue._restore_chat_history()
        if row[1] == "sender-peer" and row[2] == "rescue2 durable inbox"]
assert len(rows) == 1, rows
assert rescue._claim_chat_message("sender-peer", "rescue2-inbox-001",
                                  "rescue2 durable inbox") is False
assert rescue._claim_chat_message("sender-peer", "rescue2-inbox-001",
                                  "conflicting payload") is None
assert len(rescue._restore_chat_history()) == 1
"""
            _run_child(consumer, isolated_module)

    def test_uncommitted_sqlite_transaction_is_not_recovered_after_process_exit(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            db_path = Path(temp_dir) / "uncommitted-outbox.sqlite3"
            producer = r"""
import sqlite3
import sys
db = sqlite3.connect(sys.argv[1])
db.execute("CREATE TABLE transient_work (id TEXT PRIMARY KEY, payload TEXT)")
db.execute("INSERT INTO transient_work VALUES('not-committed', 'memory-like work')")
# Deliberately exit without COMMIT; interpreter shutdown closes and rolls back.
"""
            _run_child(producer, db_path)

            consumer = r"""
import sqlite3
import sys
db = sqlite3.connect(sys.argv[1])
try:
    rows = db.execute("SELECT payload FROM transient_work WHERE id=?",
                      ("not-committed",)).fetchall()
    assert rows == [], rows
finally:
    db.close()
"""
            _run_child(consumer, db_path)



    def test_server2_chat_feedback_reconciliation_survives_process_restart(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_module = temp_root / "server2_feedback_restart_probe.py"
            shutil.copyfile(ROOT / "server2.py", isolated_module)

            producer = r"""
import importlib.util
import os
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_feedback_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
server.CHAT_DEDUP_DB = os.path.join(os.getcwd(), "feedback-restart-outbox.sqlite3")
payload = server.encode_chat_http_fallback_payload(
    "msg-feedback-restart-001", "server-peer", "Server", "restart reconcile body")
assert server.enqueue_command("peer-restart", "chat_msg", payload)
command_id = server.get_pending_commands("peer-restart")[0]["id"]
feedback = [{
    "command_id": command_id, "action": "chat_msg",
    "status": "accepted", "detail": "accepted before outbox row exists"
}]
assert server.process_command_feedback("peer-restart", feedback) == 1
assert len(server.get_pending_commands("peer-restart")) == 1
import sqlite3
conn = sqlite3.connect("track_history.db")
try:
    row = conn.execute(
        "SELECT status FROM command_feedback WHERE command_id=? AND device_id=?",
        (command_id, "peer-restart")).fetchone()
    assert row == ("accepted",), row
finally:
    conn.close()
# Crash after feedback is durable but before the matching Outbox row exists.
os._exit(23)
"""
            _run_child(producer, isolated_module, expected_returncode=23)

            consumer = r"""
import importlib.util
import os
import sqlite3
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_feedback_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
server.CHAT_DEDUP_DB = os.path.join(os.getcwd(), "feedback-restart-outbox.sqlite3")
queued = server.get_pending_commands("peer-restart")
assert len(queued) == 1, queued
command_id = queued[0]["id"]
envelope = server.decode_chat_http_fallback_payload(queued[0]["payload"])
assert envelope and envelope["message_id"] == "msg-feedback-restart-001", envelope
assert server.persist_outgoing_message(
    server.CHAT_DEDUP_DB, "server2", "server-peer",
    "msg-feedback-restart-001", "restart reconcile body", ["peer-restart"])
feedback = [{
    "command_id": command_id, "action": "chat_msg",
    "status": "accepted", "detail": "accepted before outbox row exists"
}]
# Re-delivered feedback after restart reconciles the durable Outbox ACK.
assert server.process_command_feedback("peer-restart", feedback) == 1
assert server.get_pending_commands("peer-restart") == []
conn = sqlite3.connect(server.CHAT_DEDUP_DB)
try:
    target = conn.execute(
        "SELECT status FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
        ("msg-feedback-restart-001", "peer-restart")).fetchone()
    aggregate = conn.execute(
        "SELECT state FROM lan_outbox WHERE message_id=?",
        ("msg-feedback-restart-001",)).fetchone()
finally:
    conn.close()
assert target == ("acked",), target
assert aggregate == ("delivered",), aggregate
"""
            _run_child(consumer, isolated_module)

    def test_server2_terminal_failed_feedback_cannot_ack_outbox_after_restart(self):
        import shutil

        with tempfile.TemporaryDirectory() as temp_dir:
            temp_root = Path(temp_dir)
            isolated_module = temp_root / "server2_terminal_feedback_restart_probe.py"
            shutil.copyfile(ROOT / "server2.py", isolated_module)

            producer = r"""
import importlib.util
import os
import sqlite3
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_terminal_feedback_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
server.CHAT_DEDUP_DB = os.path.join(os.getcwd(), "terminal-feedback-outbox.sqlite3")
payload = server.encode_chat_http_fallback_payload(
    "msg-terminal-restart-001", "server-peer", "Server", "terminal failure body")
assert server.persist_outgoing_message(
    server.CHAT_DEDUP_DB, "server2", "server-peer",
    "msg-terminal-restart-001", "terminal failure body", ["peer-terminal"])
assert server.enqueue_command("peer-terminal", "chat_msg", payload)
command_id = server.get_pending_commands("peer-terminal")[0]["id"]
conn = sqlite3.connect("track_history.db")
try:
    conn.execute(
        "INSERT INTO command_feedback "
        "(command_id,device_id,action,status,detail,created_at,updated_at) "
        "VALUES(?,?,?,?,?,?,?)",
        (command_id, "peer-terminal", "chat_msg", "failed",
         "terminal failure persisted", 1.0, 1.0))
    conn.commit()
finally:
    conn.close()
late_success = [{
    "command_id": command_id, "action": "chat_msg",
    "status": "succeeded", "detail": "late success must not override failed"
}]
assert server.process_command_feedback("peer-terminal", late_success) == 1
os._exit(23)
"""
            _run_child(producer, isolated_module, expected_returncode=23)

            consumer = r"""
import importlib.util
import os
import sqlite3
import sys
os.chdir(os.path.dirname(sys.argv[1]))
spec = importlib.util.spec_from_file_location("server2_terminal_feedback_restart_probe", sys.argv[1])
server = importlib.util.module_from_spec(spec)
spec.loader.exec_module(server)
server.CHAT_DEDUP_DB = os.path.join(os.getcwd(), "terminal-feedback-outbox.sqlite3")
queued = server.get_pending_commands("peer-terminal")
assert len(queued) == 1, queued
command_id = queued[0]["id"]
late_success = [{
    "command_id": command_id, "action": "chat_msg",
    "status": "succeeded", "detail": "late success must not override failed"
}]
assert server.process_command_feedback("peer-terminal", late_success) == 1
assert len(server.get_pending_commands("peer-terminal")) == 1
conn = sqlite3.connect("track_history.db")
try:
    feedback = conn.execute(
        "SELECT status FROM command_feedback WHERE command_id=? AND device_id=?",
        (command_id, "peer-terminal")).fetchone()
finally:
    conn.close()
outbox = sqlite3.connect(server.CHAT_DEDUP_DB)
try:
    target = outbox.execute(
        "SELECT status FROM lan_outbox_targets WHERE message_id=? AND peer_id=?",
        ("msg-terminal-restart-001", "peer-terminal")).fetchone()
    aggregate = outbox.execute(
        "SELECT state FROM lan_outbox WHERE message_id=?",
        ("msg-terminal-restart-001",)).fetchone()
finally:
    outbox.close()
assert feedback == ("failed",), feedback
assert target == ("pending",), target
assert aggregate == ("pending",), aggregate
"""
            _run_child(consumer, isolated_module)

if __name__ == "__main__":
    unittest.main()
