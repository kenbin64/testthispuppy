package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

class SourceTestPlannerTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PYTHON = ModuleProcess.WINDOWS ? "python" : "python3";

    @Test
    void draftsNamedCasesWithoutImportingSourceOrProducingExpectedAnswers(@TempDir Path dir) throws Exception {
        requirePython(dir);
        Path input = Files.writeString(dir.resolve("input.py"), """
                raise RuntimeError("this must never run in planning")
                def price(qty: int, *, item: str) -> int:
                    if qty < 1:
                        raise ValueError("quantity")
                    return qty * 6
                """);
        Path out = dir.resolve("out");
        assertTrue(SourceTestPlanner.run(input, out).getFirst().passed());
        var json = JSON.readTree(out.resolve("source-test-draft.json").toFile());
        var kinds = new java.util.HashSet<String>();
        for (var test : json.path("cases")) {
            kinds.add(test.path("kind").asText());
            assertFalse(test.path("approved").asBoolean());
            assertTrue(test.path("expected").isNull());
            assertTrue(test.path("kwargs").has("item"));
        }
        assertTrue(kinds.containsAll(List.of("happy", "edge", "invalid", "exception")));
        assertFalse(SourceTestPlanner.generate(out.resolve("source-test-draft.json"), out).getFirst().passed());
        assertFalse(Files.exists(out.resolve("test_generated_puppy.py")));
    }

    @Test
    void generatedUnittestsUseOnlyHumanSuppliedExpectations(@TempDir Path dir) throws Exception {
        requirePython(dir);
        Path input = Files.writeString(dir.resolve("input.py"), """
                def price(qty: int) -> int:
                    if qty < 1:
                        raise ValueError("quantity")
                    return qty * 6
                """);
        Path out = dir.resolve("out");
        assertTrue(SourceTestPlanner.run(input, out).getFirst().passed());
        Path draft = out.resolve("source-test-draft.json");
        var json = JSON.readTree(draft.toFile());
        ObjectNode happy = null;
        for (var test : json.path("cases")) {
            var item = (ObjectNode) test;
            if (item.path("kind").asText().equals("happy")) {
                happy = item;
                item.put("approved", true).putObject("expected").put("returns", 12);
            } else if (item.path("kind").asText().equals("exception")) {
                item.put("approved", true).putObject("expected").put("raises", "ValueError");
            }
        }
        assertNotNull(happy);
        JSON.writeValue(draft.toFile(), json);
        assertTrue(SourceTestPlanner.generate(draft, out).getFirst().passed());
        Path executable = out.resolve("test_generated_puppy.py");
        var passing = ModuleProcess.run(dir, out, "pass", List.of(PYTHON, "-B", executable.toString()));
        assertTrue(passing.ok(), passing.output());
        assertTrue(passing.output().contains("Ran 2 tests"), passing.output());
        happy.putObject("expected").put("returns", 99);
        JSON.writeValue(draft.toFile(), json);
        assertTrue(SourceTestPlanner.generate(draft, out).getFirst().passed());
        var failing = ModuleProcess.run(dir, out, "fail", List.of(PYTHON, "-B", executable.toString()));
        assertFalse(failing.ok());
        assertTrue(failing.output().contains("12 != 99"), failing.output());
    }
    private static void requirePython(Path dir) throws Exception {
        var python = ModuleProcess.run(dir, dir, "python-version",
                List.of(PYTHON, "-I", "-S", "-c", "import sys; sys.exit(sys.version_info < (3, 9))"));
        Assumptions.assumeTrue(python.ok(), "Optional Python 3.9+ runtime is unavailable.");
    }
}
