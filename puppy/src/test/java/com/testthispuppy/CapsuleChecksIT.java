package com.testthispuppy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Explicit local Docker integration: select CapsuleChecksIT in Maven to run. */
class CapsuleChecksIT {
    @Test void realDockerDemoChecksOwnedApiMockHitsAndThrowawayDatabase(@TempDir Path root) throws Exception {
        var config=CapsuleChecksTest.demo().put("postgres",true);
        Files.writeString(root.resolve("fixture.sql"), "CREATE TABLE test_fixture (id integer primary key);");
        config.put("schema","fixture.sql");
        Path output = System.getProperty("ttp.capsule.evidence") != null
                ? Path.of(System.getProperty("ttp.capsule.evidence")) : root.resolve("reports");
        var green = CapsuleChecks.run(CapsuleChecks.parse(config,root),output.resolve("green"));
        assertEquals(7, green.size(), green.toString());
        assertTrue(green.stream().allMatch(TestResult::passed), green.toString());
        assertTrue(green.stream().anyMatch(r -> r.kind().equals("isolation")));
        assertEquals(3, green.stream().filter(r -> r.kind().equals("http")).count());
        assertTrue(green.stream().anyMatch(r -> r.kind().equals("database")));
        assertTrue(green.stream().anyMatch(r -> r.kind().equals("mock")));

        ((ObjectNode) config.path("contract").path("mockHits").get(0)).put("count",2);
        var red = CapsuleChecks.run(CapsuleChecks.parse(config,root),output.resolve("red"));
        assertTrue(red.stream().anyMatch(r -> r.kind().equals("mock") && !r.passed()
                && r.detail().contains("Observed 1; expected 2.")),red.toString());
        assertTrue(red.stream().filter(r -> r.kind().equals("http")).allMatch(TestResult::passed));
        assertTrue(red.stream().anyMatch(r -> r.kind().equals("cleanup") && r.passed()));
        try (var files = Files.walk(output)) {
            assertTrue(files.noneMatch(file -> List.of("contract.json","schema.sql").contains(file.getFileName().toString())),
                    "Transient capsule fixtures should not be left in the reports.");
        }
    }

}
