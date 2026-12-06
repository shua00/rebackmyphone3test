"""Real two-process durability checks for the Python LAN P2P outbox.

These tests call the production lan_p2p_core storage functions against a temporary
SQLite database. They intentionally do not start network listeners or claim
end-to-end delivery; process A exits after durable commit and process B reopens
the same database and exercises the production recovery query.
"""
import os
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def _run_child(script, db_path):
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
    assert completed.returncode == 0, (
        "child process failed\nstdout:\n{}\nstderr:\n{}".format(
            completed.stdout, completed.stderr
        )
    )
    return completed


def test_committed_outbox_and_fixed_recipient_snapshot_survive_process_restart(tmp_path):
    db_path = tmp_path / "restart-outbox.sqlite3"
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
"""
    _run_child(producer, db_path)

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


def test_uncommitted_sqlite_transaction_is_not_recovered_after_process_exit(tmp_path):
    db_path = tmp_path / "uncommitted-outbox.sqlite3"
    producer = r"""
import sqlite3
import sys
db = sqlite3.connect(sys.argv[1])
db.execute("CREATE TABLE transient_work (id TEXT PRIMARY KEY, payload TEXT)")
db.execute("INSERT INTO transient_work VALUES('not-committed', 'memory-like work')")
# Deliberately exit without COMMIT; interpreter teardown rolls back the transaction.
"""
    _run_child(producer, db_path)

    consumer = r"""
import sqlite3
import sys
db = sqlite3.connect(sys.argv[1])
try:
    rows = db.execute("SELECT name FROM sqlite_master WHERE type='table' "
                      "AND name='transient_work'").fetchall()
    assert rows == [], rows
finally:
    db.close()
"""
    _run_child(consumer, db_path)
