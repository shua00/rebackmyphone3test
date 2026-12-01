package com.example.devicefinder;

import android.content.Context;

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
public class LanChatStoreDeliveredFragmentTest {
    private static final String DB_NAME = "lan_chat_delivered_fragment_test.db";
    private static final String RECEIVER = "android:receiver";
    private static final String SENDER = "android-sender";
    private Context context;
    private LanChatStore store;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.deleteDatabase(DB_NAME);
        store = new LanChatStore(context);
    }

    @After public void tearDown() {
        if (store != null) store.closeStore();
        context.deleteDatabase(DB_NAME);
    }

    @Test public void identicalCompletionProbeRecognizesInboxAndDoesNotCreatePartialSession()
            throws Exception {
        String body = repeat('z', 601);
        List<LanP2pFragments.Fragment> parts = LanP2pFragments.split(body);
        assertTrue(store.storeIncoming(RECEIVER, SENDER, "delivered-message",
                body, "sender", 1_000L, "12:00"));

        LanP2pFragments.Fragment completionProbe = parts.get(parts.size() - 1);
        assertEquals("delivered", store.storeIncomingFragment(RECEIVER, SENDER,
                "delivered-message", completionProbe.index, completionProbe.count,
                completionProbe.totalBytes, completionProbe.sha256, 1_000L,
                completionProbe.base64Data, 2_000L));
        assertTrue(store.loadIncomingFragments(RECEIVER, SENDER,
                "delivered-message", 2_000L).isEmpty());
    }

    @Test public void sameMessageIdWithDifferentBodyOrCreationTimeIsRejected() throws Exception {
        String body = repeat('a', 301);
        assertTrue(store.storeIncoming(RECEIVER, SENDER, "conflicting-message",
                body, "sender", 1_000L, "12:00"));
        LanP2pFragments.Fragment conflicting = LanP2pFragments.split(repeat('b', 301)).get(0);
        assertEquals("rejected", store.storeIncomingFragment(RECEIVER, SENDER,
                "conflicting-message", 0, 2, 301, conflicting.sha256, 1_000L,
                conflicting.base64Data, 2_000L));

        LanP2pFragments.Fragment sameBody = LanP2pFragments.split(body).get(0);
        assertEquals("rejected", store.storeIncomingFragment(RECEIVER, SENDER,
                "conflicting-message", 0, 2, 301, sameBody.sha256, 1_001L,
                sameBody.base64Data, 2_000L));
    }

    private static String repeat(char value, int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append(value);
        return out.toString();
    }
}
