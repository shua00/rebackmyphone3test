package com.example.devicefinder;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import android.content.SharedPreferences;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceCommandRecoveryTest {
    public static class CountingChatService extends TrackingService {
        int chatInboxCalls;

        @Override
        boolean persistIncomingLanChat(String senderId, String messageId, String body,
                                        String displayName) {
            chatInboxCalls++;
            return true;
        }
    }


    public static class FaultInjectingPreferenceService extends TrackingService {
        static final AtomicInteger cloudLogSideEffects = new AtomicInteger();
        volatile boolean failFeedbackCommit;
        volatile boolean crashOnExecutedIdsApply;

        @Override
        public SharedPreferences getSharedPreferences(String name, int mode) {
            SharedPreferences delegate = super.getSharedPreferences(name, mode);
            if (!"device_finder_prefs".equals(name)) return delegate;
            return (SharedPreferences) Proxy.newProxyInstance(
                    SharedPreferences.class.getClassLoader(),
                    new Class<?>[]{SharedPreferences.class},
                    (proxy, method, args) -> {
                        if (!"edit".equals(method.getName())) {
                            return method.invoke(delegate, args);
                        }
                        SharedPreferences.Editor editor = delegate.edit();
                        boolean[] feedbackWrite = {false};
                        boolean[] executedIdsWrite = {false};
                        return Proxy.newProxyInstance(
                                SharedPreferences.Editor.class.getClassLoader(),
                                new Class<?>[]{SharedPreferences.Editor.class},
                                (editorProxy, editorMethod, editorArgs) -> {
                                    if ("putString".equals(editorMethod.getName())
                                            && editorArgs != null && editorArgs.length >= 2) {
                                        String key = String.valueOf(editorArgs[0]);
                                        if ("command_feedback_v1".equals(key)) feedbackWrite[0] = true;
                                        if ("executed_cmd_ids".equals(key)) executedIdsWrite[0] = true;
                                    }
                                    if ("putBoolean".equals(editorMethod.getName())
                                            && editorArgs != null && editorArgs.length >= 2
                                            && "enable_cloud_log".equals(String.valueOf(editorArgs[0]))) {
                                        cloudLogSideEffects.incrementAndGet();
                                    }
                                    if ("commit".equals(editorMethod.getName())
                                            && failFeedbackCommit && feedbackWrite[0]) {
                                        return false;
                                    }
                                    if ("apply".equals(editorMethod.getName())
                                            && crashOnExecutedIdsApply && executedIdsWrite[0]) {
                                        crashOnExecutedIdsApply = false;
                                        throw new AssertionError("simulated process death before executed IDs commit");
                                    }
                                    Object result = editorMethod.invoke(editor, editorArgs);
                                    return result == editor ? editorProxy : result;
                                });
                    });
        }
    }

    private static void seedExecutingFeedback(TrackingService service, String commandId,
                                              String action) throws Exception {
        JSONObject item = new JSONObject();
        item.put("command_id", commandId);
        item.put("action", action);
        item.put("status", "executing");
        item.put("detail", "test: process interrupted while executing");
        item.put("updated_at", 1700000000000L);
        JSONArray rows = new JSONArray().put(item);
        service.getSharedPreferences("device_finder_prefs", 0).edit()
                .putString("command_feedback_v1", rows.toString()).commit();
    }

    private static void parsePending(TrackingService service, String commandId,
                                     String action, String payload) throws Exception {
        JSONObject command = new JSONObject();
        command.put("id", commandId);
        command.put("type", action);
        command.put("payload", payload);
        JSONObject response = new JSONObject();
        response.put("pending_commands", new JSONArray().put(command));
        Method parse = TrackingService.class.getDeclaredMethod("parseResponse", JSONObject.class);
        parse.setAccessible(true);
        parse.invoke(service, response);
    }

    private static String feedbackStatus(TrackingService service, String commandId)
            throws Exception {
        Method method = TrackingService.class.getDeclaredMethod(
                "getCommandFeedbackStatus", String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, commandId);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> executedIds(TrackingService service) throws Exception {
        Method method = TrackingService.class.getDeclaredMethod("loadExecutedCmdIds");
        method.setAccessible(true);
        return (Set<String>) method.invoke(service);
    }

    @Test
    public void interruptedNonChatCommandBecomesUncertainAndIsNotReplayedAfterServiceRestart()
            throws Exception {
        String commandId = "cmd-nonchat-restart-001";
        ServiceController<TrackingService> first =
                Robolectric.buildService(TrackingService.class).create();
        seedExecutingFeedback(first.get(), commandId, "set_cloud_log");
        first.destroy();

        ServiceController<TrackingService> restarted =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService service = restarted.get();
        parsePending(service, commandId, "set_cloud_log", "1");

        assertEquals("uncertain", feedbackStatus(service, commandId));
        assertFalse("uncertain command must not replay its side effect",
                service.getSharedPreferences("device_finder_prefs", 0)
                        .getBoolean("enable_cloud_log", false));
        assertTrue(executedIds(service).contains(commandId));

        // A further poll must remain suppressed by the persisted uncertain state.
        parsePending(service, commandId, "set_cloud_log", "1");
        assertEquals("uncertain", feedbackStatus(service, commandId));
        assertFalse(service.getSharedPreferences("device_finder_prefs", 0)
                .getBoolean("enable_cloud_log", false));
        restarted.destroy();

        ServiceController<TrackingService> afterSecondRestart =
                Robolectric.buildService(TrackingService.class).create();
        TrackingService secondRestartService = afterSecondRestart.get();
        parsePending(secondRestartService, commandId, "set_cloud_log", "1");
        assertEquals("uncertain", feedbackStatus(secondRestartService, commandId));
        assertFalse(secondRestartService.getSharedPreferences("device_finder_prefs", 0)
                .getBoolean("enable_cloud_log", false));
        afterSecondRestart.destroy();
    }


    @Test
    public void failedExecutingFeedbackCommitCanPermitDuplicateNonChatSideEffectAfterCrash()
            throws Exception {
        String commandId = "cmd-commit-failure-001";
        FaultInjectingPreferenceService.cloudLogSideEffects.set(0);
        ServiceController<FaultInjectingPreferenceService> first =
                Robolectric.buildService(FaultInjectingPreferenceService.class).create();
        FaultInjectingPreferenceService interrupted = first.get();
        interrupted.failFeedbackCommit = true;
        interrupted.crashOnExecutedIdsApply = true;

        boolean simulatedCrash = false;
        try {
            parsePending(interrupted, commandId, "set_cloud_log", "1");
        } catch (InvocationTargetException expected) {
            simulatedCrash = expected.getCause() instanceof AssertionError;
        }
        assertTrue("test must stop after side effect but before executedIds persistence",
                simulatedCrash);
        assertEquals("first process executed the side effect once", 1,
                FaultInjectingPreferenceService.cloudLogSideEffects.get());
        interrupted.failFeedbackCommit = false;
        interrupted.crashOnExecutedIdsApply = false;
        first.destroy();

        ServiceController<FaultInjectingPreferenceService> restarted =
                Robolectric.buildService(FaultInjectingPreferenceService.class).create();
        FaultInjectingPreferenceService recovered = restarted.get();
        parsePending(recovered, commandId, "set_cloud_log", "1");

        assertEquals("missing durable executing/accepted feedback permits a second dispatch",
                2, FaultInjectingPreferenceService.cloudLogSideEffects.get());
        assertEquals("accepted", feedbackStatus(recovered, commandId));
        restarted.destroy();
    }

    @Test
    public void interruptedChatFallbackReplaysThroughStableInboxIdentityOnlyOnce()
            throws Exception {
        String commandId = "cmd-chat-restart-001";
        ServiceController<TrackingService> first =
                Robolectric.buildService(TrackingService.class).create();
        seedExecutingFeedback(first.get(), commandId, "chat_msg");
        first.destroy();

        ServiceController<CountingChatService> restarted =
                Robolectric.buildService(CountingChatService.class).create();
        CountingChatService service = restarted.get();
        JSONObject fallback = new JSONObject();
        fallback.put("transport", "lan-p2p-v2");
        fallback.put("message_id", "chat-message-restart-001");
        fallback.put("sender_peer_id", "server-peer");
        fallback.put("display_name", "Server");
        fallback.put("body", "replay-safe chat");
        parsePending(service, commandId, "chat_msg", fallback.toString());

        assertEquals(1, service.chatInboxCalls);
        assertEquals("accepted", feedbackStatus(service, commandId));
        assertTrue(executedIds(service).contains(commandId));

        // A duplicate poll after accepted feedback must not enter the Inbox again.
        parsePending(service, commandId, "chat_msg", fallback.toString());
        assertEquals(1, service.chatInboxCalls);
        assertEquals("accepted", feedbackStatus(service, commandId));
        restarted.destroy();

        ServiceController<CountingChatService> afterSecondRestart =
                Robolectric.buildService(CountingChatService.class).create();
        CountingChatService secondRestartService = afterSecondRestart.get();
        parsePending(secondRestartService, commandId, "chat_msg", fallback.toString());
        assertEquals("accepted", feedbackStatus(secondRestartService, commandId));
        assertEquals("persisted accepted feedback must suppress replay after another restart",
                0, secondRestartService.chatInboxCalls);
        afterSecondRestart.destroy();
    }
}
