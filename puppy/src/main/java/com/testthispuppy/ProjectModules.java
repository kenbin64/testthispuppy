package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

    private static List<TestResult> dotnet(Path target, Map<String, String> options, Path out) throws Exception {
        Path project = dotnetTarget(target);
        Path root = Files.isDirectory(target) ? target : target.getParent();
        List<TestResult> rows = new ArrayList<>();
        var build = ModuleProcess.run(root, out, "dotnet-build", List.of("dotnet", "build", project.toString(), "--nologo"));
        rows.add(build.result("build", ".NET build"));
        if (!build.ok() || options.containsKey("no-tests")) return rows;
        var tests = ModuleProcess.run(root, out, "dotnet-test", List.of("dotnet", "test", project.toString(), "--no-build", "--no-restore"));
        rows.add(tests.ok() && !tests.matches("(?im)^.*(?:Total (?:tests|number of tests)|Passed!|Failed!|Skipped!|Test summary:).*$")
                ? tests.skipped(".NET test suite", "No test execution summary was reported; the build check is valid, but no tests were verified.")
                : tests.result("unit", ".NET test suite"));
        return rows;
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
        List<String> command = runner.equals("pytest") ? List.of(python, "-B", "-m", "pytest", "-q")
                : List.of(python, "-B", "-m", "unittest", "discover", "-s", Files.isDirectory(root.resolve("tests")) ? "tests" : ".");
        var tests = ModuleProcess.run(root, out, "python-tests", command);
        if ((runner.equals("pytest") && tests.exit() == 5)
                || (runner.equals("unittest") && tests.ok() && tests.matches("(?m)^Ran 0 tests?\\b.*$"))) {
            rows.add(tests.skipped("Python tests (" + runner + ")", "No tests discovered."));
        } else {
            rows.add(tests.result("unit", "Python tests (" + runner + ")"));
        }
        return rows;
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

    private static TestResult nodeTests(Path root, Path out, boolean fallback) throws Exception {
        Path manifest = root.resolve("package.json");
        if (Files.isRegularFile(manifest) && UnitTestCheck.hasRealTestScript(Files.readString(manifest))) {
            var tests = ModuleProcess.run(root, out, "npm-test", List.of(ModuleProcess.WINDOWS ? "npm.cmd" : "npm", "test"));
            return tests.result("unit", "npm test");
        }
        if (!fallback) return new TestResult("skip", "TypeScript tests", true,
                "No npm test script configured. The compiler check still ran.", 0);
        var tests = ModuleProcess.run(root, out, "node-test", List.of("node", "--test", "--test-reporter=tap"));
        return tests.ok() && tests.matches("(?m)^# tests 0\\s*$")
                ? tests.skipped("Node.js built-in tests", "No tests discovered.")
                : tests.result("unit", "Node.js built-in tests");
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
