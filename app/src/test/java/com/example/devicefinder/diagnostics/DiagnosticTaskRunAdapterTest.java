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
import java.util.Collections;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
public class DiagnosticTaskRunAdapterTest {
    private static DiagnosticExecutor.TestCase test(String id) {
        return new DiagnosticExecutor.TestCase(id, new DiagnosticExecutor.Probe() {
            @Override public boolean isSupported() { return true; }
            @Override public java.util.Map<String, Long> execute() {
                return Collections.singletonMap("ok", 1L);
            }
        });
    }

    @Test public void selectsOnlyExplicitRegisteredProbeIds() {
        java.util.List<DiagnosticExecutor.TestCase> selected =
                DiagnosticTaskRunAdapter.selectRequestedProbes(
                        Arrays.asList(test("android.runtime"), test("lan.udp_bind")),
                        Arrays.asList("lan.udp_bind"));
        assertEquals(1, selected.size());
        assertEquals("lan.udp_bind", selected.get(0).id);
        try {
            DiagnosticTaskRunAdapter.selectRequestedProbes(
                    Arrays.asList(test("android.runtime")), Arrays.asList("shell.exec"));
            fail("unregistered shell operation accepted");
        } catch (SecurityException expected) { }
    }

    @Test public void executionRequiresConsentAndPersistsDiagnosticHistory() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        Rescue2AdminTrustStore trust = new Rescue2AdminTrustStore(context);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        DiagnosticTaskEnvelope envelope = new DiagnosticTaskEnvelope("task-remote-01", fingerprint,
                Arrays.asList("phone-a"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, "AAAAAAAAAAAAAAAAAAAAAA");
        String json = envelope.toJson();
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(json.getBytes(StandardCharsets.UTF_8));
        byte[] signature = signer.sign();
        DiagnosticTaskVerifier.Result verified = DiagnosticTaskVerifier.verifyAndRegisterPending(
                json, signature, "phone-a", 1800000000100L, trust,
                new DiagnosticTaskIntakeStore(context));
        assertTrue(verified.accepted);

        DiagnosticTaskConsentStore consent = new DiagnosticTaskConsentStore(context);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, consent.getState(verified.envelope.adminKeyFingerprint, verified.envelope.taskId, 1800000000100L));
        DiagnosticRunHistoryStore history = new DiagnosticRunHistoryStore(context);
        try {
            DiagnosticTaskRunAdapter.execute(context, verified, trust, consent, history,
                    1800000000200L, null, null);
            fail("task executed without explicit consent");
        } catch (SecurityException expected) { }
        assertTrue(consent.approve(fingerprint, envelope.taskId, 1800000000200L));

        DiagnosticRun run = DiagnosticTaskRunAdapter.execute(context, verified, trust, consent, history,
                1800000000300L, null, null);
        assertEquals(1, run.cases.size());
        assertEquals(DiagnosticRun.Status.PASS, run.cases.get(0).status);
        assertNotNull(history.get(run.metadata.runId));
        assertEquals(DiagnosticTaskConsentStore.State.COMPLETED,
                consent.getState(fingerprint, envelope.taskId, 1800000000400L));
    }

    @Test public void trustRevokedAfterClaimPreventsProbeExecution() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_task_intake.db");
        Rescue2AdminTrustStore trust = new Rescue2AdminTrustStore(context);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        long now = 1800000000100L;
        DiagnosticTaskEnvelope envelope = new DiagnosticTaskEnvelope("task-trust-revoked", fingerprint,
                Arrays.asList("phone-trust"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, "DDDDDDDDDDDDDDDDDDDDDD");
        String json = envelope.toJson();
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(json.getBytes(StandardCharsets.UTF_8));
        DiagnosticTaskVerifier.Result verified = DiagnosticTaskVerifier.verifyAndRegisterPending(
                json, signer.sign(), "phone-trust", now, trust, new DiagnosticTaskIntakeStore(context));
        assertTrue(verified.accepted);

        DiagnosticTaskConsentStore consent = new DiagnosticTaskConsentStore(context);
        assertTrue(consent.approve(fingerprint, envelope.taskId, now + 1));
        DiagnosticRunHistoryStore history = new DiagnosticRunHistoryStore(context);
        java.util.concurrent.atomic.AtomicInteger trustReads = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger probeExecutions = new java.util.concurrent.atomic.AtomicInteger();
        DiagnosticExecutor.TestCase probe = new DiagnosticExecutor.TestCase(
                "android.runtime", new DiagnosticExecutor.Probe() {
            @Override public boolean isSupported() { return true; }
            @Override public java.util.Map<String, Long> execute() {
                probeExecutions.incrementAndGet();
                return Collections.singletonMap("ok", 1L);
            }
        });
        try {
            DiagnosticTaskRunAdapter.executeWithTrustCheck(context, verified, trust, consent, history,
                    now + 2, null, null, Collections.singletonList(probe),
                    new DiagnosticTaskRunAdapter.TrustCheck() {
                @Override public boolean isTrusted(String value) {
                    return trustReads.incrementAndGet() == 1;
                }
            });
            fail("revoked administrator must not start a Probe");
        } catch (SecurityException expected) {
            assertTrue(expected.getMessage().contains("revoked"));
        }
        assertEquals("initial check and post-claim check must both occur", 2, trustReads.get());
        assertEquals("Probe must not run after trust revocation", 0, probeExecutions.get());
        assertEquals(DiagnosticTaskConsentStore.State.FAILED,
                consent.getState(fingerprint, envelope.taskId, now + 3));
        history.close();
    }

    @Test public void reportRemainsSavedWhenMarkCompletedFailsAfterConsentChangesDuringProbe() throws Exception {
        Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_run_history.db");
        Rescue2AdminTrustStore trust = new Rescue2AdminTrustStore(context);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        long start = 1800000000100L;
        DiagnosticTaskEnvelope envelope = new DiagnosticTaskEnvelope("task-c10", fingerprint,
                Arrays.asList("phone-c10"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, "BBBBBBBBBBBBBBBBBBBBBB");
        String json = envelope.toJson();
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(json.getBytes(StandardCharsets.UTF_8));
        DiagnosticTaskVerifier.Result verified = DiagnosticTaskVerifier.verifyAndRegisterPending(
                json, signer.sign(), "phone-c10", start, trust,
                new DiagnosticTaskIntakeStore(context));
        assertTrue(verified.accepted);

        DiagnosticTaskConsentStore consent = new DiagnosticTaskConsentStore(context);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, consent.getState(verified.envelope.adminKeyFingerprint, verified.envelope.taskId, start));
        assertTrue(consent.approve(fingerprint, envelope.taskId, start + 1));
        DiagnosticRunHistoryStore history = new DiagnosticRunHistoryStore(context);
        DiagnosticExecutor.TestCase cancellingProbe = new DiagnosticExecutor.TestCase(
                "android.runtime", new DiagnosticExecutor.Probe() {
            @Override public boolean isSupported() { return true; }
            @Override public java.util.Map<String, Long> execute() {
                assertTrue(consent.cancel(fingerprint, envelope.taskId, start + 2));
                return Collections.singletonMap("ok", 1L);
            }
        });
        String expectedRunId = java.util.UUID.nameUUIDFromBytes((fingerprint + ":"
                + envelope.taskId).getBytes(StandardCharsets.UTF_8)).toString();
        try {
            DiagnosticTaskRunAdapter.executeWithProbes(context, verified, trust, consent, history,
                    start + 3, null, null, Collections.singletonList(cancellingProbe));
            fail("markCompleted must fail after consent was cancelled during Probe execution");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("report saved"));
        }
        assertNotNull("history report must remain persisted despite completion failure",
                history.get(expectedRunId));
        assertEquals(DiagnosticTaskConsentStore.State.CANCELLED,
                consent.getState(fingerprint, envelope.taskId, start + 4));
        history.close();
        context.deleteDatabase("diagnostic_run_history.db");
    }


    @Test public void concurrentAdapterCallsClaimApprovedTaskBeforeOnlyOneProbeStarts() throws Exception {
        final Context context = org.robolectric.RuntimeEnvironment.getApplication();
        context.deleteDatabase("diagnostic_run_history.db");
        final Rescue2AdminTrustStore trust = new Rescue2AdminTrustStore(context);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        final String fingerprint = trust.trustP256PublicKey(pair.getPublic().getEncoded());
        final long now = 1800000000300L;
        final DiagnosticTaskEnvelope envelope = new DiagnosticTaskEnvelope("task-c05-race", fingerprint,
                Arrays.asList("phone-c05"), Arrays.asList("android.runtime"),
                1800000000000L, 1800000600000L, "CCCCCCCCCCCCCCCCCCCCCC");
        String json = envelope.toJson();
        byte[] domain = "rebackmyphone3/rescue2-admin-task/v1\0".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(domain);
        signer.update(json.getBytes(StandardCharsets.UTF_8));
        DiagnosticTaskVerifier.Result verified = DiagnosticTaskVerifier.verifyAndRegisterPending(
                json, signer.sign(), "phone-c05", now, trust,
                new DiagnosticTaskIntakeStore(context));
        assertTrue(verified.accepted);

        final DiagnosticTaskConsentStore consent = new DiagnosticTaskConsentStore(context);
        assertEquals(DiagnosticTaskConsentStore.State.PENDING, consent.getState(verified.envelope.adminKeyFingerprint, verified.envelope.taskId, now));
        assertTrue(consent.approve(fingerprint, envelope.taskId, now + 1));
        final DiagnosticRunHistoryStore history = new DiagnosticRunHistoryStore(context);
        final java.util.concurrent.CountDownLatch probesEntered =
                new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.CountDownLatch releaseProbes =
                new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicInteger executions =
                new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicReference<Throwable> firstFailure =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<Throwable> secondFailure =
                new java.util.concurrent.atomic.AtomicReference<>();
        DiagnosticExecutor.TestCase blockingProbe = new DiagnosticExecutor.TestCase(
                "android.runtime", new DiagnosticExecutor.Probe() {
            @Override public boolean isSupported() { return true; }
            @Override public java.util.Map<String, Long> execute() throws Exception {
                executions.incrementAndGet();
                probesEntered.countDown();
                if (!releaseProbes.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    throw new AssertionError("test did not release concurrent probes");
                return Collections.singletonMap("ok", 1L);
            }
        });
        Runnable first = adapterCall(context, verified, trust,
                new DiagnosticTaskConsentStore(context), history, now + 2,
                blockingProbe, firstFailure);
        Runnable second = adapterCall(context, verified, trust,
                new DiagnosticTaskConsentStore(context), history, now + 2,
                blockingProbe, secondFailure);
        Thread one = new Thread(first, "c05-adapter-one");
        Thread two = new Thread(second, "c05-adapter-two");
        one.start();
        two.start();
        try {
            assertTrue("one adapter call should reach Probe",
                    probesEntered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals("only one caller may claim and execute the approved task", 1, executions.get());
        } finally {
            releaseProbes.countDown();
            one.join(5000);
            two.join(5000);
        }
        assertFalse("first adapter thread leaked", one.isAlive());
        assertFalse("second adapter thread leaked", two.isAlive());
        assertEquals(1, executions.get());
        assertTrue("exactly one adapter call should be rejected by the atomic claim",
                (firstFailure.get() == null) != (secondFailure.get() == null));
        Throwable rejected = firstFailure.get() != null ? firstFailure.get() : secondFailure.get();
        assertTrue("losing caller must receive a security rejection", rejected instanceof SecurityException);
        assertEquals(DiagnosticTaskConsentStore.State.COMPLETED,
                consent.getState(fingerprint, envelope.taskId, now + 3));
        history.close();
        context.deleteDatabase("diagnostic_run_history.db");
    }

    private static Runnable adapterCall(final Context context,
            final DiagnosticTaskVerifier.Result verified,
            final Rescue2AdminTrustStore trust,
            final DiagnosticTaskConsentStore consent,
            final DiagnosticRunHistoryStore history, final long now,
            final DiagnosticExecutor.TestCase probe,
            final java.util.concurrent.atomic.AtomicReference<Throwable> failure) {
        return new Runnable() {
            @Override public void run() {
                try {
                    DiagnosticTaskRunAdapter.executeWithProbes(context, verified, trust, consent,
                            history, now, null, null, Collections.singletonList(probe));
                } catch (Throwable problem) {
                    failure.compareAndSet(null, problem);
                }
            }
        };
    }
}
