package com.example.devicefinder.diagnostics;

import android.content.Context;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.util.Arrays;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticTaskConsentStoreTest {
    private DiagnosticTaskEnvelope task(String id, String nonce) {
        char[] chars = new char[64];
        Arrays.fill(chars, 'a');
        return new DiagnosticTaskEnvelope(id, new String(chars), Arrays.asList("phone-a"),
                Arrays.asList("android.runtime"), 1800000000000L, 1800000600000L, nonce);
    }

    @Test public void requiresExplicitApprovalAndEnforcesTerminalTransitions() {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        DiagnosticTaskConsentStore store = new DiagnosticTaskConsentStore(context);
        DiagnosticTaskVerifier.Result verified01 = verified(task("task-01", repeat('A', 22)), 1800000000100L);
        String fingerprint01 = verified01.envelope.adminKeyFingerprint;
        assertTrue(verified01.replayProtected);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, store.getState(verified01.envelope.adminKeyFingerprint, verified01.envelope.taskId, 1800000000100L));
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                store.getState(fingerprint01, "task-01", 1800000000200L));
        assertEquals(Arrays.asList("task-01"), store.pendingTaskIds(fingerprint01, 1800000000200L));
        assertTrue(store.reject(fingerprint01, "task-01", 1800000000200L));
        assertFalse(store.approve(fingerprint01, "task-01", 1800000000300L));
        assertEquals(DiagnosticTaskConsentStore.State.REJECTED,
                store.getState(fingerprint01, "task-01", 1800000000300L));

        DiagnosticTaskVerifier.Result verified02 = verified(task("task-02", repeat('B', 22)), 1800000000100L);
        String fingerprint02 = verified02.envelope.adminKeyFingerprint;
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, store.getState(verified02.envelope.adminKeyFingerprint, verified02.envelope.taskId, 1800000000100L));
        assertTrue(store.approve(fingerprint02, "task-02", 1800000000200L));
        assertTrue(store.isApproved(fingerprint02, "task-02", 1800000000300L));
        assertTrue(store.cancel(fingerprint02, "task-02", 1800000000300L));
        assertFalse(store.markCompleted(fingerprint02, "task-02", 1800000000400L));
        assertEquals(DiagnosticTaskConsentStore.State.CANCELLED,
                store.getState(fingerprint02, "task-02", 1800000000400L));
    }

    @Test public void expiresAndPrunesOldPendingTasks() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        DiagnosticTaskConsentStore store = new DiagnosticTaskConsentStore(context);
        com.example.devicefinder.Rescue2AdminTrustStore trust =
                new com.example.devicefinder.Rescue2AdminTrustStore(context);
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        java.security.KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());

        DiagnosticTaskEnvelope first = new DiagnosticTaskEnvelope("task-01", fingerprint,
                Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, repeat('A', 22));
        DiagnosticTaskVerifier.Result firstVerified = verifyWith(first, pair, trust, context, 1800000000100L);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, store.getState(firstVerified.envelope.adminKeyFingerprint, firstVerified.envelope.taskId, 1800000000100L));
        assertEquals(DiagnosticTaskConsentStore.State.EXPIRED,
                store.getState(fingerprint, "task-01", 1800000600000L));

        DiagnosticTaskEnvelope second = new DiagnosticTaskEnvelope("task-01", fingerprint,
                Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000600001L, 1800001200001L, repeat('B', 22));
        DiagnosticTaskVerifier.Result secondVerified = verifyWith(second, pair, trust, context, 1800000600100L);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, store.getState(secondVerified.envelope.adminKeyFingerprint, secondVerified.envelope.taskId, 1800000600100L));
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                store.getState(fingerprint, "task-01", 1800000600200L));
    }

    private DiagnosticTaskVerifier.Result verifyWith(DiagnosticTaskEnvelope envelope,
            java.security.KeyPair pair, com.example.devicefinder.Rescue2AdminTrustStore trust,
            Context context, long now) throws Exception {
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.security.Signature signer = java.security.Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(envelope.toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return DiagnosticTaskVerifier.verifyAndRegisterPending(envelope.toJson(), signer.sign(),
                "phone-a", now, trust, new DiagnosticTaskIntakeStore(context));
    }

    private DiagnosticTaskVerifier.Result verified(DiagnosticTaskEnvelope envelope, long now) {
        // Build a test-only authenticated result through the real atomic intake verifier.
        try {
            android.content.Context context = org.robolectric.RuntimeEnvironment.getApplication();
            com.example.devicefinder.Rescue2AdminTrustStore trust =
                    new com.example.devicefinder.Rescue2AdminTrustStore(context);
            java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
            generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
            java.security.KeyPair pair = generator.generateKeyPair();
            String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
            DiagnosticTaskEnvelope signed = new DiagnosticTaskEnvelope(envelope.taskId, fingerprint,
                    envelope.targetParticipantIds, envelope.probeIds, envelope.createdAtEpochMs,
                    envelope.expiresAtEpochMs, envelope.nonce);
            byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.security.Signature signer = java.security.Signature.getInstance("SHA256withECDSA");
            signer.initSign(pair.getPrivate());
            signer.update(domain);
            signer.update(signed.toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            byte[] signature = signer.sign();
            return DiagnosticTaskVerifier.verifyAndRegisterPending(signed.toJson(), signature,
                    "phone-a", now, trust, new DiagnosticTaskIntakeStore(context));
        } catch (Exception failure) { throw new AssertionError(failure); }
    }


    @Test public void atomicIntakeRejectsAtCapacityWithoutConsumingReplay() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_task_intake.db");
        String prefsName = "rescue2_diagnostic_task_consent_v1";
        android.content.SharedPreferences prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE);
        prefs.edit().clear().commit();

        com.example.devicefinder.Rescue2AdminTrustStore trust =
                new com.example.devicefinder.Rescue2AdminTrustStore(context);
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        java.security.KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        long now = 1800000000100L, expiry = 1800000600000L;
        android.content.SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i < 64; i++)
            editor.putString("task." + fingerprint + ".occupied-" + i, "PENDING:" + expiry);
        assertTrue(editor.commit());

        DiagnosticTaskEnvelope incoming = new DiagnosticTaskEnvelope("capacity-window",
                fingerprint, Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000000000L, expiry, repeat('E', 22));
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.security.Signature signer = java.security.Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(incoming.toJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] signature = signer.sign();

        DiagnosticTaskIntakeStore intake = new DiagnosticTaskIntakeStore(context);
        DiagnosticTaskVerifier.Result rejected = DiagnosticTaskVerifier.verifyAndRegisterPending(
                incoming.toJson(), signature, "phone-a", now, trust, intake);
        assertFalse("capacity failure must reject the entire intake", rejected.accepted);
        assertEquals("REPLAYED_CAPACITY_OR_UNAVAILABLE", rejected.errorCode);
        assertNull(intake.getState(fingerprint, incoming.taskId, now));

        // Since neither replay identity nor consent was committed, freeing capacity permits retry.
        intake.close();
        context.deleteDatabase("diagnostic_task_intake.db");
        prefs.edit().clear().commit();
        DiagnosticTaskVerifier.Result retry = DiagnosticTaskVerifier.verifyAndRegisterPending(
                incoming.toJson(), signature, "phone-a", now + 1, trust,
                new DiagnosticTaskIntakeStore(context));
        assertTrue("retry after capacity is freed must succeed", retry.accepted);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                new DiagnosticTaskConsentStore(context).getState(fingerprint, incoming.taskId, now + 1));
    }

    private static String repeat(char c, int count) {
        char[] value = new char[count];
        Arrays.fill(value, c);
        return new String(value);
    }
    @Test public void concurrentSqliteFacadeInstancesOnlyOneApprovesPendingTask() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_task_intake.db");
        DiagnosticTaskVerifier.Result verified = verified(
                task("cross-instance-register", repeat('F', 22)), 1800000000100L);
        assertTrue(verified.accepted);
        DiagnosticTaskConsentStore first = new DiagnosticTaskConsentStore(context);
        DiagnosticTaskConsentStore second = new DiagnosticTaskConsentStore(context);
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(2);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Future<Boolean> a = pool.submit(() -> {
                ready.countDown(); start.await(); return first.approve(
                        verified.envelope.adminKeyFingerprint, verified.envelope.taskId, 1800000000100L);
            });
            java.util.concurrent.Future<Boolean> b = pool.submit(() -> {
                ready.countDown(); start.await(); return second.approve(
                        verified.envelope.adminKeyFingerprint, verified.envelope.taskId, 1800000000100L);
            });
            assertTrue(ready.await(3, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            boolean approvedA = a.get(3, java.util.concurrent.TimeUnit.SECONDS);
            boolean approvedB = b.get(3, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue("exactly one SQLite transition may approve a pending task", approvedA != approvedB);
            assertEquals(DiagnosticTaskConsentStore.State.APPROVED,
                    first.getState(verified.envelope.adminKeyFingerprint,
                            verified.envelope.taskId, 1800000000100L));
        } finally {
            start.countDown(); pool.shutdownNow();
        }
    }


    @Test public void atomicIntakeRejectsWhenActiveConsentCapacityIsFull() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        com.example.devicefinder.Rescue2AdminTrustStore trust =
                new com.example.devicefinder.Rescue2AdminTrustStore(context);
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        java.security.KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        long now = 1800000000100L, expiry = 1800000600000L;
        android.content.SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i < 64; i++)
            editor.putString("task." + fingerprint + ".active-" + i, "PENDING:" + expiry);
        assertTrue(editor.commit());
        DiagnosticTaskEnvelope incoming = new DiagnosticTaskEnvelope("active-overflow",
                fingerprint, Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000000000L, expiry, repeat('C', 22));
        DiagnosticTaskVerifier.Result result = verifyWith(incoming, pair, trust, context, now);
        assertFalse("the 65th active task must be rejected atomically", result.accepted);
        assertNull(new DiagnosticTaskConsentStore(context).getState(fingerprint, incoming.taskId, now));
        assertEquals(64, prefs.getAll().size());
    }

    @Test public void atomicIntakeRejectsWhenRetainedConsentCapacityIsFull() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE);
        prefs.edit().clear().commit();
        com.example.devicefinder.Rescue2AdminTrustStore trust =
                new com.example.devicefinder.Rescue2AdminTrustStore(context);
        java.security.KeyPairGenerator generator = java.security.KeyPairGenerator.getInstance("EC");
        generator.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        java.security.KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        long now = 1800000000100L, expiry = 1800000600000L;
        android.content.SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i < 256; i++)
            editor.putString("task." + fingerprint + ".retained-" + i, "REJECTED:" + expiry);
        assertTrue(editor.commit());
        DiagnosticTaskEnvelope incoming = new DiagnosticTaskEnvelope("retained-overflow",
                fingerprint, Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000000000L, expiry, repeat('D', 22));
        DiagnosticTaskVerifier.Result result = verifyWith(incoming, pair, trust, context, now);
        assertFalse("the 257th retained task must be rejected atomically", result.accepted);
        assertNull(new DiagnosticTaskConsentStore(context).getState(fingerprint, incoming.taskId, now));
        assertEquals(256, prefs.getAll().size());
    }
}
