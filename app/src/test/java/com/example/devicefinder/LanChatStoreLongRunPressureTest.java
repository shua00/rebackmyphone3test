package com.example.devicefinder;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Scale-oriented persistence tests for TS-DB-06.
 *
 * These tests measure database growth and query/recovery behavior under a bounded,
 * repeatable workload. They deliberately do not define a production retention policy.
 * Timings are diagnostic measurements, not device-performance acceptance thresholds.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanChatStoreLongRunPressureTest {
    private static final String DB_NAME = "lan_p2p_delivery.db";
    private static final int OUTBOX_HISTORY_ROWS = 600;
    private static final int INBOX_HISTORY_ROWS = 800;
    private static final int PEER_ROWS = 300;

    private Context context;
    private LanChatStore store;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB_NAME);
        store = new LanChatStore(context);
    }

    @After
    public void tearDown() {
        if (store != null) {
            store.closeStore();
            store = null;
        }
        context.deleteDatabase(DB_NAME);
    }

    @Test
    public void outboxHistoryGrowthAndExplicitCleanupPreservePendingRows() {
        long started = System.nanoTime();
        long base = System.currentTimeMillis();
        SQLiteDatabase db = store.getWritableDatabase();
        for (int i = 0; i < OUTBOX_HISTORY_ROWS; i++) {
            String id = String.format(java.util.Locale.US, "pressure-outbox-%04d", i);
            assertTrue("enqueue " + id, store.enqueueWithRecipientSnapshot(id, "desktop-peer", "history-body", base + i,
                    Collections.singletonMap("android-pressure-target",
                            new InetSocketAddress("192.0.2.10", 8888))));
            db.execSQL("UPDATE lan_outbox SET state='delivered' WHERE message_id=?",
                    new Object[]{id});
        }
        assertTrue(store.enqueueWithRecipientSnapshot("pressure-outbox-pending", "desktop-peer",
                "must-survive", base + 10_000L, Collections.singletonMap("android-pressure-target",
                        new InetSocketAddress("192.0.2.10", 8888))));

        long insertElapsedMs = TimeUnitNanos.toMillis(System.nanoTime() - started);
        long queryStarted = System.nanoTime();
        List<LanChatStore.DeliverySummary> summaries = store.loadRecentDeliverySummaries(20);
        long queryElapsedMs = TimeUnitNanos.toMillis(System.nanoTime() - queryStarted);
        assertEquals(20, summaries.size());
        assertEquals(OUTBOX_HISTORY_ROWS + 1, countRows(db, "lan_outbox"));

        long pagesBefore = pragmaLong(db, "page_count");
        long freeBefore = pragmaLong(db, "freelist_count");
        long fileBytesBefore = databaseFile().length();

        long cleanupStarted = System.nanoTime();
        assertEquals(OUTBOX_HISTORY_ROWS, store.clearTerminalOutboxRecords());
        long cleanupElapsedMs = TimeUnitNanos.toMillis(System.nanoTime() - cleanupStarted);
        assertEquals(1, countRows(db, "lan_outbox"));
        assertEquals(1, countRows(db, "lan_outbox_targets"));
        Cursor pending = db.rawQuery("SELECT state,body FROM lan_outbox WHERE message_id=?",
                new String[]{"pressure-outbox-pending"});
        try {
            assertTrue(pending.moveToFirst());
            assertFalse("pending row must not be terminally cleaned",
                    "delivered".equals(pending.getString(0)) || "expired".equals(pending.getString(0)));
            assertEquals("must-survive", pending.getString(1));
        } finally {
            pending.close();
        }

        System.out.println("TS-DB-06 OUTBOX rows=" + (OUTBOX_HISTORY_ROWS + 1)
                + " insert_ms=" + insertElapsedMs
                + " summary20_ms=" + queryElapsedMs
                + " cleanup_ms=" + cleanupElapsedMs
                + " pages_before=" + pagesBefore
                + " freelist_before=" + freeBefore
                + " file_bytes_before=" + fileBytesBefore
                + " pages_after=" + pragmaLong(db, "page_count")
                + " freelist_after=" + pragmaLong(db, "freelist_count")
                + " file_bytes_after=" + databaseFile().length());
    }

    @Test
    public void inboxHistoryGrowthRetainsDeduplicationAndRestartRecovery() {
        long started = System.nanoTime();
        long now = System.currentTimeMillis();
        for (int i = 0; i < INBOX_HISTORY_ROWS; i++) {
            String id = String.format(java.util.Locale.US, "pressure-inbox-%04d", i);
            assertTrue("store inbox " + id, store.storeIncoming(
                    "android-pressure", "desktop-peer", id, "body-" + i,
                    "Desktop", now + i, "12:00:00"));
            assertTrue("display marker " + id, store.markIncomingDisplayed(
                    "android-pressure", "desktop-peer", id));
        }
        long writeElapsedMs = TimeUnitNanos.toMillis(System.nanoTime() - started);
        SQLiteDatabase db = store.getWritableDatabase();
        assertEquals(INBOX_HISTORY_ROWS, countRows(db, "lan_inbox"));

        long queryStarted = System.nanoTime();
        assertEquals(0, store.loadUndisplayedIncoming("android-pressure", 200).size());
        long displayedQueryElapsedMs = TimeUnitNanos.toMillis(System.nanoTime() - queryStarted);

        String stableId = "pressure-inbox-0000";
        assertTrue(store.storeIncoming("android-pressure", "desktop-peer", stableId,
                "body-0", "Desktop", now, "12:00:00"));
        assertFalse(store.storeIncoming("android-pressure", "desktop-peer", stableId,
                "tampered-body", "Desktop", now, "12:00:00"));

        long pagesBeforeRestart = pragmaLong(db, "page_count");
        long fileBytesBeforeRestart = databaseFile().length();
        store.closeStore();
        store = new LanChatStore(context);

        assertEquals(INBOX_HISTORY_ROWS, countRows(store.getReadableDatabase(), "lan_inbox"));
        assertTrue(store.isIncomingDisplayed("android-pressure", "desktop-peer", stableId));
        assertEquals(0, store.loadUndisplayedIncoming("android-pressure", 200).size());

        System.out.println("TS-DB-06 INBOX rows=" + INBOX_HISTORY_ROWS
                + " write_and_project_ms=" + writeElapsedMs
                + " undisplayed_query_ms=" + displayedQueryElapsedMs
                + " pages_before_restart=" + pagesBeforeRestart
                + " file_bytes_before_restart=" + fileBytesBeforeRestart
                + " reopen_verified=true");
    }

    @Test
    public void peerHistoryGrowthUpdatesExistingIdentityWithoutDuplicatingRows() {
        long started = System.nanoTime();
        long now = System.currentTimeMillis();
        for (int i = 0; i < PEER_ROWS; i++) {
            String peerId = String.format(java.util.Locale.US, "android-pressure-%04d", i);
            assertTrue("upsert " + peerId, store.upsertPeer(
                    peerId, "android", "device-finder", "wifi:test",
                    "192.0.2." + ((i % 200) + 1), 8888, now + i, now + i + 120_000L,
                    "path-fingerprint", 7L, "listener-instance"));
        }
        long insertElapsedMs = TimeUnitNanos.toMillis(System.nanoTime() - started);
        assertTrue(store.upsertPeer("android-pressure-0000", "android", "device-finder",
                "wifi:test", "192.0.2.10", 8888, now + 50_000L, now + 170_000L,
                "path-fingerprint", 7L, "listener-instance"));

        SQLiteDatabase db = store.getReadableDatabase();
        assertEquals(PEER_ROWS, countRows(db, "lan_peers"));
        assertEquals(PEER_ROWS, store.loadKnownPeers().size());
        System.out.println("TS-DB-06 PEERS rows=" + PEER_ROWS
                + " upsert_ms=" + insertElapsedMs
                + " route_query_rows=" + store.loadKnownPeers().size()
                + " pages=" + pragmaLong(db, "page_count")
                + " file_bytes=" + databaseFile().length());
    }

    @Test
    public void fragmentExpiryIsAppliedOnNextReadAndRemainsBounded() {
        long now = 1_000L;
        LanP2pFragments.Fragment fixture;
        try {
            // Use the production protocol encoder so Base64, byte length, fragment count,
            // and SHA-256 metadata are guaranteed to describe the same valid payload.
            StringBuilder payload = new StringBuilder(LanP2pFragments.RAW_FRAGMENT_BYTES + 1);
            for (int i = 0; i <= LanP2pFragments.RAW_FRAGMENT_BYTES; i++) {
                payload.append('x');
            }
            // More than one fragment ensures the first persisted fragment is "stored",
            // not "complete", while retaining a valid production-generated fixture.
            fixture = LanP2pFragments.split(payload.toString()).get(0);
        } catch (Exception failure) {
            throw new AssertionError("Unable to create canonical fragment fixture", failure);
        }

        for (int i = 0; i < LanChatStore.MAX_FRAGMENT_SESSIONS; i++) {
            String id = "pressure-fragment-" + i;
            assertEquals("stored", store.storeIncomingFragment(
                    "android-pressure", "desktop-peer", id, fixture.index, fixture.count,
                    fixture.totalBytes, fixture.sha256, now, fixture.base64Data, now));
        }
        assertEquals(LanChatStore.MAX_FRAGMENT_SESSIONS,
                countRows(store.getReadableDatabase(), "lan_chat_fragment_sessions"));
        assertEquals("rejected", store.storeIncomingFragment(
                "android-pressure", "desktop-peer", "pressure-fragment-overflow",
                fixture.index, fixture.count, fixture.totalBytes, fixture.sha256,
                now, fixture.base64Data, now));

        long expiry = now + 30L * 60L * 1000L;
        assertTrue(store.loadIncomingFragments("android-pressure", "desktop-peer",
                "pressure-fragment-0", expiry + 1L).isEmpty());
        assertEquals(0, countRows(store.getReadableDatabase(), "lan_chat_fragment_sessions"));
        assertEquals(0, countRows(store.getReadableDatabase(), "lan_chat_fragments"));
    }

    private File databaseFile() {
        return context.getDatabasePath(DB_NAME);
    }

    private static int countRows(SQLiteDatabase db, String table) {
        Cursor cursor = db.rawQuery("SELECT COUNT(*) FROM " + table, null);
        try {
            return cursor.moveToFirst() ? cursor.getInt(0) : -1;
        } finally {
            cursor.close();
        }
    }

    private static long pragmaLong(SQLiteDatabase db, String pragma) {
        Cursor cursor = db.rawQuery("PRAGMA " + pragma, null);
        try {
            return cursor.moveToFirst() ? cursor.getLong(0) : -1L;
        } finally {
            cursor.close();
        }
    }

    private static final class TimeUnitNanos {
        private static long toMillis(long nanos) {
            return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(nanos);
        }
    }
}
