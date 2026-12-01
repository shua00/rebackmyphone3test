package com.example.devicefinder.diagnostics;

import android.content.Context;
import com.example.devicefinder.Rescue2AdminTrustStore;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticTaskVerifierTest {
    @Test public void verifiesSignatureExpiryAndExactTargetBeforeAccepting() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        Rescue2AdminTrustStore store = new Rescue2AdminTrustStore(context);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        String fingerprint = store.trustP256PublicKey(pair.getPublic().getEncoded());
        DiagnosticTaskEnvelope task = new DiagnosticTaskEnvelope("task-01", fingerprint,
                Arrays.asList("phone-a", "phone-b"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, "AAAAAAAAAAAAAAAAAAAAAA");
        String json = task.toJson();
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(json.getBytes(StandardCharsets.UTF_8));
        byte[] signature = signer.sign();

        assertTrue("createdAt is inclusive",
                DiagnosticTaskVerifier.verify(json, signature, "phone-a",
                        1800000000000L, store).accepted);
        assertTrue("expiresAt-1 is inclusive",
                DiagnosticTaskVerifier.verify(json, signature, "phone-a",
                        1800000599999L, store).accepted);
        assertEquals("TASK_EXPIRED", DiagnosticTaskVerifier.verify(json, signature,
                "phone-a", 1799999999999L, store).errorCode);
        assertEquals("TASK_EXPIRED", DiagnosticTaskVerifier.verify(json, signature,
                "phone-a", 1800000600000L, store).errorCode);
        assertTrue(DiagnosticTaskVerifier.verify(json, signature, "phone-a",
                1800000000100L, store).accepted);
        assertEquals("WRONG_TARGET", DiagnosticTaskVerifier.verify(json, signature,
                "phone-c", 1800000000100L, store).errorCode);
        assertEquals("TASK_EXPIRED", DiagnosticTaskVerifier.verify(json, signature,
                "phone-a", 1800000600000L, store).errorCode);
        assertEquals("INVALID_SIGNATURE", DiagnosticTaskVerifier.verify(json, new byte[]{1},
                "phone-a", 1800000000100L, store).errorCode);
        assertEquals("NON_CANONICAL_TASK", DiagnosticTaskVerifier.verify(json + " ",
                signature, "phone-a", 1800000000100L, store).errorCode);
        assertEquals("MALFORMED_TASK", DiagnosticTaskVerifier.verify("{", signature,
                "phone-a", 1800000000100L, store).errorCode);
        DiagnosticTaskReplayStore replay = new DiagnosticTaskReplayStore(context);
        assertTrue(DiagnosticTaskVerifier.verifyAndConsume(json, signature, "phone-a",
                1800000000100L, store, replay).accepted);
        assertEquals("REPLAYED_OR_UNAVAILABLE", DiagnosticTaskVerifier.verifyAndConsume(
                json, signature, "phone-a", 1800000000200L, store,
                new DiagnosticTaskReplayStore(context)).errorCode);
    }
    @Test public void atomicVerifierIntakeCreatesPendingAndRejectsReplayTogether() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_task_intake.db");
        context.getSharedPreferences("rescue2_diagnostic_task_replay_v1", Context.MODE_PRIVATE)
                .edit().clear().commit();
        context.getSharedPreferences("rescue2_diagnostic_task_consent_v1", Context.MODE_PRIVATE)
                .edit().clear().commit();
        Rescue2AdminTrustStore trust = new Rescue2AdminTrustStore(context);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        long now = 1800000000100L;
        DiagnosticTaskEnvelope task = new DiagnosticTaskEnvelope("atomic-intake", fingerprint,
                Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, "BBBBBBBBBBBBBBBBBBBBBB");
        String json = task.toJson();
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(json.getBytes(StandardCharsets.UTF_8));
        byte[] signature = signer.sign();
        DiagnosticTaskIntakeStore intake = new DiagnosticTaskIntakeStore(context);
        DiagnosticTaskVerifier.Result accepted = DiagnosticTaskVerifier.verifyAndRegisterPending(
                json, signature, "phone-a", now, trust, intake);
        assertTrue(accepted.errorCode, accepted.accepted && accepted.replayProtected);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING,
                intake.getState(fingerprint, task.taskId, now));
        DiagnosticTaskVerifier.Result replay = DiagnosticTaskVerifier.verifyAndRegisterPending(
                json, signature, "phone-a", now + 1, trust, intake);
        assertFalse(replay.accepted);
        assertEquals("REPLAYED_CAPACITY_OR_UNAVAILABLE", replay.errorCode);
        assertEquals(2, intake.replayEntryCount());
        assertEquals(1, intake.consentEntryCount());
        intake.close();
    }

}
