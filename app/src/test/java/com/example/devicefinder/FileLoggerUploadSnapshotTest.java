package com.example.devicefinder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class FileLoggerUploadSnapshotTest {

    @Test
    public void successfulClearDeletesOnlySealedSnapshotAndPreservesNewActiveLog() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertNotNull(dir);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        File archived = new File(dir, "device_log_2026-12-03.txt");
        write(active, "before upload\n");
        write(archived, "previous archive\n");

        FileLogger.UploadSnapshot snapshot = FileLogger.createUploadSnapshot(context);
        List<File> snapshotFiles = snapshot.getFiles();
        assertEquals(2, snapshotFiles.size());
        for (File sealed : snapshotFiles) {
            assertTrue(sealed.isFile());
            assertTrue(sealed.getName().startsWith("device_log_upload_"));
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
    }

    @Test
    public void nonClearingUploadKeepsSealedSnapshotForFutureRetry() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertNotNull(dir);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "retain this log\n");

        FileLogger.UploadSnapshot snapshot = FileLogger.createUploadSnapshot(context);
        List<File> snapshotFiles = snapshot.getFiles();
        assertEquals(1, snapshotFiles.size());
        File sealed = snapshotFiles.get(0);

        FileLogger.finishUploadSnapshot(snapshot, false);

        assertTrue("clearAfter=false must retain the uploaded source snapshot", sealed.isFile());
        assertFalse("the writable active path is rotated away", active.exists());
        assertEquals("retain this log\n", read(sealed));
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
