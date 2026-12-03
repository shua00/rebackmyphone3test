package com.example.devicefinder;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class TrackingServiceUploadLogHttpTest {

    @Test
    public void httpSuccessClearsOnlyUploadedSnapshotAndPreservesLogWrittenDuringUpload() throws Exception {
        runUploadScenario(200, true);
    }

    @Test
    public void httpFailureRetainsSnapshotForRetry() throws Exception {
        runUploadScenario(503, false);
    }

    private static void runUploadScenario(int responseCode, boolean expectCleared) throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File dir = context.getExternalFilesDir(null);
        assertTrue(dir != null);
        clearTestLogs(dir);
        File active = new File(dir, "device_log.txt");
        write(active, "captured before upload\n");

        CountDownLatch requestBodyReceived = new CountDownLatch(1);
        CountDownLatch allowResponse = new CountDownLatch(1);
        AtomicReference<Throwable> serverFailure = new AtomicReference<>();

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            Thread serverThread = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    socket.setSoTimeout(10000);
                    BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
                    String requestLine = readLine(input);
                    assertTrue(requestLine.startsWith("POST /api/upload_log"));
                    int contentLength = -1;
                    String header;
                    while (!(header = readLine(input)).isEmpty()) {
                        if (header.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                            contentLength = Integer.parseInt(header.substring(header.indexOf(':') + 1).trim());
                        }
                    }
                    assertTrue("upload must use a fixed content length", contentLength >= 0);
                    byte[] body = readExactly(input, contentLength);
                    assertTrue("gzip request body must not be empty", body.length > 0);
                    requestBodyReceived.countDown();
                    if (!allowResponse.await(10, TimeUnit.SECONDS)) {
                        throw new AssertionError("test did not release HTTP response");
                    }
                    byte[] responseBody = responseCode == 200 ? "{}".getBytes(StandardCharsets.UTF_8) : new byte[0];
                    BufferedOutputStream output = new BufferedOutputStream(socket.getOutputStream());
                    String reason = responseCode == 200 ? "OK" : "Service Unavailable";
                    output.write(("HTTP/1.1 " + responseCode + " " + reason + "\r\n"
                            + "Content-Length: " + responseBody.length + "\r\n"
                            + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    output.write(responseBody);
                    output.flush();
                } catch (Throwable error) {
                    serverFailure.set(error);
                    requestBodyReceived.countDown();
                }
            }, "TS-DATA-02-http-test-server");
            serverThread.setDaemon(true);
            serverThread.start();

            ServiceController<TrackingService> controller =
                    Robolectric.buildService(TrackingService.class).create();
            TrackingService service = controller.get();
            Thread startup = (Thread) field(service, "startupThread");
            if (startup != null) startup.interrupt();

            try {
                Method upload = TrackingService.class.getDeclaredMethod("uploadLog", String.class, boolean.class);
                upload.setAccessible(true);
                upload.invoke(service, "http://127.0.0.1:" + server.getLocalPort(), true);

                assertTrue("upload request should reach local HTTP server",
                        requestBodyReceived.await(10, TimeUnit.SECONDS));
                if (serverFailure.get() != null) throw new AssertionError("local HTTP server failed", serverFailure.get());

                // Snapshot is sealed and the server has received its complete body.
                File[] snapshots = uploadSnapshots(dir);
                assertTrue("one sealed upload snapshot should exist while request is active", snapshots.length > 0);
                File sealed = snapshots[0];

                // Make the snapshot eligible for retention cleanup, then exercise the real FileLogger write path.
                if (expectCleared) {
                    sealed.setLastModified(System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000);
                }
                FileLogger.log(context, "TS_DATA_02_TEST", "written while upload awaits response");
                awaitFileLoggerWrites();
                assertTrue("active upload snapshot must survive FileLogger write-triggered retention cleanup", sealed.isFile());

                allowResponse.countDown();
                waitForLeaseRelease();
                assertTrue("new active log must survive upload completion", active.isFile());
                assertTrue(read(active).contains("written while upload awaits response"));

                if (expectCleared) {
                    assertFalse("HTTP 200 with clearAfter=true should remove uploaded snapshot", sealed.exists());
                } else {
                    assertTrue("non-200 response must retain uploaded snapshot for retry", sealed.isFile());
                }
                if (serverFailure.get() != null) throw new AssertionError("local HTTP server failed", serverFailure.get());
            } finally {
                allowResponse.countDown();
                controller.destroy();
                serverThread.join(10000);
            }
        }
    }

    private static String readLine(InputStream input) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int value;
        while ((value = input.read()) != -1) {
            if (value == '\n') break;
            if (value != '\r') bytes.write(value);
        }
        return bytes.toString("US-ASCII");
    }

    private static byte[] readExactly(InputStream input, int length) throws Exception {
        byte[] bytes = new byte[length];
        int offset = 0;
        while (offset < length) {
            int count = input.read(bytes, offset, length - offset);
            if (count < 0) throw new java.io.EOFException("incomplete HTTP request body");
            offset += count;
        }
        return bytes;
    }

    private static void awaitFileLoggerWrites() throws Exception {
        Field field = FileLogger.class.getDeclaredField("fileExecutor");
        field.setAccessible(true);
        ExecutorService executor = (ExecutorService) field.get(null);
        Future<?> barrier = executor.submit(() -> { });
        barrier.get(10, TimeUnit.SECONDS);
    }
    private static void waitForLeaseRelease() throws Exception {
        Field field = FileLogger.class.getDeclaredField("uploadSnapshotActive");
        field.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean lease =
                (java.util.concurrent.atomic.AtomicBoolean) field.get(null);
        long deadline = System.currentTimeMillis() + 10000;
        while (lease.get() && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertFalse("upload worker should release snapshot lease", lease.get());
    }

    private static File[] uploadSnapshots(File dir) {
        File[] files = dir.listFiles((d, name) ->
                name.startsWith("device_log_upload_") && name.endsWith(".txt"));
        return files == null ? new File[0] : files;
    }

    private static void clearTestLogs(File dir) {
        File[] files = dir.listFiles((d, name) ->
                name.equals("device_log.txt")
                        || (name.startsWith("device_log_") && name.endsWith(".txt")));
        if (files == null) return;
        for (File file : files) file.delete();
    }

    private static void write(File file, String value) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file, true)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
    }

    private static String read(File file) throws Exception {
        return new String(java.nio.file.Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
