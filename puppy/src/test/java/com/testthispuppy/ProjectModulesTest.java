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
}
