package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The Windows desktop runner's refusals, which must happen before any process is launched. */
class DesktopCheckTest {
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows");

    @Test
    void refusesToLaunchWithoutTrust(@TempDir Path out) throws Exception {
        Path scenario = out.resolve("desktop.json");
        Files.writeString(scenario, "{}");
        List<TestResult> results = DesktopCheck.run(scenario, Map.of(), out);
        assertEquals(1, results.size());
        assertFalse(results.get(0).passed());
        if (WINDOWS) {
            assertEquals("authorize application launch", results.get(0).name());
            assertTrue(results.get(0).detail().contains("--trust"));
        } else {
            assertTrue(results.get(0).detail().contains("only on Windows"));
        }
    }

    @Test
    void aMissingScenarioIsReportedBeforeTheRunnerStarts(@TempDir Path out) {
        List<TestResult> results = DesktopCheck.run(out.resolve("missing.json"), Map.of("trust", "true"), out);
        assertEquals(1, results.size());
        assertFalse(results.get(0).passed());
        if (WINDOWS) {
            assertEquals("read scenario", results.get(0).name());
            assertTrue(results.get(0).detail().contains("Scenario file not found"));
        } else {
            assertTrue(results.get(0).detail().contains("only on Windows"));
        }
    }
}
