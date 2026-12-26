package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Each browser selection invokes exactly one local checker or gets an explicit skipped result. */
final class WebRunChecks {
    static final Set<String> CHECKS = Set.of("code", "sast", "libraries", "unit", "mutation", "quality", "module", "browser", "browser-map", "api", "capsule", "regression", "expected");
    private static final List<String> CODE_GROUPS = List.of("structure", "bugs", "practices", "security");

    record Request(String kind, String language, String level, Path source, List<String> checks,
                   int repeat, String expected, boolean trust, String module, BrowserWorkflow.Plan browser, ApiContractChecks.Plan api, UnitCaseChecks.Plan unitCases, CapsuleChecks.Plan capsule, String baselineId) {}
    record Finding(String name, String detail, String source, int line, SourceQuality.Edit edit, Path reviewedPath, boolean error) {}
    private static boolean safeJavaRule(String rule) {
        return Set.of("VerifiedUnusedImport", "VerifiedUnusedLocal", "ClosingBraceIndent", "RedundantTopLevelSemicolon", "VerifiedMissingSemicolon").contains(rule);
    }

    record Batch(List<TestResult> results, List<Finding> findings) {}

    private WebRunChecks() {}

    static Request request(JsonNode input, Path snippet) {
        String kind = input.path("kind").asText("");
        String level = input.path("level").asText("standard");
        String language = input.path("language").asText("auto").toLowerCase(Locale.ROOT);
        String module = input.path("module").asText("auto");
        boolean trust = input.path("trust").isBoolean() && input.path("trust").booleanValue();
        var count = input.path("repeat");
        if (!count.isMissingNode() && (!count.isIntegralNumber() || !count.canConvertToInt()
                || count.intValue() < 1 || count.intValue() > 10)) {
            throw new IllegalArgumentException("repeat must be a whole number from 1 to 10");
        }
        int repeat = count.asInt(1);
        if (input.has("expected") && !input.get("expected").isTextual()) throw new IllegalArgumentException("expected must be text");
        String expected = input.path("expected").asText("");
        if (expected.length() > 4000) throw new IllegalArgumentException("expected is limited to 4000 characters");
        if (!Set.of("quick", "standard", "thorough").contains(level)) throw new IllegalArgumentException("invalid testing depth");
        var choices = input.path("checks");
        List<String> checks = new ArrayList<>();
        if (choices.isMissingNode()) {
            checks.add("code");
            if ("project".equals(kind)) {
                if (!input.path("noTests").asBoolean()) checks.add("unit");
                if (!input.path("noMutation").asBoolean()) checks.add("mutation");
            }
        } else {
            if (!choices.isArray() || choices.isEmpty()) throw new IllegalArgumentException("select at least one check");
            Set<String> seen = new HashSet<>();
            for (var choice : choices) {
                if (!choice.isTextual() || !CHECKS.contains(choice.asText()) || !seen.add(choice.asText()))
                    throw new IllegalArgumentException("checks must be known, unique check names");
                checks.add(choice.asText());
            }
        }
        if (checks.stream().allMatch(c -> c.equals("expected") || c.equals("regression"))) throw new IllegalArgumentException("select a check in addition to expected results");
        if (!"auto".equalsIgnoreCase(module)) ProjectModules.Module.named(module);
        Path source = switch (kind) {
            case "snippet" -> snippet;
            case "project", "file" -> {
                String raw = input.path("target").asText("");
                if (raw.isBlank() || raw.startsWith("\\\\") || raw.startsWith("//"))
                    throw new IllegalArgumentException("select a local file or folder");
                Path target = Path.of(raw).toAbsolutePath().normalize();
                if ((kind.equals("project") ? !Files.isDirectory(target, LinkOption.NOFOLLOW_LINKS)
                        : !Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) || Files.isSymbolicLink(target))
                    throw new IllegalArgumentException("that local " + kind + " target does not exist");
                yield target;
            }
            case "site", "repository" -> null; // preserve old selection as a visible skip; local workbench does not call it
            default -> throw new IllegalArgumentException("choose what to test");
        };
        BrowserWorkflow.Plan browser = null;
        if (checks.contains("browser") || checks.contains("browser-map")) {
            if (!kind.equals("project")) throw new IllegalArgumentException("Browser workflows require a reviewed project folder.");
            browser = BrowserWorkflow.parse(input.path("browser"), checks.contains("browser"));
        }
        ApiContractChecks.Plan api = null;
        if (checks.contains("api")) {
            if (!kind.equals("project")) throw new IllegalArgumentException("API tests need a reviewed project folder.");
            api = ApiContractChecks.parse(input.path("api"));
        }
        UnitCaseChecks.Plan unitCases = null;
        if (input.has("unitCases")) {
            if (!checks.contains("unit") || !kind.equals("project")) throw new IllegalArgumentException("Explicit unit cases require project unit testing.");
            try { unitCases = UnitCaseChecks.parse(input.path("unitCases"), source); }
            catch (IOException problem) { throw new IllegalArgumentException(problem.getMessage(),problem); }
        }
        CapsuleChecks.Plan capsule = null;
        if (checks.contains("capsule")) {
            if (!kind.equals("project")) throw new IllegalArgumentException("Isolated integration tests require a reviewed project folder.");
            capsule = CapsuleChecks.parse(input.path("capsule"), source);
        }
        String baselineId = input.path("baselineId").asText("");
        if (checks.contains("regression") && (!Set.of("file","project").contains(kind) || !baselineId.matches("[0-9]{8}-[0-9]{6}-[a-f0-9]{8}")))
            throw new IllegalArgumentException("Regression testing needs an existing passing local run ID for this file or project.");
        return new Request(kind, language, level, source, List.copyOf(checks), repeat, expected, trust, module, browser, api, unitCases, capsule, baselineId);
    }

    /** Reject empty sources before a run folder is created or any tool is executed. */
    static void requireCode(Request req, String snippet) throws IOException {
        if ("snippet".equals(req.kind())) {
            if (snippet == null || snippet.replace("\uFEFF", "").isBlank()) throw new IllegalArgumentException("No code to test.");
            return;
        }
        if (req.source() == null) return;
        if ("file".equals(req.kind())) {
            if (!containsCode(req.source())) throw new IllegalArgumentException("No code to test.");
            return;
        }
        Path root = req.source().toRealPath();
        var found = new java.util.concurrent.atomic.AtomicBoolean();
        Files.walkFileTree(req.source(), new java.nio.file.SimpleFileVisitor<Path>() {
            @Override public java.nio.file.FileVisitResult preVisitDirectory(Path dir, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(req.source()) && (SOURCE_EXCLUDES.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT))
                        || !dir.toRealPath().startsWith(root))) return java.nio.file.FileVisitResult.SKIP_SUBTREE;
                return java.nio.file.FileVisitResult.CONTINUE;
            }
            @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) throws IOException {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (attrs.isRegularFile() && !SOURCE_MANIFESTS.contains(name) && file.toRealPath().startsWith(root) && containsCode(file)) {
                    found.set(true);
                    return java.nio.file.FileVisitResult.TERMINATE;
                }
                return java.nio.file.FileVisitResult.CONTINUE;
            }
        });
        if (!found.get()) throw new IllegalArgumentException("No code to test.");
    }

    private static final Set<String> SOURCE_EXCLUDES = Set.of(".git", "node_modules", "target", "bin", "obj", "build", "dist",
            ".venv", "venv", "vendor", "coverage", "puppy-check", "__pycache__", ".next", ".pytest_cache", ".tox");
    private static final Set<String> SOURCE_EXTENSIONS = Set.of("java", "cs", "py", "js", "mjs", "cjs", "jsx", "ts", "mts", "cts",
            "tsx", "html", "htm", "css", "json", "xml", "sql", "go", "scss", "sass", "less", "razor", "cshtml", "xhtml");
    private static final Set<String> SOURCE_MANIFESTS = Set.of("package.json", "package-lock.json", "tsconfig.json", "pom.xml",
            "composer.json", "composer.lock", "launchsettings.json", "appsettings.json");

    private static boolean containsCode(Path file) throws IOException {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0 || !SOURCE_EXTENSIONS.contains(name.substring(dot + 1)) || name.contains(".min.")) return false;
        try (var reader = Files.newBufferedReader(file)) {
            char[] buffer = new char[4096];
            for (int n; (n = reader.read(buffer)) != -1;) {
                for (int i = 0; i < n; i++) {
                    char ch = buffer[i];
                    if (ch != 0xfeff && !Character.isWhitespace(ch) && !Character.isSpaceChar(ch)) return true;
                }
            }
        }
        return false;
    }

    static Batch run(Request req, String check, Path out) throws Exception {
        Files.createDirectories(out);
        if (req.source() == null) return skip(check, "Remote targets are not run by the local browser workflow.");
        return switch (check) {
            case "code" -> code(req, out, null);
            case "sast" -> code(req, out, List.of("security"));
            case "quality" -> quality(req, out);
            case "libraries" -> skip(check, "The dependency advisory runner needs its external services; it was not run in this local workflow.");
            case "unit" -> unit(req, out);
            case "mutation" -> mutation(req, out);
            case "module" -> module(req, out);
            case "browser" -> !req.trust() ? skip("browser", "Review and trust the local app first.") : new Batch(BrowserWorkflow.run(req.browser(), out), List.of());
            case "api" -> !req.trust() ? skip("api", "Review and trust the local test service first.") : new Batch(ApiContractChecks.run(req.api(),out).stream().map(r -> r.kind().equals("api") ? new TestResult("api-assertion",r.name(),r.passed(),r.detail(),r.millis()) : r).toList(), List.of());
            case "capsule" -> !req.trust() ? skip("capsule","Explicitly trust the local capsule image/project.") : new Batch(CapsuleChecks.run(req.capsule(),out).stream().map(r ->
                        Set.of("http","mock").contains(r.kind()) ? new TestResult(r.kind(),r.name(),r.passed(),r.detail(),r.millis(),
                                ExecutionEvidence.legacy("api-assertion",r.passed(),r.detail())) : r).toList(),List.of());
            case "browser-map" -> !req.trust() ? skip("browser-map", "Review and trust the local app first.") : new Batch(BrowserWorkflow.map(req.browser(), out), List.of());
            default -> throw new IllegalArgumentException("unknown check");
        };
    }

    private static Batch code(Request req, Path out, List<String> selectedGroups) throws Exception {
        Path root = req.source();
        boolean single = !req.kind().equals("project");
        String language = req.language();
        if (single) {
            String base = root.getFileName().toString().toLowerCase(Locale.ROOT);
            language = base.endsWith(".java") ? "java" : base.endsWith(".css") ? "css"
                    : base.matches(".*\\.(?:js|mjs|cjs)$") ? "javascript" : "unsupported";
        } else if (language.equals("auto")) {
            language = CodeCheck.detectLanguage(root, List.of());
        }
        if (selectedGroups != null && !language.equals("java")) return skip("sast", "The selected SAST rules are Java PMD rules; use a supported Java source.");
        if (!Set.of("java", "javascript", "css").contains(language))
            return skip("code", "This source language has no cached source-check adapter here; no substitute was run.");
        if (language.equals("javascript") && !Files.isRegularFile(EslintEngine.TOOL.resolve("node_modules/eslint/bin/eslint.js")))
            return skip("code", "Local ESLint is not installed; no download ran.");
        if (language.equals("css") && !Files.isRegularFile(StylelintEngine.TOOL.resolve("node_modules/stylelint/bin/stylelint.mjs")))
            return skip("code", "Local Stylelint is not installed; no download ran.");
        if (single) {
            Path copy = Files.createDirectory(out.resolve("input"));
            String content = Files.readString(root);
            if (req.kind().equals("snippet") && language.equals("java")) content = QuickCheck.wrapJava(content);
            Files.writeString(copy.resolve(root.getFileName()), content);
            root = copy;
        } else if (!language.equals("css") && CodeCheck.sourceFiles(root, language, List.of()).isEmpty()) {
            return skip("code", "No source files for the selected language were found.");
        } else if (language.equals("css") && !StylelintEngine.hasCss(root, List.of())) {
            return skip("code", "No CSS files were found.");
        }
        long start = System.currentTimeMillis();
        int priority = CodeCheck.LEVELS.get(req.level());
        List<String> groups = selectedGroups != null ? selectedGroups : language.equals("css") ? List.of("css") : CODE_GROUPS;
        var found = switch (language) {
            case "java" -> CodeCheck.analyze(root, language, groups, priority, List.of());
            case "javascript" -> EslintEngine.run(root, List.of(), CodeCheck.sourceFiles(root, language, List.of()), List.of(), out.resolve("eslint.log"));
            default -> StylelintEngine.run(root, List.of(), out.resolve("stylelint.log"));
        };
        List<CodeCheck.Issue> issues = found.stream().filter(i -> i.priority() <= priority || i.group().equals("tool")).toList();
        Files.writeString(out.resolve("code-fixes.md"), CodeCheck.fixList(display(req), groups, req.level(), issues));
        List<Finding> findings = issues.stream().map(i -> new Finding(i.rule(), i.message(),
                single ? display(req) : resolved(req.source(), i.path()), i.line(), null, null, i.priority() == 0)).toList();
        return new Batch(staticVerdicts(issues, groups, System.currentTimeMillis() - start), findings);
    }

    /** Findings from heuristic rules are evidence to inspect, not proof of incorrect behavior. */
    static List<TestResult> staticVerdicts(List<CodeCheck.Issue> issues, List<String> groups, long millis) {
        var rows = new ArrayList<TestResult>();
        var syntax = issues.stream().filter(i -> i.priority() == 0).toList();
        boolean toolIssue = issues.stream().anyMatch(i -> i.group().equals("tool"));
        rows.add(new TestResult(syntax.isEmpty() && toolIssue ? "skip" : "code", "Source syntax",
                syntax.isEmpty(), syntax.isEmpty() ? (toolIssue ? "Analyzer did not complete all checks." : "Configured parser accepted the scanned source.")
                        : "Configured parser reported " + syntax.size() + " error(s); inspect the reported file and line.", millis));
        for (String group : groups) {
            long count = issues.stream().filter(i -> i.group().equals(group) && i.priority() > 0).count();
            if (count > 0) rows.add(new TestResult("review", group + ": " + count + " potential issue(s)", true,
                    "Ambiguous - check code. Static rule matches are not confirmed behavioral defects.", 0));
            else if (toolIssue || !syntax.isEmpty()) rows.add(new TestResult("skip", group + " not fully verified", true,
                    "Incomplete analyzer coverage; see the diagnostics.", 0));
            else rows.add(new TestResult("code", group + ": no rule matches", true,
                    "No finding from the selected static rules; behavior is not verified by this check.", 0));
        }
        return rows;
    }

    private static Batch quality(Request req, Path out) throws IOException {
        List<SourceQuality.Finding> issues = new ArrayList<>();
        List<SourceQuality.Edit> candidates = new ArrayList<>();
        List<TestResult> rows = SourceQuality.run(req.source(), out, false, issues::add, candidates::add);
        boolean single = !req.kind().equals("project");
        List<Finding> findings = issues.stream().map(i -> {
            SourceQuality.Edit edit = candidates.stream()
                    .filter(e -> e.file().equals(i.file()) && e.lines().contains(i.line()))
                    .filter(e -> safeJavaRule(i.rule()) || (i.rule().equals("TabIndent") || i.rule().equals("TrailingWhitespace"))
                            && issues.stream().noneMatch(other -> other.line() == i.line() && other.file().equals(i.file())
                                    && safeJavaRule(other.rule())))
                    .findFirst().orElse(null);
            Path identity = null;
            if (edit != null) {
                try { identity = edit.path().toRealPath(); }
                catch (IOException changed) { edit = null; }
            }
            return new Finding(i.rule(), i.detail(), single ? display(req) : resolved(req.source(), i.file()),
                    i.line(), edit, identity, Set.of("Syntax", "AnalyzerError", "ReadError").contains(i.rule()));
        }).toList();
        if (!findings.isEmpty()) rows = rows.stream().map(r -> r.passed()
                ? new TestResult("review", r.name(), true, r.detail() + "; review findings before sign-off.", r.millis()) : r).toList();
        return new Batch(rows, findings);
    }

    private static String display(Request req) {
        return req.kind().equals("snippet") ? "Pasted snippet" : req.source().toString();
    }

    private static String resolved(Path root, String relative) {
        try {
            Path item = root.resolve(relative).normalize();
            return item.startsWith(root) && Files.isRegularFile(item) ? item.toString() : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static Batch unit(Request req, Path out) throws Exception {
        if (!req.kind().equals("project")) return skip("unit", "Select a reviewed project folder.");
        if (!req.trust()) return skip("unit", "Explicitly trust this local project before executing its tests.");
        Path root = req.source();
        if (req.unitCases()!=null) {
            var cases=UnitCaseChecks.run(req.unitCases(),out).stream().map(r -> r.kind().equals("unit")
                    ? new TestResult("unit-assertion",r.name(),r.passed(),r.detail(),r.millis(),r.executionEvidence()) : r).toList();
            return new Batch(cases,List.of());
        }
        boolean maven = Files.isRegularFile(root.resolve("pom.xml"));
        ProjectModules.Module selected;
        try {
            selected = req.module().equalsIgnoreCase("auto") ? ProjectModules.detect(root) : ProjectModules.Module.named(req.module());
        } catch (IllegalArgumentException unavailable) {
            return skip("unit", "No single supported unit runner was identified. Select the language module explicitly.");
        }
        if (selected != ProjectModules.Module.JAVA)
            return new Batch(List.of(ProjectModules.browserUnit(selected, root, out)), List.of());
        if (!maven) return skip("unit", "A Maven pom.xml is required for the Java unit suite.");
        return new Batch(mavenUnit(root, out), List.of());
    }

    static List<TestResult> mavenUnit(Path root, Path out) throws Exception {
        boolean isolated = isolatedSelfTest(root);
        java.util.function.Predicate<Path> filter = file -> file.getParent() != null &&
                file.getParent().getFileName().toString().equals("surefire-reports")
                && (!isolated || file.getParent().getParent().getFileName().toString().equals("ttp-selftest"))
                && file.getFileName().toString().matches("TEST-.*\\.xml");
        var before = NativeReportEvidence.snapshot(root, filter);
        long started = System.currentTimeMillis();
        var result = ModuleProcess.run(root, out, "unit-tests", mavenCommand(root, "test"));
        var captured = NativeReportEvidence.fresh(root, filter, before, started, out.resolve("maven-evidence"), "surefire");
        List<TestResult> rows = new ArrayList<>();
        boolean missing = NativeReportEvidence.snapshot(root, filter).size() > captured.size();
        for (var report : captured) {
            if (report.counts() == null) {
                rows.add(result.nativeResult("surefire", report.path().getFileName().toString(), null,
                        "Fresh Maven report is malformed or inconsistent.", false).withReports(List.of(report)));
                continue;
            }
            // Parser already validated the complete file and row counts.
            var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var cases = factory.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(report.bytes()))
                    .getElementsByTagName("testcase");
            if (report.counts().discovered() == null || report.counts().discovered() != cases.getLength()) {
                rows.add(result.nativeResult("surefire", report.path().getFileName().toString(), null,
                        "Native report row hierarchy does not match validated case count.", false).withReports(List.of(report)));
                continue;
            }
            for (int i = 0; i < cases.getLength(); i++) {
                var node = (org.w3c.dom.Element) cases.item(i);
                var failures = node.getElementsByTagName("failure");
                if (failures.getLength() == 0) failures = node.getElementsByTagName("error");
                boolean failed = failures.getLength() > 0;
                boolean skipped = node.getElementsByTagName("skipped").getLength() > 0;
                String title = node.getAttribute("classname") + "." + node.getAttribute("name");
                String detail = failed ? ((org.w3c.dom.Element) failures.item(0)).getAttribute("message")
                        : skipped ? "Skipped by the test runner." : "Passed in Surefire.";
                var counts = skipped ? new TestCounts(1L, 0L, 0L, 1L, null, null) : TestCounts.one(!failed);
                var evidence = new ExecutionEvidence(result.lifecycle(), failed ? ExecutionEvidence.VerificationStatus.FAILED
                        : skipped ? ExecutionEvidence.VerificationStatus.INCOMPLETE : ExecutionEvidence.VerificationStatus.VERIFIED,
                        "surefire", counts, !skipped, detail, result.log().toAbsolutePath().toString(), result.logSha256(),
                        result.exit() < 0 ? null : result.exit()).withReports(List.of(report));
                rows.add(new TestResult(skipped ? "skip" : "unit", title, !failed, detail, 0, evidence));
            }
        }
        if (rows.isEmpty() || missing) rows.add(result.nativeResult("surefire", "Maven tests", null,
                "No complete fresh Surefire evidence for all report files.", false).withReports(captured));
        if (!result.ok() && rows.stream().allMatch(TestResult::passed))
            rows.add(result.nativeResult("surefire", "Maven test command", null,
                    "Maven failed before a verified clean test result.", false).withReports(captured));
        return rows;
    }

    /** Only this checkout opts into isolated test outputs; other Maven projects keep their own build configuration. */
    static boolean isolatedSelfTest(Path root) {
        try {
            Path pom = root.resolve("pom.xml");
            if (!Files.isRegularFile(pom)) return false;
            if (!Files.isRegularFile(root.resolve("puppy/pom.xml")) || !Files.isRegularFile(root.resolve("demo-app/pom.xml"))) return false;
            String text = Files.readString(pom);
            return text.contains("<artifactId>testthispuppy-parent</artifactId>") && text.contains("<ttp.build.base>");
        } catch (IOException ignored) { return false; }
    }

    private static List<String> mavenCommand(Path root, String... goals) {
        List<String> command = new ArrayList<>(List.of(ModuleProcess.WINDOWS ? "mvn.cmd" : "mvn", "-o", "-q"));
        if (isolatedSelfTest(root)) command.add("-Dttp.build.base=target/ttp-selftest");
        command.addAll(List.of(goals));
        return command;
    }

    private static Batch mutation(Request req, Path out) throws Exception {
        if (!req.kind().equals("project") || !req.trust())
            return skip("mutation", "Select and explicitly trust a local Maven project.");
        Path pom = req.source().resolve("pom.xml");
        if (!Files.isRegularFile(pom) || !Files.readString(pom).contains("pitest-maven"))
            return skip("mutation", "The local Maven project does not declare PIT.");
        List<String> command = new ArrayList<>(MutationCheck.command(req.level(), "", ""));
        command.add(1, "-o");
        var result = ModuleProcess.run(req.source(), out, "mutation", command);
        Path report = req.source().resolve("target/pit-reports/mutations.xml");
        if (!result.ok() || !Files.isRegularFile(report)) {
            return new Batch(List.of(result.ok() ? new TestResult("mutation", "PIT report", false,
                    "PIT did not produce a report. Check mutation.log.", result.millis()) : result.result("mutation", "PIT")), List.of());
        }
        return new Batch(MutationCheck.readReport(Files.readString(report), 80, result.millis()), List.of());
    }

    private static Batch module(Request req, Path out) throws Exception {
        if (!req.kind().equals("project") || !req.trust()) return skip("module", "Select and explicitly trust a local project.");
        ProjectModules.Module selected;
        try {
            selected = req.module().equalsIgnoreCase("auto") ? ProjectModules.detect(req.source()) : ProjectModules.Module.named(req.module());
        } catch (IllegalArgumentException unclear) {
            return skip("module", unclear.getMessage());
        }
        if (selected == ProjectModules.Module.JAVA) {
            // Compile with the native toolchain, not the older QuickCheck static-rule scoring.
            // Source findings belong to the separate Code & syntax check and are not proven defects.
            if (!Files.isRegularFile(req.source().resolve("pom.xml")))
                return skip("module", "A Maven pom.xml is required for Java compilation.");
            var compile = ModuleProcess.run(req.source(), out, "maven-compile",
                    mavenCommand(req.source(), "-DskipTests", "compile"));
            return new Batch(List.of(compile.result("compile", "Maven compilation")), List.of());
        }
        var settings = Map.of("trust", "true", "no-tests", "true", "no-mutation", "true", "no-restore", "true",
                "checks", "structure,bugs,practices", "engines", "pmd", "level", req.level());
        return new Batch(ProjectModules.run(req.module(), req.source(), settings, out), List.of());
    }

    static Batch skip(String check, String reason) {
        return new Batch(List.of(new TestResult("skip", check, true, reason, 0)), List.of());
    }
}
