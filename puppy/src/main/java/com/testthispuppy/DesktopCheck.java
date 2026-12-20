package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Runs an explicit Windows UI Automation scenario against a locally launched desktop app. */
public final class DesktopCheck {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration RUN_TIMEOUT = Duration.ofMinutes(3);

    private DesktopCheck() {
    }

    public static List<TestResult> run(Path scenario, Map<String, String> options, Path out) {
        List<TestResult> results = new ArrayList<>();
        if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("windows")) {
            return List.of(new TestResult("desktop", "Windows UI Automation", false,
                    "The native desktop runner is available only on Windows.", 0));
        }
        if (!options.containsKey("trust")) {
            return List.of(new TestResult("desktop", "authorize application launch", false,
                    "Desktop scenarios launch the executable named in the plan. Re-run with --trust only after reviewing that local scenario.", 0));
        }
        if (!Files.isRegularFile(scenario)) {
            return List.of(new TestResult("desktop", "read scenario", false, "Scenario file not found: " + scenario.toAbsolutePath(), 0));
        }

        try {
            Path toolRoot = locateToolRoot();
            Path runnerProject = toolRoot.resolve("desktop-runner/TestThisPuppy.DesktopRunner.csproj");
            if (!Files.isRegularFile(runnerProject)) {
                return List.of(new TestResult("desktop", "find native runner", false,
                        "The TestThisPuppy desktop runner project is missing from " + toolRoot, 0));
            }

            Files.createDirectories(out);
            Path resultsFile = out.resolve("desktop-results.json");
            Path runnerLog = out.resolve("desktop-runner.log");
            long started = System.nanoTime();
            ProcessBuilder builder = new ProcessBuilder("dotnet", "run", "--project", runnerProject.toString(), "--",
                    scenario.toAbsolutePath().toString(), resultsFile.toString())
                    .directory(toolRoot.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(runnerLog.toFile());
            builder.environment().put("DOTNET_CLI_HOME", out.resolve(".dotnet-cli").toAbsolutePath().toString());
            builder.environment().put("DOTNET_SKIP_FIRST_TIME_EXPERIENCE", "1");
            builder.environment().put("DOTNET_CLI_TELEMETRY_OPTOUT", "1");
            Process process = builder.start();

            boolean finished = process.waitFor(RUN_TIMEOUT.toSeconds(), TimeUnit.SECONDS);
            if (!finished) {
                process.destroy();
                if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly();
                results.add(new TestResult("desktop", "run native scenario", false,
                        "Timed out after " + RUN_TIMEOUT.toMinutes() + " minutes. Runner output: " + runnerLog,
                        elapsedMillis(started)));
                return results;
            }

            if (Files.isRegularFile(resultsFile)) {
                JsonNode root = JSON.readTree(Files.readString(resultsFile));
                JsonNode steps = root.path("results");
                if (steps.isArray()) {
                    for (JsonNode step : steps) {
                        results.add(new TestResult(
                                step.path("kind").asText("desktop"),
                                step.path("name").asText("desktop step"),
                                step.path("passed").asBoolean(false),
                                step.path("detail").asText("No step detail was returned."),
                                step.path("millis").asLong(0)));
                    }
                }
            }

            if (results.isEmpty() || process.exitValue() != 0 && results.stream().allMatch(TestResult::passed)) {
                String detail = Files.exists(runnerLog) ? tail(Files.readString(runnerLog), 4000) : "No runner result file was created.";
                results.add(new TestResult("desktop", "native runner", false,
                        "Runner exit code " + process.exitValue() + ". " + detail, elapsedMillis(started)));
            } else {
                results.add(new TestResult("desktop", "native runner exit", process.exitValue() == 0,
                        process.exitValue() == 0 ? "Scenario runner completed." : "Runner exit code " + process.exitValue() + "; full output is in " + runnerLog,
                        elapsedMillis(started)));
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            results.add(new TestResult("desktop", "run native scenario", false, exception.toString(), 0));
        } catch (IOException | URISyntaxException | RuntimeException exception) {
            results.add(new TestResult("desktop", "run native scenario", false, exception.toString(), 0));
        }
        return results;
    }

    private static Path locateToolRoot() throws URISyntaxException, IOException {
        String configured = System.getProperty("testthispuppy.root");
        if (configured != null && !configured.isBlank()) return Path.of(configured).toAbsolutePath();

        Path location = Path.of(DesktopCheck.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath();
        Path current = Files.isDirectory(location) ? location : location.getParent();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("desktop-runner/TestThisPuppy.DesktopRunner.csproj"))) return current;
            current = current.getParent();
        }
        throw new IOException("Could not locate the TestThisPuppy repository containing the desktop runner.");
    }

    private static long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static String tail(String text, int maxChars) {
        return text.length() <= maxChars ? text : text.substring(text.length() - maxChars);
    }
}
