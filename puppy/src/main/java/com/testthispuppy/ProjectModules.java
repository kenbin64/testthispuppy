package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Project-language adapters. They run local toolchains and share QuickCheck's reports. */
final class ProjectModules {
    private static final Set<String> EXCLUDED = Set.of(".git", ".hg", ".svn", "node_modules", "vendor",
            ".venv", "venv", "__pycache__", ".tox", ".next", ".pytest_cache", "target", "obj", "bin", "dist",
            "build", "coverage", "puppy-check");
    private static final ObjectMapper JSON = new ObjectMapper();

    private ProjectModules() {
    }

    enum Module {
        JAVA, DOTNET, PYTHON, NODE, TYPESCRIPT;

        static Module named(String name) {
            return switch (name.toLowerCase(Locale.ROOT)) {
                case "java" -> JAVA;
                case "dotnet", "csharp", "c#", ".net" -> DOTNET;
                case "python", "py" -> PYTHON;
                case "node", "nodejs", "node.js", "javascript", "js" -> NODE;
                case "typescript", "ts" -> TYPESCRIPT;
                default -> throw new IllegalArgumentException("Unknown module: " + name + ". Choose java, dotnet, python, node, typescript, or auto.");
            };
        }
    }

    static Module detect(Path root) throws IOException {
        if (!Files.isDirectory(root) && dotnetProject(root)) {
            return Module.DOTNET;
        }
        List<Module> detected = new ArrayList<>();
        if (Files.isRegularFile(root.resolve("pom.xml"))) detected.add(Module.JAVA);
        if (!dotnetFiles(root).isEmpty()) detected.add(Module.DOTNET);
        if (Files.isRegularFile(root.resolve("pyproject.toml")) || Files.isRegularFile(root.resolve("setup.cfg"))
                || Files.isRegularFile(root.resolve("setup.py")) || Files.isRegularFile(root.resolve("pytest.ini"))
                || Files.isRegularFile(root.resolve("requirements.txt")) || hasTopLevelPython(root)) detected.add(Module.PYTHON);
        if (Files.isRegularFile(root.resolve("tsconfig.json"))) detected.add(Module.TYPESCRIPT);
        else if (Files.isRegularFile(root.resolve("package.json"))) detected.add(Module.NODE);
        if (detected.size() != 1) {
            throw new IllegalArgumentException(detected.isEmpty()
                    ? "No supported project manifest found. Select a module explicitly."
                    : "Multiple project types found: " + detected + ". Choose one explicitly.");
        }
        return detected.getFirst();
    }

    static List<TestResult> run(String name, Path target, Map<String, String> options, Path out) throws Exception {
        if (!"true".equalsIgnoreCase(options.get("trust"))) {
            return List.of(failure("Project module not run", "Review the local project first, then add --trust to run its tools and tests."));
        }
        if (!Files.exists(target)) return List.of(failure("Project not found", target.toString()));
        try {
            Module module = name.equalsIgnoreCase("auto") ? detect(target) : Module.named(name);
            if (!Files.isDirectory(target) && !(module == Module.DOTNET && dotnetProject(target))) {
                return List.of(failure("Invalid project target", "Select a project folder, or a .NET solution or C# project file."));
            }
            return switch (module) {
                case JAVA -> Files.isRegularFile(target.resolve("pom.xml"))
                        ? java(target, options, out)
                        : List.of(failure("Java project", "A Maven pom.xml is required in the selected folder."));
                case DOTNET -> dotnet(target, options, out);
                case PYTHON -> python(target, options, out);
                case NODE -> node(target, options, out);
                case TYPESCRIPT -> typescript(target, options, out);
            };
        } catch (IllegalArgumentException | IOException e) {
            return List.of(failure("Could not run " + name + " module", e.getMessage()));
        }
    }

    private static List<TestResult> java(Path root, Map<String, String> options, Path out) throws Exception {
        var javaOptions = new java.util.LinkedHashMap<>(options);
        javaOptions.put("language", "java");
        return QuickCheck.project(root, javaOptions, out, true);
    }

    private static boolean hasTopLevelPython(Path root) throws IOException {
        try (var files = Files.list(root)) {
            return files.anyMatch(p -> Files.isRegularFile(p) && hasExtension(p, ".py"));
        }
    }

    private static List<Path> dotnetFiles(Path root) throws IOException {
        try (var files = Files.list(root)) {
            return files.filter(Files::isRegularFile).filter(ProjectModules::dotnetProject).sorted().toList();
        }
    }

    private static boolean dotnetProject(Path target) {
        return Files.isRegularFile(target) && hasExtension(target, ".sln", ".slnx", ".csproj");
    }

    private static Path dotnetTarget(Path target) throws IOException {
        if (!Files.isDirectory(target)) return target;
        List<Path> candidates = dotnetFiles(target);
        List<Path> solutions = candidates.stream().filter(p -> hasExtension(p, ".sln", ".slnx")).toList();
        if (!solutions.isEmpty()) candidates = solutions;
        if (candidates.size() == 1) return candidates.getFirst();
        throw new IllegalArgumentException(candidates.isEmpty()
                ? "No .sln, .slnx or .csproj found at the project root."
                : "Multiple .NET targets found; pass the specific .sln, .slnx or .csproj.");
    }

    static TestResult browserUnit(Module module, Path root, Path out) throws Exception {
        return switch (module) {
            case PYTHON -> pythonTests(root, out, pythonCommand(root), usesPytest(root) ? "pytest" : "unittest");
            case DOTNET -> dotnetTests(root, out, dotnetTarget(root), false);
            case NODE -> nodeTests(root, out, true);
            case TYPESCRIPT -> nodeTests(root, out, false);
            case JAVA -> throw new IllegalArgumentException("Use the Maven suite runner for Java.");
        };
    }

    private static List<TestResult> dotnet(Path target, Map<String, String> options, Path out) throws Exception {
        Path project = dotnetTarget(target);
        Path root = Files.isDirectory(target) ? target : target.getParent();
        List<TestResult> rows = new ArrayList<>();
        var command = new ArrayList<>(List.of("dotnet", "build", project.toString(), "--nologo"));
        if (options.containsKey("no-restore")) command.add("--no-restore");
        var build = ModuleProcess.run(root, out, "dotnet-build", command);
        rows.add(build.result("build", ".NET build"));
        if (!build.ok() || options.containsKey("no-tests")) return rows;
        rows.add(dotnetTests(root, out, project, true));
        return rows;
    }

    private static TestResult dotnetTests(Path root, Path out, Path project, boolean alreadyBuilt)
            throws IOException, InterruptedException {
        Path reports = Files.createDirectory(out.resolve("dotnet-trx"));
        var command = new ArrayList<>(List.of("dotnet", "test", project.toString(), "--no-restore",
                "--logger", "trx", "--results-directory", reports.toString()));
        if (alreadyBuilt) command.add("--no-build");
        long started = System.currentTimeMillis();
        var tests = ModuleProcess.run(root, out, "dotnet-test", command);
        var captured = NativeReportEvidence.fresh(reports, f -> f.toString().endsWith(".trx"),
                Map.of(), started, out.resolve("dotnet-evidence"), "trx");
        var counts = NativeReportEvidence.sum(captured);
        return tests.nativeResult("dotnet", ".NET test suite", counts,
                "Fresh TRX test evidence: " + captured.size() + " report(s); missing or skipped cases are incomplete.", false).withReports(captured);
    }

    private static List<TestResult> python(Path root, Map<String, String> options, Path out) throws Exception {
        String python = pythonCommand(root);
        List<TestResult> rows = new ArrayList<>();
        List<Path> sources = sources(root, ".py");
        if (sources.isEmpty()) return List.of(failure("Python syntax", "No .py files found in the selected folder."));
        Path manifest = out.resolve("python-source-files.json");
        JSON.writeValue(manifest.toFile(), sources.stream().map(Path::toString).toList());
        var syntax = ModuleProcess.run(root, out, "python-syntax",
                List.of(python, "-I", "-S", "-c", PYTHON_SYNTAX, manifest.toString()));
        rows.add(syntax.result("syntax", "Python syntax (" + sources.size() + " files)"));
        if (!syntax.ok() || options.containsKey("no-tests")) return rows;
        String runner = options.getOrDefault("python-runner", usesPytest(root) ? "pytest" : "unittest");
        if (!Set.of("pytest", "unittest").contains(runner)) {
            rows.add(failure("Python tests", "Use --python-runner pytest or --python-runner unittest."));
            return rows;
        }
        rows.add(pythonTests(root, out, python, runner));
        return rows;
    }

    private static TestResult pythonTests(Path root, Path out, String python, String runner)
            throws IOException, InterruptedException {
        Path report = out.resolve(runner.equals("pytest") ? "pytest-current.xml" : "unittest-current.json");
        List<String> command = runner.equals("pytest") ? List.of(python, "-B", "-m", "pytest", "-q",
                "--junitxml=" + report.toString())
                : List.of(python, "-B", "-c", UNITTEST_NATIVE, Files.isDirectory(root.resolve("tests")) ? "tests" : ".", report.toString());
        long started = System.currentTimeMillis();
        var tests = ModuleProcess.run(root, out, "python-tests", command);
        TestCounts counts;
        List<NativeReportEvidence.Captured> captured = List.of();
        if (runner.equals("pytest")) {
            captured = NativeReportEvidence.fresh(out, f -> f.equals(report), Map.of(), started,
                    out.resolve("pytest-evidence"), "pytest");
            counts = Set.of(0, 1, 5).contains(tests.exit()) ? NativeReportEvidence.sum(captured) : null;
            if (tests.exit() == 5 && counts == null) counts = new TestCounts(0L, 0L, 0L, 0L, null, null);
        } else {
            captured = NativeReportEvidence.fresh(out, f -> f.equals(report), Map.of(), started,
                    out.resolve("unittest-evidence"), "unittest");
            counts = NativeReportEvidence.sum(captured);
        }
        return tests.nativeResult(runner, "Python tests (" + runner + ")", counts,
                counts == null ? "No complete current Python test evidence." : "Native Python counts observed; skipped or absent cases are incomplete.",
                runner.equals("pytest") && tests.exit() == 5).withReports(captured);
    }

    // This only invokes Python's own standard-library discovery and TextTestRunner.
    // The exclusive result file records actual TestResult counters, never stdout prose.
    private static final String UNITTEST_NATIVE = """
            import json, pathlib, sys, unittest
            start, report = sys.argv[1:]
            loader = unittest.TestLoader()
            suite = loader.discover(start)
            discovered = suite.countTestCases()
            result = unittest.TextTestRunner().run(suite)
            failures = len(result.failures) + len(result.unexpectedSuccesses)
            case_errors = sum(1 for case, trace in result.errors
                if isinstance(case, unittest.TestCase) and type(case).__name__ != '_FailedTest'
                and '_callSetUp' not in trace)
            infrastructure_errors = len(result.errors) - case_errors
            skipped = len(result.skipped)
            todo = len(result.expectedFailures)
            passed = result.testsRun - failures - len(result.errors) - skipped - todo
            data = dict(discovered=discovered, passed=max(0, passed), failed=failures + case_errors,
                skipped=skipped, todo=todo, cancelled=0, infrastructureErrors=infrastructure_errors,
                complete=(infrastructure_errors == 0 and passed >= 0
                    and discovered == passed + failures + case_errors + skipped + todo))
            with pathlib.Path(report).open('x', encoding='utf-8') as f:
                json.dump(data, f)
            sys.exit(0 if result.wasSuccessful() and infrastructure_errors == 0 else 1)
            """;

    static TestCounts unittestReport(String json) {
        try {
            var data = JSON.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(json);
            for (String field : List.of("discovered", "passed", "failed", "skipped", "todo", "cancelled", "infrastructureErrors")) {
                var value = data.path(field);
                if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 0) return null;
            }
            if (!data.path("complete").isBoolean()) return null;
            long discovered = data.path("discovered").asLong(), passed = data.path("passed").asLong(),
                    failed = data.path("failed").asLong(), skipped = data.path("skipped").asLong(),
                    todo = data.path("todo").asLong(), cancelled = data.path("cancelled").asLong();
            if (!data.path("complete").asBoolean()) return new TestCounts(null, passed, failed, null, null, null);
            if (data.path("infrastructureErrors").asLong() != 0 || discovered != passed + failed + skipped + todo + cancelled) return null;
            return new TestCounts(discovered, passed, failed, skipped, todo, cancelled);
        } catch (IOException invalid) { return null; }
    }

    private static final String PYTHON_SYNTAX = """
            import json, pathlib, sys, tokenize
            failed = 0
            paths = json.loads(pathlib.Path(sys.argv[1]).read_text(encoding='utf-8'))
            for path in paths:
                try:
                    with tokenize.open(path) as source:
                        compile(source.read(), path, 'exec')
                except (SyntaxError, UnicodeError, OSError) as exc:
                    print(f'{path}: {exc}', file=sys.stderr)
                    failed += 1
            print(f'{len(paths) - failed}/{len(paths)} Python files parsed')
            sys.exit(bool(failed))
            """;

    private static String pythonCommand(Path root) {
        for (String name : List.of(".venv", "venv")) {
            Path interpreter = root.resolve(name).resolve(ModuleProcess.WINDOWS ? "Scripts/python.exe" : "bin/python");
            if (Files.isRegularFile(interpreter)) return interpreter.toString();
        }
        return ModuleProcess.WINDOWS ? "python" : "python3";
    }

    private static boolean usesPytest(Path root) throws IOException {
        if (Files.isRegularFile(root.resolve("pytest.ini"))) return true;
        for (String name : List.of("pyproject.toml", "setup.cfg", "tox.ini")) {
            Path config = root.resolve(name);
            if (Files.isRegularFile(config) && Files.readString(config).lines().anyMatch(line ->
                    Set.of("[tool.pytest.ini_options]", "[tool.pytest]", "[tool.pytest.native]", "[pytest]", "[testenv:pytest]")
                            .contains(line.strip()))) return true;
        }
        return false;
    }

    private static List<TestResult> node(Path root, Map<String, String> options, Path out) throws Exception {
        if (!Files.isRegularFile(root.resolve("package.json"))) {
            return List.of(failure("Node.js project", "A package.json is required in the selected folder."));
        }
        List<Path> javascript = sources(root, ".js", ".mjs", ".cjs");
        List<TestResult> rows = new ArrayList<>();
        if (javascript.isEmpty()) return List.of(failure("Node.js syntax", "No .js, .mjs or .cjs files found in the selected folder."));
        Path manifest = out.resolve("node-source-files.json");
        JSON.writeValue(manifest.toFile(), javascript.stream().map(Path::toString).toList());
        var syntax = ModuleProcess.run(root, out, "node-syntax",
                List.of("node", "-e", NODE_SYNTAX, manifest.toString()));
        rows.add(syntax.result("syntax", "Node.js syntax (" + javascript.size() + " files)"));
        if (syntax.ok() && !options.containsKey("no-tests")) rows.add(nodeTests(root, out, true));
        return rows;
    }

    private static final String NODE_SYNTAX = """
            const fs = require('node:fs');
            const { spawnSync } = require('node:child_process');
            const files = JSON.parse(fs.readFileSync(process.argv[1], 'utf8'));
            let failed = 0;
            for (const file of files) {
                const r = spawnSync(process.execPath, ['--check', file], { stdio: 'inherit' });
                if (r.error) console.error(r.error.message);
                if (r.status !== 0) failed++;
            }
            console.log((files.length - failed) + '/' + files.length + ' JavaScript files parsed');
            process.exitCode = failed ? 1 : 0;
            """;

    static TestResult nodeTests(Path root, Path out, boolean fallback) throws Exception {
        Path manifest = root.resolve("package.json");
        if (Files.isRegularFile(manifest) && UnitTestCheck.hasRealTestScript(Files.readString(manifest))) {
            var runtime = ModuleProcess.run(root, out, "node-runtime", List.of("node", "-p", "process.execPath"));
            if (!runtime.ok()) return runtime.result("unit", "Node.js runtime for npm tests");
            Path node = Path.of(runtime.output().strip()).toAbsolutePath().normalize();
            if (!Files.isRegularFile(node) || node.getParent() == null) {
                return new TestResult("unit", "npm test", false, "The Node.js executable could not be verified.", runtime.millis());
            }
            Path bin = node.getParent();
            Path npmCli = findNpmCli(bin);
            List<String> args = npmCli == null
                    ? List.of(ModuleProcess.WINDOWS ? "npm.cmd" : "npm", "--offline", "test")
                    : List.of(node.toString(), npmCli.toString(), "--offline", "test");
            var scripts = JSON.readTree(manifest.toFile()).path("scripts");
            String declared = scripts.path("test").asText("").strip();
            // An exact reviewed Vitest run with no lifecycle hooks can keep the installed
            // project version and add only its native JSON reporter. No package manager installs.
            if (declared.equals("vitest run") && scripts.path("pretest").asText("").isBlank()
                    && scripts.path("posttest").asText("").isBlank()) {
                return vitestTests(root, out, node);
            }
            // Only direct built-in Node test invocations without lifecycle hooks establish
            // trusted native console evidence. Arbitrary npm scripts still run, but never certify.
            if (scripts.path("pretest").asText("").isBlank() && scripts.path("posttest").asText("").isBlank()
                    && declared.matches("node --test(?: (?:--test-reporter=(?:tap|spec)|[A-Za-z0-9_./-]+))*")) {
                var direct = new ArrayList<String>();
                direct.add(node.toString());
                direct.add("--test");
                String[] parts = declared.split(" ");
                boolean local = true;
                for (int i = 2; i < parts.length; i++) {
                    if (parts[i].matches("--test-reporter=(?:tap|spec)")) { direct.add(parts[i]); continue; }
                    Path item = root.resolve(parts[i]).normalize();
                    if (parts[i].startsWith("-") || !item.startsWith(root) || !Files.isRegularFile(item)) {
                        local = false;
                        break;
                    }
                    direct.add(parts[i]);
                }
                if (local) return nodeTestResult(ModuleProcess.run(root, out, "node-test-direct", direct, bin),
                        "Node.js tests (direct runner fallback)", true);
            }
            // A simple single-command Node expression can be run exactly without shell expansion.
            // Its process result is still not evidence of a test, even when it prints counters.
            var expression = Pattern.compile("^node -e \"([^\\\"%!?^\\r\\n]+)\"$").matcher(declared);
            if (scripts.path("pretest").asText("").isBlank() && scripts.path("posttest").asText("").isBlank()
                    && expression.matches())
                return nodeTestResult(ModuleProcess.run(root, out, "node-custom", List.of(node.toString(), "-e", expression.group(1)), bin),
                        "npm test", false);
            var tests = ModuleProcess.run(root, out, "npm-test", args, bin);
            return nodeTestResult(tests, "npm test", false);
        }
        if (!fallback) return new TestResult("skip", "TypeScript tests", true,
                "No npm test script configured. The compiler check still ran.", 0);
        var tests = ModuleProcess.run(root, out, "node-test", List.of("node", "--test", "--test-reporter=tap"));
        return nodeTestResult(tests, "Node.js built-in tests", true);
    }

    // Both built-in Node reporters use this ordered counter summary. Only a positive pass
    // count is evidence of a successful execution; an empty/all-skipped run exits zero too.
    private static final Pattern NODE_SUMMARY = Pattern.compile(
            "(?m)^([#\\u2139])\\h+tests\\h+(\\d+)\\h*\\R"
            + "\\1\\h+suites\\h+\\d+\\h*\\R"
            + "\\1\\h+pass\\h+(\\d+)\\h*\\R"
            + "\\1\\h+fail\\h+(\\d+)\\h*\\R"
            + "\\1\\h+cancelled\\h+(\\d+)\\h*\\R"
            + "\\1\\h+skipped\\h+(\\d+)\\h*\\R"
            + "\\1\\h+todo\\h+(\\d+)\\h*$");

    static TestResult nodeTestResult(ModuleProcess.Outcome tests, String name, boolean nativeRunner) {
        if (!nativeRunner) {
            String log = tests.output().toLowerCase(Locale.ROOT);
            if (!tests.ok() && (log.contains("is not recognized as an internal or external command")
                    || log.matches("(?s).*sh: [^\\r\\n]+: not found.*"))) {
                tests = new ModuleProcess.Outcome(tests.exit(), tests.log(), tests.output(), tests.millis(),
                        ExecutionEvidence.ExecutionStatus.FAILED_TO_START, tests.logSha256());
            }
            return tests.nativeResult("npm", name, null, "Configured npm script has no recognized native test evidence.", false);
        }
        String plain = tests.output().replaceAll("\\x1B\\[[0-?]*[ -/]*[@-~]", "");
        var matches = NODE_SUMMARY.matcher(plain);
        java.util.regex.MatchResult summary = null;
        while (matches.find()) summary = matches.toMatchResult();
        TestCounts counts = null;
        if (summary != null) {
            try {
                long discovered = Long.parseLong(summary.group(2));
                long passed = Long.parseLong(summary.group(3));
                long failed = Long.parseLong(summary.group(4));
                long cancelled = Long.parseLong(summary.group(5));
                long skipped = Long.parseLong(summary.group(6));
                long todo = Long.parseLong(summary.group(7));
                long sum = Math.addExact(Math.addExact(passed, failed),
                        Math.addExact(Math.addExact(cancelled, skipped), todo));
                if (sum == discovered) counts = new TestCounts(discovered, passed, failed, skipped, todo, cancelled);
            } catch (NumberFormatException | ArithmeticException invalidCount) { /* unverified native counts */ }
        }
        String reason = counts == null ? "No supported complete Node test summary; execution count unverified."
                : counts.discovered() == 0 ? "No tests discovered."
                : counts.knownIncomplete() ? "Node reported skipped, TODO or cancelled cases; incomplete."
                : "Native test counts observed.";
        TestResult row = tests.nativeResult("node", name, counts, reason, false);
        // The native harness counts a crashing test file as a failed child process even
        // if loading it failed before any registered test callback could execute.
        if (counts != null && Long.valueOf(0).equals(counts.passed()) && counts.hasFailures()
                && unexecutedNodeFailures(plain) >= counts.failed()) {
            var evidence = row.executionEvidence();
            return new TestResult(row.kind(), row.name(), row.passed(), row.detail(), row.millis(),
                    new ExecutionEvidence(evidence.executionStatus(), ExecutionEvidence.VerificationStatus.UNVERIFIED,
                    "node", counts, false, "Native test file failed before case execution was confirmed.",
                    evidence.logPath(), evidence.logSha256(), evidence.exitCode(), evidence.nativeReports()));
        }
        return row;
    }

    /** File-loader failures and pre-aborted signals may masquerade as a failed test case.
     * Count only unambiguous diagnostics; never discard a separate observed case. */
    private static long unexecutedNodeFailures(String output) {
        long found = 0;
        var files = Pattern.compile("(?ms)^not ok [^\\r\\n]+\\R(?:(?!^not ok |^ok |^1\\.\\.).)*?"
                + "failureType: 'testCodeFailure'\\R\\h*exitCode: [^\\r\\n]+").matcher(output);
        while (files.find()) found++;
        var spec = Pattern.compile("(?m)^test at [^\\r\\n]+:1:1\\R[^\\r\\n]*\\R\\h*'test failed'").matcher(output);
        while (spec.find()) found++;
        var aborted = Pattern.compile("(?ms)^not ok [^\\r\\n]+\\R(?:(?!^not ok |^ok |^1\\.\\.).)*?"
                + "AbortSignal\\.abort \\(node:internal/abort_controller:[^\\r\\n]+\\R"
                + "\\h*Object\\.<anonymous> \\([^\\r\\n]+").matcher(output);
        while (aborted.find()) found++;
        // The spec reporter prints the same pre-abort creation stack in its failure section.
        var specAbort = Pattern.compile("(?m)^\\h*AbortError:[^\\r\\n]*\\R"
                + "\\h*at new DOMException[^\\r\\n]*\\R"
                + "\\h*at AbortSignal\\.abort \\(node:internal/abort_controller:[^\\r\\n]+\\R"
                + "\\h*at Object\\.<anonymous> \\([^\\r\\n]+").matcher(output);
        while (specAbort.find()) found++;
        return found;
    }

    static TestResult vitestTests(Path root, Path out, Path node) throws Exception {
        Path modules = root.resolve("node_modules");
        Path packageRoot = modules.resolve("vitest");
        Path manifest = packageRoot.resolve("package.json");
        if (!Files.isRegularFile(manifest)) return new TestResult("skip", "Vitest tests", true,
                "Project-local Vitest is not installed; no downloads or upgrades attempted.", 0);
        var pkg = JSON.readTree(manifest.toFile());
        String version = pkg.path("version").asText("");
        String entry = pkg.path("bin").isTextual() ? pkg.path("bin").asText("") : pkg.path("bin").path("vitest").asText("");
        Path cli = packageRoot.resolve(entry).normalize();
        if (!pkg.path("name").asText().equals("vitest") || version.isBlank() || entry.isBlank()
                || !Files.isRegularFile(cli) || !cli.startsWith(packageRoot)
                || !packageRoot.toRealPath().startsWith(modules.toRealPath())
                || !cli.toRealPath().startsWith(packageRoot.toRealPath())) {
            return new TestResult("skip", "Vitest tests", true, "Installed Vitest entry point could not be verified.", 0);
        }
        Path report = out.resolve("vitest-current.json");
        long started = System.currentTimeMillis();
        var tests = ModuleProcess.run(root, out, "vitest-test", List.of(node.toString(), cli.toString(),
                "run", "--reporter=json", "--outputFile=" + report.toString()), node.getParent());
        var captured = NativeReportEvidence.fresh(out, f -> f.equals(report), Map.of(), started,
                out.resolve("vitest-evidence"), "vitest");
        var counts = NativeReportEvidence.sum(captured);
        return tests.nativeResult("vitest", "Vitest tests (" + version + ")", counts,
                "Project-local Vitest " + version + " JSON report; missing or skipped cases are incomplete.", false)
                .withReports(captured);
    }

    private static Path findNpmCli(Path bin) {
        // Prefer npm next to the same Node binary, then conventional Linux/node and Windows user installs.
        List<Path> candidates = new ArrayList<>(List.of(bin.resolve("node_modules/npm/bin/npm-cli.js"),
                bin.resolve("../lib/node_modules/npm/bin/npm-cli.js")));
        String appData = System.getenv("APPDATA");
        if (ModuleProcess.WINDOWS && appData != null && !appData.isBlank())
            candidates.add(Path.of(appData).resolve("npm/node_modules/npm/bin/npm-cli.js"));
        return candidates.stream().map(Path::normalize).filter(Files::isRegularFile).findFirst().orElse(null);
    }

    private static List<TestResult> typescript(Path root, Map<String, String> options, Path out) throws Exception {
        Path config = root.resolve("tsconfig.json");
        if (!Files.isRegularFile(config)) return List.of(failure("TypeScript project", "A tsconfig.json is required in the selected folder."));
        Path compiler = root.resolve("node_modules/typescript/bin/tsc");
        if (!Files.isRegularFile(compiler)) return List.of(failure("TypeScript compiler unavailable",
                "Install the project's reviewed dependencies first. This module only runs the project's local TypeScript compiler."));
        var typecheck = ModuleProcess.run(root, out, "typescript-typecheck",
                List.of("node", compiler.toString(), "--project", config.toString(), "--noEmit", "--pretty", "false"));
        List<TestResult> rows = new ArrayList<>();
        rows.add(typecheck.result("types", "TypeScript type check (no emit)"));
        if (typecheck.ok() && !options.containsKey("no-tests")) rows.add(nodeTests(root, out, false));
        return rows;
    }

    private static List<Path> sources(Path root, String... suffixes) throws IOException {
        List<Path> files = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return !dir.equals(root) && EXCLUDED.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT))
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                if (attrs.isRegularFile() && hasExtension(file, suffixes)) files.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(Comparator.naturalOrder());
        return files;
    }

    private static boolean hasExtension(Path file, String... suffixes) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String suffix : suffixes) if (name.endsWith(suffix)) return true;
        return false;
    }

    private static TestResult failure(String name, String detail) {
        return new TestResult("module", name, false, detail, 0);
    }
}
