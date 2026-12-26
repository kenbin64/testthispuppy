package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class HeadlessRunTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void refusesEmptyUntrustedAndRemoteTargetsBeforeCreatingRun(@TempDir Path root) throws Exception {
        Path runs = root.resolve("runs");
        var empty = JSON.createObjectNode().put("kind", "snippet").put("code", "   ");
        assertEquals("No code to test.", assertThrows(IllegalArgumentException.class,
                () -> HeadlessRun.execute(empty, runs)).getMessage());
        Path app = Files.createDirectory(root.resolve("app"));
        Files.writeString(app.resolve("app.js"), "throw new Error('must not run')");
        var project = JSON.createObjectNode().put("kind", "project").put("target", app.toString());
        assertThrows(IllegalArgumentException.class, () -> HeadlessRun.execute(project, runs));
        assertThrows(IllegalArgumentException.class, () -> HeadlessRun.execute(JSON.createObjectNode().put("kind", "site"), runs));
        assertFalse(Files.exists(runs));
    }

    @Test void sourceOnlyProjectIsNotBehavioralPassAndExportsEvidence(@TempDir Path root) throws Exception {
        Path app = Files.createDirectory(root.resolve("app"));
        Files.writeString(app.resolve("Demo.java"), "class Demo {}");
        var request = JSON.createObjectNode().put("kind", "project").put("target", app.toString());
        request.putArray("checks").add("quality");
        var result = HeadlessRun.execute(request, root.resolve("runs"));
        assertEquals(3, result.path("exitCode").asInt());
        assertEquals("incomplete", result.path("outcome").asText());
        assertFalse(result.path("behaviorTestsExecuted").asBoolean());
        assertTrue(Files.isRegularFile(Path.of(result.path("reports").path("report.json").asText())));
        assertEquals(1, result.path("protocolVersion").asInt());
    }

    @Test void neverOverwritesResultAndWritesStructuredValidationError(@TempDir Path root) throws Exception {
        Path req = root.resolve("request.json");
        Files.writeString(req, "{\"kind\":\"snippet\",\"code\":\"  \"}");
        Path output = root.resolve("result.json");
        assertEquals(2, HeadlessRun.run(req.toString(), output.toString()));
        assertEquals("No code to test.", JSON.readTree(output.toFile()).path("error").asText());
        byte[] before = Files.readAllBytes(output);
        assertThrows(java.nio.file.FileAlreadyExistsException.class, () -> HeadlessRun.run(req.toString(), output.toString()));
        assertArrayEquals(before, Files.readAllBytes(output));
    }
    @Test void confirmedBehaviorAndFailurePrecedenceComeOnlyFromEvidence() {
        var report = JSON.createObjectNode().put("passed", 1).put("failed", 1).put("skipped", 1);
        var rows = report.putArray("rows");
        rows.addObject().put("kind", "unit").put("check", "unit").put("status", "fail")
                .set("executionEvidence", ExecutionEvidence.legacy("unit", false, "crash").json());
        rows.addObject().put("kind", "skip").put("check", "unit").put("status", "skip")
                .set("executionEvidence", ExecutionEvidence.legacy("skip", true, "blocked").json());
        var verdict = HeadlessRun.verdict(report, "project", true, 2);
        assertEquals(1, verdict.path("exitCode").asInt());
        assertFalse(verdict.path("behaviorTestsExecuted").asBoolean());
        rows.addObject().put("kind", "unit-assertion").put("check", "unit").put("status", "pass")
                .set("executionEvidence", ExecutionEvidence.legacy("unit-assertion", true, "observed").json());
        assertTrue(HeadlessRun.verdict(report, "project", true, 0).path("behaviorTestsExecuted").asBoolean());
    }
}
