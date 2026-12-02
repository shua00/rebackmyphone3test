package com.example.devicefinder;

import static org.junit.Assert.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.lang.reflect.Method;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileLoggerTest {
    @Test public void fileLogRecordsUseRealLineBreaksAndEscapeEmbeddedEventBreaks() {
        String first = FileLogger.encodeLineRecord("first event");
        String second = FileLogger.encodeLineRecord("second\ncontinued");
        String combined = first + second;

        assertEquals("first event\n", first);
        assertEquals("second\\ncontinued\n", second);
        assertEquals(2, combined.split("\n", -1).length - 1);
        assertTrue(combined.endsWith("\n"));
    }

    @Test public void peerChallengeStageFailureIsIncludedInPersistentLoggerSnapshot() throws Exception {
        TrackingService service = Robolectric.buildService(TrackingService.class).create().get();
        String challengeId = "file-log-test-" + System.nanoTime();
        Method logFailure = TrackingService.class.getDeclaredMethod(
                "logPeerChallengeStageFailure", String.class, String.class, String.class,
                String.class, String.class, long.class);
        logFailure.setAccessible(true);

        logFailure.invoke(service, challengeId, "registry", "peer-test",
                "test_failure", "path-test", 42L);

        assertTrue(FileLogger.getMemoryLogs().contains(
                "P2P peer.challenge stage_failed challenge=" + challengeId));
    }
}
