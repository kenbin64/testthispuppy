package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

/** Demo frame recording: clearing old frames, saving screenshots, escaping captions and finishing. */
class FrameRecorderTest {

    private static WebDriver driver(byte[] screenshot) {
        return (WebDriver) Proxy.newProxyInstance(FrameRecorderTest.class.getClassLoader(),
                new Class<?>[] {WebDriver.class, TakesScreenshot.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getScreenshotAs")) {
                        return screenshot;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void recordsScreenshotsWithCaptionsClearsOldFramesAndStopsAfterFinish(@TempDir Path folder) throws Exception {
        Path frames = folder.resolve("frames");
        Files.createDirectories(frames);
        Files.writeString(frames.resolve("old.png"), "stale");
        WebDriver driver = driver(new byte[] {1, 2, 3});
        try {
            FrameRecorder.start(frames, 0);
            assertTrue(FrameRecorder.on());
            assertFalse(Files.exists(frames.resolve("old.png")), "a new recording starts from an empty folder");

            FrameRecorder.capture(driver, "first \"frame\" \\ ok");
            FrameRecorder.capture(driver, "second");
            assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(frames.resolve("frame-001.png")));

            FrameRecorder.finish();
            assertFalse(FrameRecorder.on());
            String json = Files.readString(frames.resolve("frames.json"));
            assertTrue(json.contains("\"file\": \"frame-001.png\""));
            assertTrue(json.contains("\"caption\": \"first \\\"frame\\\" \\\\ ok\""), "quotes and backslashes are escaped");
            assertTrue(json.contains("\"file\": \"frame-002.png\""));
            assertTrue(json.contains("\"caption\": \"second\""));

            FrameRecorder.capture(driver, "after finish");
            assertFalse(Files.exists(frames.resolve("frame-003.png")), "capture does nothing once finished");
        } finally {
            if (FrameRecorder.on()) {
                FrameRecorder.finish();
            }
        }
    }

    @Test
    void aMissedFrameNeverFailsTheTest(@TempDir Path folder) throws Exception {
        Path frames = folder.resolve("frames");
        FrameRecorder.start(frames, 0);
        try {
            WebDriver broken = driver(null);
            assertDoesNotThrow(() -> FrameRecorder.capture(broken, "missing"));
        } finally {
            if (FrameRecorder.on()) {
                FrameRecorder.finish();
            }
        }
        assertEquals("[\n]\n", Files.readString(frames.resolve("frames.json")), "a failed screenshot adds no frame");
    }
}
