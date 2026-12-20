package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class WebRunChecksTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void evaluatesOnlySelectedChecksAndRequiresBooleanTrust(@TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve("pyproject.toml"), "");
        var form = JSON.createObjectNode().put("kind", "project").put("target", folder.toString())
                .put("repeat", 2).put("expected", "a human description").put("trust", "true");
        form.putArray("checks").add("unit").add("expected");
        var request = WebRunChecks.request(form, null);
        assertEquals(2, request.repeat());
        assertFalse(request.trust());
        assertEquals("a human description", request.expected());
        assertEquals("skip", WebRunChecks.run(request, "unit", folder.resolve("check")).results().getFirst().kind());
        form.put("repeat", 11);
        assertThrows(IllegalArgumentException.class, () -> WebRunChecks.request(form, null));
    }

    @Test
    void folderQualityPinpointsAndFixesOneVerifiedLineOnly(@TempDir Path folder) throws Exception {
        Path target = folder.resolve("Demo.java");
        String original = "class Demo {\r\n\tvoid okay() {}  \r\n\tvoid nice() {}\r\n}\r\n";
        Files.writeString(target, original);
        var form = JSON.createObjectNode().put("kind", "project").put("target", folder.toString());
        form.putArray("checks").add("quality");
        var result = WebRunChecks.run(WebRunChecks.request(form, null), "quality", folder.resolve("reports"));
        var hint = result.findings().stream().filter(row -> row.edit() != null && row.line() == 2).findFirst().orElseThrow();
        assertEquals(target.toRealPath(), hint.reviewedPath());
        assertEquals(original, Files.readString(target));
        SourceQuality.applyLine(folder, hint.edit(), hint.line());
        assertEquals(original.replace("\tvoid okay() {}  ", "    void okay() {}"), Files.readString(target));
        assertThrows(java.io.IOException.class, () -> SourceQuality.applyLine(folder, hint.edit(), hint.line()));
    }
    @Test
    void preflightRejectsBlankAndDependencyOnlyInputs(@TempDir Path folder) throws Exception {
        var project = JSON.createObjectNode().put("kind", "project").put("target", folder.toString());
        var req = WebRunChecks.request(project, null);
        assertEquals("No code to test.", assertThrows(IllegalArgumentException.class,
                () -> WebRunChecks.requireCode(req, "")).getMessage());
        Files.writeString(folder.resolve("package.json"), "{}");
        Path deps = Files.createDirectory(folder.resolve("node_modules"));
        Files.writeString(deps.resolve("dependency.js"), "module.exports = 1;");
        Path blank = folder.resolve("blank.js");
        Files.writeString(blank, " \n\t");
        assertThrows(IllegalArgumentException.class, () -> WebRunChecks.requireCode(req, ""));
        var file = WebRunChecks.request(JSON.createObjectNode().put("kind", "file").put("target", blank.toString()), null);
        assertThrows(IllegalArgumentException.class, () -> WebRunChecks.requireCode(file, ""));
        assertThrows(IllegalArgumentException.class, () -> WebRunChecks.requireCode(
                WebRunChecks.request(JSON.createObjectNode().put("kind", "snippet"), null), " \n"));
        Files.writeString(blank, "const value = 1;");
        assertDoesNotThrow(() -> WebRunChecks.requireCode(req, ""));
        assertDoesNotThrow(() -> WebRunChecks.requireCode(file, ""));
    }
    @Test
    void staticEvidenceDistinguishesPotentialDefectFromParserError(@TempDir Path folder) throws Exception {
        var heuristic = new CodeCheck.Issue("bugs", "A.java", 7, 2, "A rule", "Potential bug", "Context matters", "");
        var rows = WebRunChecks.staticVerdicts(java.util.List.of(heuristic), java.util.List.of("bugs"), 1);
        assertEquals("review", rows.getLast().kind());
        assertTrue(rows.getLast().detail().contains("Ambiguous - check code"));
        var syntax = new CodeCheck.Issue("syntax", "A.java", 2, 0, "Parser", "Unexpected token", "", "");
        var invalid = WebRunChecks.staticVerdicts(java.util.List.of(syntax), java.util.List.of("bugs"), 1);
        assertFalse(invalid.getFirst().passed());
        assertEquals("skip", invalid.getLast().kind());
        var report = folder.resolve("report.json");
        Reporter.write(rows, report);
        var json = JSON.readTree(report.toFile());
        assertEquals(1, json.path("passed").asInt());
        assertEquals(0, json.path("failed").asInt());
        assertEquals(1, json.path("review").asInt());
        assertEquals("review", json.path("results").get(1).path("status").asText());
        Reporter.writeHtml(rows, folder.resolve("report.html"));
        assertTrue(Files.readString(folder.resolve("report.html")).contains("need review"));
    }
    @Test
    void parserProvenMissingSemicolonCanBePreviewedWithoutClaimingOriginalSyntaxPass(@TempDir Path folder) throws Exception {
        Path source=folder.resolve("Demo.java");
        Files.writeString(source,"class Demo {\n    int f() {\n        return 42\n    }\n}\n");
        var form=JSON.createObjectNode().put("kind","file").put("target",source.toString());
        form.putArray("checks").add("quality");
        var q=WebRunChecks.run(WebRunChecks.request(form,null),"quality",folder.resolve("before"));
        assertTrue(q.results().stream().anyMatch(r -> !r.passed()),"original syntax must fail");
        var fix=q.findings().stream().filter(f->f.name().equals("VerifiedMissingSemicolon")).findFirst().orElseThrow();
        assertNotNull(fix.edit());
        assertFalse(Files.readString(source).contains("return 42;"));
        SourceQuality.applyLine(folder,fix.edit(),fix.line());
        assertTrue(Files.readString(source).contains("return 42;"));
        var after=WebRunChecks.run(WebRunChecks.request(form,null),"quality",folder.resolve("after"));
        assertTrue(after.results().stream().allMatch(TestResult::passed));
    }
}
