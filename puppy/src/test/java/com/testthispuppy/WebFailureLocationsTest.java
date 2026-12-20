package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WebFailureLocationsTest {
    @Test
    void nodeUsesTheReportedAssertionFrameInsideTheSelectedProject(@TempDir Path temporary) throws Exception {
        var root = Files.createDirectory(temporary.resolve("reviewed project"));
        var log = Files.createDirectory(temporary.resolve("logs"));
        var inside = Files.writeString(root.resolve("cart.test.cjs"), "\n\nassert.equal(2, 3);\n");
        var outside = Files.writeString(temporary.resolve("elsewhere.cjs"), "\n\nexample();\n");
        Files.writeString(log.resolve("node-test-direct.log"), "test at cart.test.cjs:1:1\n"
                + "AssertionError [ERR_ASSERTION]: expected values to be equal\n"
                + "    at unrelated (" + outside + ":3:2)\n"
                + "    at TestContext.<anonymous> (" + inside + ":3:8)\n"
                + "    at Test.run (node:internal/test_runner/test:1432:25)\n");
        var found = WebFailureLocations.inspect(root, "unit", log);
        assertEquals(List.of(new WebFailureLocations.Location(inside.toRealPath().toString(), 3, 8, "test-assertion")), found);
        assertTrue(WebFailureLocations.inspect(root, "module", log).isEmpty());
    }

    @Test
    void invalidLocationsAreOmittedAndVerifiedCompilerLocationIsKept(@TempDir Path temporary) throws Exception {
        var root = Files.createDirectory(temporary.resolve("root"));
        var log = Files.createDirectory(temporary.resolve("logs"));
        var source = Files.writeString(root.resolve("Main.cs"), "class Demo {}\n");
        Files.writeString(log.resolve("dotnet-build.log"), source + "(999,1): error CS1002: ; expected\n"
                + source + "(1,12): error CS1002: ; expected\n");
        var found = WebFailureLocations.inspect(root, "module", log);
        assertEquals(List.of(new WebFailureLocations.Location(source.toRealPath().toString(), 1, 12, "compiler")), found);
    }

    @Test
    void reportPersistsVerdictAndFindingLocationsWithoutInflatingCounts(@TempDir Path temporary) throws Exception {
        var json = new ObjectMapper();
        var verdict = json.createObjectNode().put("kind", "unit").put("attempt", 1)
                .put("source", "C:\\project\\cart.test.cjs").put("line", 8).put("column", 10).put("locationKind", "test-assertion");
        var finding = json.createObjectNode().put("kind", "finding").put("name", "Review structure")
                .put("detail", "<safe>").put("source", "C:\\project\\cart.cjs").put("line", 4);
        var counts = List.of(new TestResult("unit", "Node tests", false, "Assertion failed.", 12));
        Path data = temporary.resolve("report.json"), html = temporary.resolve("report.html");
        Reporter.write(counts, data, List.of(verdict, finding));
        Reporter.writeHtml(counts, html, List.of(verdict, finding));
        var report = json.readTree(data.toFile());
        assertEquals(1, report.path("failed").asInt());
        assertEquals(1, report.path("results").size());
        assertEquals(8, report.path("results").get(0).path("line").asInt());
        assertEquals(1, report.path("findings").size());
        String human = Files.readString(html);
        assertTrue(human.contains("cart.test.cjs:8:10"));
        assertTrue(human.contains("not the implementation cause"));
        assertTrue(human.contains("cart.cjs:4"));
        assertTrue(human.contains("&lt;safe&gt;"));
    }
}
