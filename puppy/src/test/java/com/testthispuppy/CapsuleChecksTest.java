package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class CapsuleChecksTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void validatesOnlyOwnedPathsAndCannedMocks(@TempDir Path root) throws Exception {
        var config = demo();
        var valid = CapsuleChecks.parse(config, root);
        assertEquals(3, valid.caseCount());
        assertEquals(1, valid.mockHitCount());
        for (String path : List.of("https://example.invalid/x", "//example.invalid/x", "/__ttp_internal_mock_counts?x=1", "/\\some")) {
            var invalid = demo();
            ((ObjectNode) invalid.path("contract").path("cases").get(0)).put("path", path);
            assertThrows(IllegalArgumentException.class, () -> CapsuleChecks.parse(invalid, root));
        }
        ((ObjectNode) config.path("contract").path("cases").get(0)).putObject("headers").put("Host", "example.invalid");
        assertThrows(IllegalArgumentException.class, () -> CapsuleChecks.parse(config, root));
    }

    @Test void trustedImageAndSchemaAreConstrainedToReviewScope(@TempDir Path root) throws Exception {
        var config = demo().put("mode", "image").put("image","owned-app:reviewed").put("postgres",true);
        var local = Files.writeString(root.resolve("fixture.sql"), "SELECT 1;");
        config.put("schema","fixture.sql");
        assertEquals(local.toRealPath(), CapsuleChecks.parse(config, root).schema());
        assertEquals("owned-app:reviewed", CapsuleChecks.parse(config, root).image());
        config.put("schema","../fixture.sql");
        assertThrows(IllegalArgumentException.class, () -> CapsuleChecks.parse(config, root));
        config.put("schema",local.toString());
        assertThrows(IllegalArgumentException.class, () -> CapsuleChecks.parse(config, root));
        config.remove("schema");
        config.put("image", "--privileged");
        assertThrows(IllegalArgumentException.class, () -> CapsuleChecks.parse(config, root));
    }

    @Test void reportWithoutIsolationAndNativeAssertionsCannotPass(@TempDir Path root) throws Exception {
        var report = JSON.createObjectNode();
        report.putArray("results").addObject().put("kind","cleanup").put("name","Cleanup")
                .put("passed",true).put("status","pass");
        var rows = CapsuleChecks.reportRows(report,CapsuleChecks.parse(demo(),root),0);
        assertTrue(rows.stream().anyMatch(r -> !r.passed()));
    }

    @Test void unavailableDockerIsAnExplicitSkipRatherThanAnAssertionPass(@TempDir Path root) throws Exception {
        var report = JSON.createObjectNode();
        report.putArray("results").addObject().put("kind","setup").put("name","Docker create")
                .put("passed",false).put("status","fail").put("detail","Error: No such image: python:3-slim");
        var rows = CapsuleChecks.reportRows(report,CapsuleChecks.parse(demo(),root),1);
        assertEquals("skip", rows.getFirst().kind());
        assertTrue(rows.stream().noneMatch(r -> r.kind().equals("http")));
    }

    static ObjectNode demo() throws Exception {
        return JSON.createObjectNode().put("mode","demo")
                .set("contract", JSON.readTree(CapsuleChecks.installedScript().resolveSibling("demo.json").toFile()));
    }
}
