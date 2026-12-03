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
import java.lang.reflect.Method;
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
        File active = new File(dir, "device_log.txt");
        write(active, "before upload\n");

        Object snapshot = createSnapshot(context);
        List<File> snapshotFiles = snapshotFiles(snapshot);
        assertEquals(1, snapshotFiles.size());
        File sealed = snapshotFiles.get(0);
        assertTrue(sealed.isFile());
        assertTrue(sealed.getName().startsWith("device_log_upload_"));

        // A log append after snapshot sealing must land in a fresh active file.
        write(active, "arrived during upload\n");
        finishSnapshot(snapshot, true);

        assertTrue("new active log must survive successful upload cleanup", active.isFile());
        assertEquals("arrived during upload\n", read(active));
        assertFalse("only the uploaded snapshot should be deleted", sealed.exists());
    }

    @Test
    public void unsuccessfulOrNonClearingUploadKeepsSealedSnapshot() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertNotNull(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "retain this log\n");

        Object snapshot = createSnapshot(context);
        List<File> snapshotFiles = snapshotFiles(snapshot);
        assertEquals(1, snapshotFiles.size());
        File sealed = snapshotFiles.get(0);

        finishSnapshot(snapshot, false);

        assertTrue("clearAfter=false must retain the uploaded source snapshot", sealed.isFile());
        assertTrue("the active path remains available for new writes", !active.exists());
        assertEquals("retain this log\n", read(sealed));
    }

    private static Object createSnapshot(Context context) throws Exception {
        Method method = FileLogger.class.getDeclaredMethod("createUploadSnapshot", Context.class);
        method.setAccessible(true);
        return method.invoke(null, context);
    }

    @SuppressWarnings("unchecked")
    private static List<File> snapshotFiles(Object snapshot) throws Exception {
        Method method = snapshot.getClass().getDeclaredMethod("getFiles");
        method.setAccessible(true);
        return (List<File>) method.invoke(snapshot);
    }

    private static void finishSnapshot(Object snapshot, boolean clearAfter) throws Exception {
        Method method = null;
        for (Method candidate : FileLogger.class.getDeclaredMethods()) {
            if (candidate.getName().equals("finishUploadSnapshot")
                    && candidate.getParameterTypes().length == 2) {
                method = candidate;
                break;
            }
        }
        assertNotNull("FileLogger must own snapshot finalization", method);
        method.setAccessible(true);
        method.invoke(null, snapshot, clearAfter);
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
