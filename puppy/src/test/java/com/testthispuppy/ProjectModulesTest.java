package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectModulesTest {
    @Test
    void knowsTheFiveModulesAndAliases() {
        assertEquals(ProjectModules.Module.JAVA, ProjectModules.Module.named("java"));
        assertEquals(ProjectModules.Module.DOTNET, ProjectModules.Module.named("c#"));
        assertEquals(ProjectModules.Module.PYTHON, ProjectModules.Module.named("python"));
        assertEquals(ProjectModules.Module.NODE, ProjectModules.Module.named("node.js"));
        assertEquals(ProjectModules.Module.TYPESCRIPT, ProjectModules.Module.named("ts"));
        assertThrows(IllegalArgumentException.class, () -> ProjectModules.Module.named("ruby"));
    }

    @Test
    void autoDetectsTypescriptWithoutCallingItAMixedWorkspace(@TempDir Path project) throws Exception {
        var packageJson = Files.writeString(project.resolve("package.json"), "{}");
        assertEquals(ProjectModules.Module.NODE, ProjectModules.detect(project));
        Files.writeString(project.resolve("tsconfig.json"), "{}");
        assertEquals(ProjectModules.Module.TYPESCRIPT, ProjectModules.detect(project));
        Files.writeString(project.resolve("pom.xml"), "<project/>");
        assertThrows(IllegalArgumentException.class, () -> ProjectModules.detect(project));
        assertTrue(Files.exists(packageJson));
    }

    @Test
    void detectsPythonDotnetAndJavaIndividually(@TempDir Path work) throws Exception {
        var python = Files.createDirectory(work.resolve("python"));
        Files.writeString(python.resolve("pyproject.toml"), "");
        var dotnet = Files.createDirectory(work.resolve("dotnet"));
        var csproj = Files.writeString(dotnet.resolve("Example.csproj"), "<Project/>");
        var java = Files.createDirectory(work.resolve("java"));
        Files.writeString(java.resolve("pom.xml"), "<project/>");
        assertEquals(ProjectModules.Module.PYTHON, ProjectModules.detect(python));
        assertEquals(ProjectModules.Module.DOTNET, ProjectModules.detect(dotnet));
        assertEquals(ProjectModules.Module.DOTNET, ProjectModules.detect(csproj));
        assertEquals(ProjectModules.Module.JAVA, ProjectModules.detect(java));
        assertThrows(IllegalArgumentException.class, () -> ProjectModules.detect(work));
    }

    @Test
    void refusesExecutionWithoutExplicitTrustAndWritesReport(@TempDir Path work) throws Exception {
        var project = Files.createDirectory(work.resolve("work"));
        Files.writeString(project.resolve("package.json"), "{\"scripts\":{\"test\":\"node marker.cjs\"}}");
        Files.writeString(project.resolve("marker.cjs"), "require('node:fs').writeFileSync('ran', 'yes');");
        var out = work.resolve("report");
        int status = QuickCheck.run(new String[] {"module", "node", project.toString(), "--trust", "false", "--out", out.toString()});
        assertEquals(1, status);
        assertFalse(Files.exists(project.resolve("ran")));
        assertTrue(Files.readString(out.resolve("report.json")).contains("Project module not run"));
        assertTrue(Files.isRegularFile(out.resolve("report.html")));
    }

    @Test
    void reportsMissingPrerequisiteRatherThanPassing(@TempDir Path work) throws Exception {
        assertFalse(ProjectModules.run("typescript", work, Map.of("trust", "true"), work).getFirst().passed());
        Files.writeString(work.resolve("tsconfig.json"), "{}");
        assertFalse(ProjectModules.run("typescript", work, Map.of("trust", "true"), work).getFirst().passed());
    }
    @Test
    void launcherKeepsSpacesAndArgumentBoundaries() {
        assertArrayEquals(new String[] {"module", "node", "C:/work/my app", "--trust"},
                PuppyRun.launcherArgs(Map.of("TTP_CHECK_ARGC", "4", "TTP_CHECK_ARG_0", "module",
                        "TTP_CHECK_ARG_1", "node", "TTP_CHECK_ARG_2", "C:/work/my app", "TTP_CHECK_ARG_3", "--trust")));
        assertThrows(IllegalArgumentException.class, () -> PuppyRun.launcherArgs(Map.of("TTP_CHECK_ARGC", "1")));
    }

    @Test
    void nodeTapAndSpecSummariesDistinguishExecutedTestsFromEmptyOrSkippedRuns() {
        for (String prefix : new String[]{"#", "\u2139"}) {
            assertEquals("skip", nodeOutcome(0, counters(prefix, 0, 0, 0, 0, 0, 0)).kind());
            assertEquals("skip", nodeOutcome(0, counters(prefix, 2, 0, 0, 0, 1, 1)).kind());
            assertEquals("skip", nodeOutcome(0, counters(prefix, 3, 0, 0, 0, 3, 0)).kind());
            assertEquals("skip", nodeOutcome(0, counters(prefix, 1, 0, 0, 0, 0, 1)).kind());
            var passed = nodeOutcome(0, counters(prefix, 1, 1, 0, 0, 0, 0));
            assertEquals("unit", passed.kind());
            assertTrue(passed.passed());
            assertEquals("unit", nodeOutcome(0, counters(prefix, 3, 1, 0, 0, 1, 1)).kind());
            assertFalse(nodeOutcome(1, counters(prefix, 1, 0, 1, 0, 0, 0)).passed());
            assertFalse(nodeOutcome(0, counters(prefix, 1, 0, 1, 0, 0, 0)).passed());
            assertFalse(nodeOutcome(0, counters(prefix, 1, 0, 0, 1, 0, 0)).passed());
            assertEquals("skip", nodeOutcome(0, counters(prefix, 1, 2, 0, 0, 0, 0)).kind());
        }
    }

    @Test
    void nodeSummaryAcceptsColorAndCrLfButNotUnverifiedOutput() {
        String colored = counters("\u2139", 0, 0, 0, 0, 0, 0)
                .replace("\u2139", "\033[36m\u2139\033[0m").replace("\n", "\r\n");
        assertEquals("skip", nodeOutcome(0, colored).kind());
        assertEquals("skip", nodeOutcome(0, "Done!").kind());
        assertEquals("skip", nodeOutcome(0, "# tests 1\n").kind());
        assertEquals("skip", nodeOutcome(0, counters("#", 1, 1, 0, 0, 0, 0)
                + counters("#", 0, 0, 0, 0, 0, 0)).kind());
        assertFalse(nodeOutcome(1, "Could not start runner").passed());
    }

    @Test void typedNodeEvidenceDistinguishesNativeCountsFromArbitraryScriptAndCrash() {
        var arbitrary = new ModuleProcess.Outcome(0, Path.of("native.log"), counters("#", 1, 1, 0, 0, 0, 0), 1);
        var unverified = ProjectModules.nodeTestResult(arbitrary, "npm test", false);
        assertEquals("skip", unverified.kind());
        assertFalse(unverified.executionEvidence().confirmedTestsExecuted());
        assertEquals(ExecutionEvidence.VerificationStatus.UNVERIFIED, unverified.executionEvidence().verificationStatus());
        var crash = nodeOutcome(1, "Error before testing");
        assertFalse(crash.passed());
        assertFalse(crash.executionEvidence().confirmedTestsExecuted());
        var partial = nodeOutcome(0, counters("#", 3, 1, 0, 0, 1, 1));
        assertTrue(partial.executionEvidence().confirmedTestsExecuted());
        assertEquals(ExecutionEvidence.VerificationStatus.INCOMPLETE, partial.executionEvidence().verificationStatus());
        assertEquals(1L, partial.executionEvidence().counts().skipped());
        assertEquals(1L, partial.executionEvidence().counts().todo());
    }

    @Test void preAbortedCallbackDoesNotEstablishCaseExecution() {
        String diagnostic = """
                not ok 1 - cancelled
                  ---
                  stack: |-
                    new DOMException (node:internal/per_context/domexception:76:18)
                    AbortSignal.abort (node:internal/abort_controller:299:14)
                    Object.<anonymous> (fixture.test.js:4:40)
                  ...
                1..1
                """;
        var failed = nodeOutcome(1, diagnostic + counters("#", 1, 0, 1, 0, 0, 0));
        assertFalse(failed.passed());
        assertFalse(failed.executionEvidence().confirmedTestsExecuted());
        var mixed = nodeOutcome(1, diagnostic + counters("#", 2, 1, 1, 0, 0, 0));
        assertTrue(mixed.executionEvidence().confirmedTestsExecuted());
        String spec = """
                test at fixture.test.js:4:1
                  AbortError: This operation was aborted
                      at new DOMException (node:internal/per_context/domexception:76:18)
                      at AbortSignal.abort (node:internal/abort_controller:299:14)
                      at Object.<anonymous> (fixture.test.js:4:40)
                """;
        var abortedSpec = nodeOutcome(1, counters("\u2139", 1, 0, 1, 0, 0, 0) + spec);
        assertFalse(abortedSpec.passed());
        assertFalse(abortedSpec.executionEvidence().confirmedTestsExecuted());
    }

    private static TestResult nodeOutcome(int exit, String output) {
        return ProjectModules.nodeTestResult(new ModuleProcess.Outcome(exit, Path.of("native.log"), output, 1),
                "Node tests", true);
    }

    private static String counters(String prefix, int tests, int pass, int fail, int cancelled, int skipped, int todo) {
        return "%s tests %d\n%s suites 0\n%s pass %d\n%s fail %d\n%s cancelled %d\n%s skipped %d\n%s todo %d\n"
                .formatted(prefix, tests, prefix, prefix, pass, prefix, fail, prefix, cancelled, prefix, skipped, prefix, todo);
    }
}
