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

import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LanChatStoreFragmentSessionTest {
    private static final String DB_NAME = "lan_chat_fragment_session_test.db";
    private static final String RECEIVER = "android:receiver";
    private static final String SENDER = "android-sender";
    private Context context;
    private LanChatStore store;

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
    }

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB_NAME);
        store = new LanChatStore(context);
    }

    @After public void tearDown() {
        if (store != null) {
            store.closeStore();
            store = null;
        }
        context.deleteDatabase(DB_NAME);
    }

    @Test public void partialFragmentsSurviveStoreReopenThenInboxCommitPrecedesCacheCleanup()
            throws Exception {
        String body = repeat('x', 901);
        List<LanP2pFragments.Fragment> fragments = LanP2pFragments.split(body);
        assertEquals(4, fragments.size());
        long createdAt = 1_000L;
        long now = 1_100L;

        assertEquals("stored", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-reopen", 2, 4, 901,
                fragments.get(0).sha256, createdAt,
                fragments.get(2).base64Data, now));
        assertEquals("stored", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-reopen", 0, 4, 901,
                fragments.get(0).sha256, createdAt,
                fragments.get(0).base64Data, now));

        store.closeStore();
        store = new LanChatStore(context);
        List<LanChatStore.IncomingFragment> partial = store.loadIncomingFragments(
                RECEIVER, SENDER, "fragment-reopen", now + 1);
        assertEquals(2, partial.size());
        assertEquals(0, partial.get(0).fragmentIndex);
        assertEquals(2, partial.get(1).fragmentIndex);

        assertEquals("stored", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-reopen", 1, 4, 901,
                fragments.get(0).sha256, createdAt,
                fragments.get(1).base64Data, now + 2));
        assertEquals("complete", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-reopen", 3, 4, 901,
                fragments.get(0).sha256, createdAt,
                fragments.get(3).base64Data, now + 3));

        List<LanChatStore.IncomingFragment> complete = store.loadIncomingFragments(
                RECEIVER, SENDER, "fragment-reopen", now + 4);
        assertEquals(4, complete.size());
        String assembled = LanP2pFragments.assemble(toFragments(complete));
        assertEquals(body, assembled);

        assertTrue(store.storeIncoming(RECEIVER, SENDER, "fragment-reopen",
                assembled, "sender", createdAt, "12:00"));
        assertTrue(store.deleteIncomingFragmentSession(
                RECEIVER, SENDER, "fragment-reopen"));
        assertTrue(store.loadIncomingFragments(
                RECEIVER, SENDER, "fragment-reopen", now + 5).isEmpty());

        Cursor inbox = store.getReadableDatabase().rawQuery(
                "SELECT body FROM lan_inbox WHERE receiver_scope=? AND sender_peer_id=? AND message_id=?",
                new String[]{RECEIVER, SENDER, "fragment-reopen"});
        try {
            assertTrue(inbox.moveToFirst());
            assertEquals(body, inbox.getString(0));
        } finally {
            inbox.close();
        }
        Cursor cached = store.getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM lan_chat_fragments WHERE receiver_scope=? AND sender_peer_id=? AND message_id=?",
                new String[]{RECEIVER, SENDER, "fragment-reopen"});
        try {
            assertTrue(cached.moveToFirst());
            assertEquals(0, cached.getInt(0));
        } finally {
            cached.close();
        }
    }

    @Test public void duplicateFragmentIsIdempotentButConflictingDataAndMetadataAreRejected()
            throws Exception {
        String body = repeat('a', 301);
        List<LanP2pFragments.Fragment> original = LanP2pFragments.split(body);
        List<LanP2pFragments.Fragment> conflicting = LanP2pFragments.split(repeat('b', 301));
        long createdAt = 2_000L;

        assertEquals("stored", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-conflict", 0, 2, 301,
                original.get(0).sha256, createdAt, original.get(0).base64Data, createdAt));
        assertEquals("duplicate", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-conflict", 0, 2, 301,
                original.get(0).sha256, createdAt, original.get(0).base64Data, createdAt + 1));
        assertEquals("rejected", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-conflict", 0, 2, 301,
                original.get(0).sha256, createdAt, conflicting.get(0).base64Data, createdAt + 2));
        assertEquals("rejected", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-conflict", 1, 2, 301,
                original.get(0).sha256, createdAt + 1, original.get(1).base64Data, createdAt + 3));
        assertEquals("rejected", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-conflict", 1, 2, 301,
                original.get(0).sha256, createdAt, "!", createdAt + 4));

        List<LanChatStore.IncomingFragment> remaining = store.loadIncomingFragments(
                RECEIVER, SENDER, "fragment-conflict", createdAt + 5);
        assertEquals(1, remaining.size());
        assertEquals(0, remaining.get(0).fragmentIndex);
        assertEquals("complete", store.storeIncomingFragment(
                RECEIVER, SENDER, "fragment-conflict", 1, 2, 301,
                original.get(0).sha256, createdAt, original.get(1).base64Data, createdAt + 6));
        assertEquals(body, LanP2pFragments.assemble(toFragments(
                store.loadIncomingFragments(RECEIVER, SENDER, "fragment-conflict", createdAt + 7))));
    }

    @Test public void fragmentSessionLimitAndTtlAreEnforced() throws Exception {
        LanP2pFragments.Fragment single = LanP2pFragments.split("a").get(0);
        long now = 10_000L;
        for (int i = 0; i < LanChatStore.MAX_FRAGMENT_SESSIONS; i++) {
            assertEquals("complete", store.storeIncomingFragment(
                    RECEIVER, SENDER, "session-" + i, 0, 1, 1,
                    single.sha256, now, single.base64Data, now));
        }
        assertEquals("rejected", store.storeIncomingFragment(
                RECEIVER, SENDER, "session-overflow", 0, 1, 1,
                single.sha256, now, single.base64Data, now));

        long expiredAt = now + LanChatStore.FRAGMENT_SESSION_TTL_MS;
        assertTrue(store.loadIncomingFragments(
                RECEIVER, SENDER, "session-0", expiredAt).isEmpty());
        assertEquals("complete", store.storeIncomingFragment(
                RECEIVER, SENDER, "session-overflow", 0, 1, 1,
                single.sha256, expiredAt, single.base64Data, expiredAt));
    }

    private static List<LanP2pFragments.Fragment> toFragments(
            List<LanChatStore.IncomingFragment> cached) {
        java.util.ArrayList<LanP2pFragments.Fragment> result = new java.util.ArrayList<>();
        for (LanChatStore.IncomingFragment part : cached) {
            result.add(new LanP2pFragments.Fragment(
                    part.fragmentIndex, part.fragmentCount, part.totalBytes,
                    part.sha256, part.base64Data));
        }
        return result;
    }
}
