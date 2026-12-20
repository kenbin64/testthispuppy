package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class HeadlessRepairTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Test
    void previewIsNonwritingAndRejectsStaleReceiptsOrTests(@TempDir Path dir) throws Exception {
        Path root = Files.createDirectory(dir.resolve("project"));
        Path impl = root.resolve("cart.cjs"), test = root.resolve("cart.test.cjs");
        Files.writeString(impl, "module.exports = (a,b) => a;\r\n");
        Files.writeString(test, "const test=require('node:test'); const assert=require('node:assert/strict'); test('sum',()=>assert.equal(require('./cart.cjs')(2,3),5));");
        Files.writeString(root.resolve("package.json"), "{\"scripts\":{\"test\":\"node --test\"}}");
        Path request = dir.resolve("request.json"), report = dir.resolve("red.json"), proposal = dir.resolve("proposal.json");
        var req = JSON.createObjectNode().put("kind", "project").put("target", root.toString()).put("module", "node").put("trust", true);
        req.putArray("checks").add("unit").add("module");
        JSON.writeValue(request.toFile(), req);
        var red = HeadlessRun.execute(req, dir.resolve("runs"));
        org.junit.jupiter.api.Assumptions.assumeTrue(red.path("behaviorTestsExecuted").asBoolean(), "Node runtime unavailable");
        assertEquals("failed", red.path("outcome").asText());
        red.put("requestSha256", HeadlessRun.sha256(Files.readAllBytes(request)));
        JSON.writeValue(report.toFile(), red);
        var p = JSON.createObjectNode().put("incidentIndex", 0).put("file", "cart.cjs")
                .put("before", "=> a;").put("after", "=> a+b;").put("reason", "Real assertion expected 5, got 2.");
        JSON.writeValue(proposal.toFile(), p);
        byte[] original = Files.readAllBytes(impl);
        byte[] originalTest = Files.readAllBytes(test);
        Path receipt = dir.resolve("receipt.json"), result = dir.resolve("new.json");
        var tampered = red.deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) tampered.path("rows").get(0)).put("detail", "fabricated");
        JSON.writeValue(report.toFile(), tampered);
        assertThrows(java.io.IOException.class, () -> HeadlessRepair.plan(request, report, proposal));
        JSON.writeValue(report.toFile(), red);
        assertEquals(0, HeadlessRepair.run("preview", request.toString(), report.toString(), proposal.toString(), receipt.toString(), null));
        assertArrayEquals(original, Files.readAllBytes(impl));
        assertEquals("preview_only", JSON.readTree(receipt.toFile()).path("outcome").asText());
        Files.writeString(impl, "module.exports = (a,b) => a; // changed\r\n");
        assertThrows(java.io.IOException.class, () -> HeadlessRepair.run("apply-approved", request.toString(), report.toString(), proposal.toString(), receipt.toString(), result.toString()));
        assertFalse(Files.exists(result));
        assertTrue(Files.readString(impl).contains("changed"));
        Files.write(impl, original);
        p.put("file", "cart.test.cjs");
        JSON.writeValue(proposal.toFile(), p);
        assertThrows(java.io.IOException.class, () -> HeadlessRepair.plan(request, report, proposal));
        assertArrayEquals(originalTest, Files.readAllBytes(test));
        p.put("file", "../escape.cjs");
        JSON.writeValue(proposal.toFile(), p);
        assertThrows(java.io.IOException.class, () -> HeadlessRepair.plan(request, report, proposal));
        p.put("file", "cart.cjs");
        JSON.writeValue(proposal.toFile(), p);
        Files.writeString(request, JSON.writeValueAsString(req) + " ");
        assertThrows(java.io.IOException.class, () -> HeadlessRepair.plan(request, report, proposal));
    }
}
