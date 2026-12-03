package com.example.devicefinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileLoggerUploadSnapshotTest {

    @Test
    public void successfulClearDeletesOnlySealedSnapshotAndPreservesNewActiveLog() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        File archived = new File(dir, "device_log_2026-12-03.txt");
        write(active, "before upload\n");
        write(archived, "previous archive\n");

        FileLogger.UploadSnapshot snapshot = FileLogger.createUploadSnapshot(context);
        try {
            List<File> snapshotFiles = snapshot.getFiles();
            assertEquals(2, snapshotFiles.size());
            for (File sealed : snapshotFiles) {
                assertTrue(sealed.isFile());
                assertTrue(sealed.getName().startsWith("device_log_upload_"));
                assertTrue(snapshot.getDisplayName(sealed).equals("device_log.txt")
                        || snapshot.getDisplayName(sealed).equals("device_log_2026-12-03.txt"));
            }

            // A log append after snapshot sealing must land in a fresh active file.
            write(active, "arrived during upload\n");
            int deleted = FileLogger.finishUploadSnapshot(snapshot, true);

            assertEquals(2, deleted);
            assertTrue("new active log must survive successful upload cleanup", active.isFile());
            assertEquals("arrived during upload\n", read(active));
            for (File sealed : snapshotFiles) {
                assertFalse("only the uploaded snapshot should be deleted", sealed.exists());
            }
        } finally {
            FileLogger.releaseUploadSnapshot(snapshot);
        }
    }

    @Test
    public void nonClearingUploadKeepsSealedSnapshotForFutureRetry() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "retain this log\n");

        FileLogger.UploadSnapshot snapshot = FileLogger.createUploadSnapshot(context);
        try {
            List<File> snapshotFiles = snapshot.getFiles();
            assertEquals(1, snapshotFiles.size());
            File sealed = snapshotFiles.get(0);

            FileLogger.finishUploadSnapshot(snapshot, false);

            assertTrue("clearAfter=false must retain the uploaded source snapshot", sealed.isFile());
            assertFalse("the writable active path is rotated away", active.exists());
            assertEquals("retain this log\n", read(sealed));
        } finally {
            FileLogger.releaseUploadSnapshot(snapshot);
        }
    }

    @Test
    public void concurrentUploadSnapshotIsRejectedUntilPreviousAttemptReleasesLease() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "one upload at a time\n");

        FileLogger.UploadSnapshot first = FileLogger.createUploadSnapshot(context);
        try {
            try {
                FileLogger.createUploadSnapshot(context);
                fail("overlapping upload snapshot must be rejected");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("already active"));
            }
        } finally {
            FileLogger.releaseUploadSnapshot(first);
        }

        FileLogger.UploadSnapshot retry = FileLogger.createUploadSnapshot(context);
        try {
            assertEquals(1, retry.getFiles().size());
            assertTrue(retry.getFiles().get(0).isFile());
        } finally {
            FileLogger.releaseUploadSnapshot(retry);
        }
    }

    @Test
    public void retentionCleanupDoesNotDeleteSnapshotWhileUploadLeaseIsActive() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "old log being uploaded\n");

        FileLogger.UploadSnapshot snapshot = FileLogger.createUploadSnapshot(context);
        try {
            File sealed = snapshot.getFiles().get(0);
            sealed.setLastModified(System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000);

            java.lang.reflect.Method cleanup = FileLogger.class.getDeclaredMethod("cleanOldLogs", File.class);
            cleanup.setAccessible(true);
            cleanup.invoke(null, dir);

            assertTrue("retention cleanup must not remove a snapshot owned by an active upload", sealed.isFile());
        } finally {
            FileLogger.releaseUploadSnapshot(snapshot);
        }
    }

    @Test
    public void repeatedFailedUploadRetriesDoNotGrowSnapshotFileName() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "retain this log across repeated failures\n");

        FileLogger.UploadSnapshot snapshot = FileLogger.createUploadSnapshot(context);
        try {
            assertEquals(1, snapshot.getFiles().size());
            File retained = snapshot.getFiles().get(0);
            String stableName = retained.getName();
            String stableDisplayName = snapshot.getDisplayName(retained);

            // Simulate repeated failed attempts: release without deleting, then retry.
            for (int attempt = 0; attempt < 8; attempt++) {
                FileLogger.releaseUploadSnapshot(snapshot);
                snapshot = FileLogger.createUploadSnapshot(context);
                assertEquals(1, snapshot.getFiles().size());
                retained = snapshot.getFiles().get(0);
                assertEquals("retry must reuse the already sealed file", stableName, retained.getName());
                assertEquals("retry must preserve the original display name", stableDisplayName, snapshot.getDisplayName(retained));
                assertTrue("retained log must remain available after each retry", retained.isFile());
            }
        } finally {
            FileLogger.releaseUploadSnapshot(snapshot);
        }
    }
    @Test
    public void failedSealRollsBackEarlierRenamesAndPreservesPreviouslySealedSnapshot() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);

        File previous = new File(dir, "device_log_2026-12-01.txt");
        write(previous, "previous retained snapshot\\n");
        FileLogger.UploadSnapshot priorSnapshot = FileLogger.createUploadSnapshot(context);
        File priorSealed = priorSnapshot.getFiles().get(0);
        String priorSealedName = priorSealed.getName();
        FileLogger.releaseUploadSnapshot(priorSnapshot);

        File archived = new File(dir, "device_log_2026-12-02.txt");
        File active = new File(dir, "device_log.txt");
        write(archived, "first file must roll back\\n");
        write(active, "second file forces seal failure\\n");

        int[] renameCalls = {0};
        try {
            FileLogger.createUploadSnapshot(context, (source, target) -> {
                int call = ++renameCalls[0];
                if (call == 2) return false;
                return source.renameTo(target);
            });
            fail("second file rename failure must abort snapshot creation");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("unable to seal log file"));
        }

        assertEquals("first rename, second rename failure, then rollback", 3, renameCalls[0]);
        assertTrue("first file must be restored by successful rollback", archived.isFile());
        assertTrue("file whose rename failed must remain at its original path", active.isFile());
        assertTrue("previously retained snapshot must remain untouched", priorSealed.isFile());
        assertEquals("first file must retain its contents", "first file must roll back\\n", read(archived));
        assertEquals("second file must retain its contents", "second file forces seal failure\\n", read(active));
        assertEquals("only the pre-existing snapshot should remain sealed", 1, uploadSnapshots(dir).length);
        assertEquals(priorSealedName, uploadSnapshots(dir)[0].getName());
    }

    @Test
    public void failedRollbackLeavesNewlySealedFileRecoverableOnNextSnapshotAttempt() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);

        File previous = new File(dir, "device_log_2026-12-01.txt");
        write(previous, "previous retained snapshot\\n");
        FileLogger.UploadSnapshot priorSnapshot = FileLogger.createUploadSnapshot(context);
        File priorSealed = priorSnapshot.getFiles().get(0);
        FileLogger.releaseUploadSnapshot(priorSnapshot);

        File archived = new File(dir, "device_log_2026-12-02.txt");
        File active = new File(dir, "device_log.txt");
        write(archived, "partially sealed but recoverable\\n");
        write(active, "still at original path\\n");

        int[] renameCalls = {0};
        try {
            FileLogger.createUploadSnapshot(context, (source, target) -> {
                int call = ++renameCalls[0];
                if (call == 2 || call == 3) return false;
                return source.renameTo(target);
            });
            fail("second file rename failure must abort snapshot creation");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("unable to seal log file"));
        }

        assertEquals("first rename, second rename failure, then failed rollback", 3, renameCalls[0]);
        assertFalse("failed rollback means the first original path stays absent", archived.exists());
        assertTrue("failed rollback must leave the sealed file intact", readUploadSnapshots(dir)
                .stream().anyMatch(file -> readUnchecked(file).equals("partially sealed but recoverable\\n")));
        assertTrue("file whose rename failed remains at its original path", active.isFile());
        assertTrue("previous snapshot remains untouched", priorSealed.isFile());

        FileLogger.UploadSnapshot recovered = FileLogger.createUploadSnapshot(context);
        try {
            assertEquals("retry must rediscover prior, partially sealed, and active logs", 3, recovered.getFiles().size());
            assertTrue(recovered.getFiles().stream().anyMatch(file ->
                    readUnchecked(file).equals("previous retained snapshot\\n")));
            assertTrue(recovered.getFiles().stream().anyMatch(file ->
                    readUnchecked(file).equals("partially sealed but recoverable\\n")));
            assertTrue(recovered.getFiles().stream().anyMatch(file ->
                    readUnchecked(file).equals("still at original path\\n")));
        } finally {
            FileLogger.releaseUploadSnapshot(recovered);
        }
    }

    private static File[] uploadSnapshots(File dir) {
        File[] files = dir.listFiles((d, name) ->
                name.startsWith("device_log_upload_") && name.endsWith(".txt"));
        return files == null ? new File[0] : files;
    }

    private static List<File> readUploadSnapshots(File dir) {
        return java.util.Arrays.asList(uploadSnapshots(dir));
    }

    private static String readUnchecked(File file) {
        try {
            return read(file);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private static void clearTestLogs(File dir) {
        File[] files = dir.listFiles((d, name) ->
                name.equals("device_log.txt")
                        || (name.startsWith("device_log_") && name.endsWith(".txt")));
        if (files == null) return;
        for (File file : files) file.delete();
    }

    private static void write(File file, String text) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file, true)) {
            output.write(text.getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
    }

    private static String read(File file) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }
}
