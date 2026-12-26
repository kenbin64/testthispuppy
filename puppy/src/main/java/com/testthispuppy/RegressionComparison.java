package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Compares captured verdicts, not code, user-supplied prose, elapsed time or test output values.
 * For aggregate Node reporting this compares native observed test counts, not identities inside the runner.
 */
final class RegressionComparison {
    private RegressionComparison() {}

    private static final Set<String> STATES = Set.of("pass", "fail", "skip", "review", "repair", "notice");
    private static final Set<String> NODE_NAMES = Set.of("npm test", "Node.js built-in tests", "Node.js tests (direct runner fallback)");
    private static final Pattern NODE_COUNTER = Pattern.compile(
            "^(?:[#?\\u2139\\uFFFD]\\uFE0F?\\s+)(tests|pass|fail|cancelled|skipped|todo)\\s+(\\d+)(?:\\s+\\(log:[^\\r\\n]*\\))?$");

    private record Identity(String check, int attempt, String kind, String name, String source, int line) {
        String description() {
            return name + " [" + check + ", attempt " + attempt + "]";
        }
    }
    private record Verdict(Identity key, String status, String detail, JsonNode evidence) {}
    private record Coverage(Map<Identity, List<Integer>> counts, boolean behavior, boolean opaque, boolean interrupted) {}

    static TestResult compare(JsonNode baseline, JsonNode current) {
        if (baseline != null && baseline.has("evidenceArtifactsVerified") && !baseline.path("evidenceArtifactsVerified").asBoolean()
                || current != null && current.has("evidenceArtifactsVerified") && !current.path("evidenceArtifactsVerified").asBoolean())
            return skip("A native artifact is missing, changed or outside its original run directory.");
        if (!completed(baseline) || !completed(current))
            return skip("Both the baseline and current run must be completed workflow snapshots.");
        JsonNode config = baseline.path("configuration");
        if (!config.isObject() || config.isEmpty() || !config.equals(current.path("configuration")))
            return skip("The baseline's target, settings, or test sources do not match the current workflow.");
        if ("unavailable".equals(config.path("testSourceFingerprint").asText()))
            return skip("The recognized test-source fingerprint could not be verified.");
        var before = verdicts(baseline);
        var after = verdicts(current);
        if (before == null || before.isEmpty() || before.stream().anyMatch(row -> !row.status().equals("pass"))
                || !coveredSelection(config, before) || nonzeroExit(baseline))
            return skip("The baseline does not have a clean passing verdict for every selected check and attempt.");
        String targetKind = config.path("kind").asText();
        if (!Set.of("project", "file", "snippet").contains(targetKind))
            return skip("The workflow does not identify a supported target kind.");

        Coverage old = coverage(before);
        if (old.interrupted())
            return skip("The baseline runner recorded failures, cancellations, skipped tests, or TODO cases inside a passing aggregate row.");
        if (after != null) {
            for (Verdict row : after) {
                if (row.status().equals("fail")) return fail("The current workflow failed: " + row.key().description() + ".");
            }
        }
        if (old.opaque() || ("project".equals(targetKind) && !old.behavior()))
            return skip("The baseline does not establish comparable behavioral coverage. Use named assertions or a native Node test summary.");
        if (after == null) return skip("The current workflow's verdicts could not be read.");
        if (nonzeroExit(current)) return skip("The current runner did not complete cleanly.");
        if (after.stream().anyMatch(row -> !row.status().equals("pass")))
            return skip("Current skipped checks, repairs or review items make this comparison incomplete.");

        Coverage next = coverage(after);
        if (next.interrupted())
            return skip("The current native test report contains failed, skipped, cancelled, or TODO cases not represented by a passing verdict.");
        if (next.opaque()) return skip("The current aggregate test runner did not expose comparable test counts.");
        for (var entry : old.counts().entrySet()) {
            Identity key = entry.getKey();
            List<Integer> previous = entry.getValue();
            List<Integer> observed = next.counts().getOrDefault(key, List.of());
            if (observed.size() < previous.size())
                return fail("A baseline verdict is missing in the current run: " + key.description() + ".");
            // Match strongest-to-strongest. Duplicate identities must still provide the same number of verdicts.
            for (int i = 0; i < previous.size(); i++) {
                if (observed.get(i) < previous.get(i))
                    return fail("Native test count fell from " + previous.get(i) + " to " + observed.get(i)
                            + " for " + key.description() + ".");
            }
        }
        if (!coveredSelection(config, after)) return skip("A selected check did not record a current verdict for every attempt.");
        return new TestResult("regression", "Regression comparison", true,
                "Matched all " + before.size() + " prior verdicts; no new failure or reduced observed test count. "
                + "Aggregate counts do not identify individual tests or prove behavioral equivalence.", 0);
    }

    /** A recorded digest is valid only for the original run's local, non-symlink evidence files. */
    static boolean verifiedArtifacts(JsonNode report, java.nio.file.Path runDirectory) {
        try {
            var root = runDirectory.toRealPath();
            var verified = new HashMap<java.nio.file.Path,String>();
            for (JsonNode row : report.path("rows")) {
                JsonNode ev = row.path("executionEvidence");
                if (!ev.isObject() || !ev.path("confirmedTestsExecuted").asBoolean(false)) continue;
                boolean assertion = ev.path("assertionExecutionConfirmed").asBoolean(false);
                if (!assertion && !artifact(ev.path("logPath").asText(), ev.path("logSha256").asText(), root, verified)) return false;
                var reports = ev.path("nativeReports");
                if (!reports.isObject()) return false;
                var fields = reports.fields();
                while (fields.hasNext()) {
                    var entry = fields.next();
                    if (!artifact(entry.getKey(), entry.getValue().asText(), root, verified)) return false;
                }
            }
            return true;
        } catch (java.io.IOException | RuntimeException invalid) { return false; }
    }

    private static boolean artifact(String filename, String expected, java.nio.file.Path root,
                                    Map<java.nio.file.Path,String> verified) throws java.io.IOException {
        if (filename.isBlank() || !expected.matches("[a-f0-9]{64}")) return false;
        var path = java.nio.file.Path.of(filename);
        if (!path.isAbsolute() || !java.nio.file.Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
        path = path.toRealPath();
        if (!path.startsWith(root)) return false;
        String digest = verified.get(path);
        if (digest == null) {
            digest = ModuleProcess.digest(path);
            verified.put(path, digest);
        }
        return expected.equals(digest);
    }

    private static boolean completed(JsonNode report) {
        return report != null && report.isObject() && report.path("done").isBoolean()
                && report.path("done").booleanValue() && report.path("rows").isArray();
    }

    private static boolean nonzeroExit(JsonNode report) {
        return report.has("exitCode") && (!report.path("exitCode").isIntegralNumber() || report.path("exitCode").asInt() != 0);
    }

    private static List<Verdict> verdicts(JsonNode report) {
        var result = new ArrayList<Verdict>();
        for (JsonNode row : report.path("rows")) {
            String kind = row.path("kind").asText("");
            String check = row.path("check").asText("");
            if (kind.equals("finding") || kind.equals("regression") || check.equals("regression")) continue;
            String status = row.path("status").asText("");
            String name = row.path("name").asText("");
            var attempt = row.path("attempt");
            if (kind.isBlank() || check.isBlank() || name.isBlank() || !STATES.contains(status)
                    || !attempt.isIntegralNumber() || !attempt.canConvertToInt() || attempt.asInt() < 1)
                return null;
            String source = row.path("source").asText("");
            int line = source.isBlank() ? 0 : Math.max(0, row.path("line").asInt());
            result.add(new Verdict(new Identity(check, attempt.asInt(), kind, name, source, line),
                    status, row.path("detail").asText(""), row.path("executionEvidence")));
        }
        return result;
    }

    private static boolean coveredSelection(JsonNode config, List<Verdict> verdicts) {
        var checks = config.path("checks");
        var repeat = config.path("repeat");
        if (!checks.isArray() || checks.isEmpty() || !repeat.isIntegralNumber() || !repeat.canConvertToInt()
                || repeat.asInt() < 1 || repeat.asInt() > 10) return false;
        var selected = new java.util.HashSet<String>();
        for (JsonNode check : checks) {
            if (!check.isTextual() || check.asText().isBlank() || check.asText().equals("regression")
                    || !selected.add(check.asText())) return false;
        }
        var actual = new java.util.HashSet<Map.Entry<String,Integer>>();
        for (Verdict verdict : verdicts) {
            Identity key = verdict.key();
            if (!selected.contains(key.check()) || key.attempt() > repeat.asInt()) return false;
            actual.add(Map.entry(key.check(), key.attempt()));
        }
        return actual.size() == selected.size() * repeat.asInt();
    }

    private static Coverage coverage(List<Verdict> verdicts) {
        var counts = new HashMap<Identity, List<Integer>>();
        boolean behavior = false, opaque = false, interrupted = false;
        for (Verdict row : verdicts) {
            Identity key = row.key();
            int count = 1;
            JsonNode evidence = row.evidence();
            boolean typed = evidence.isObject() && "VERIFIED".equals(evidence.path("verificationStatus").asText());
            if (!typed) opaque = true;
            if (evidence.path("confirmedTestsExecuted").asBoolean(false)) {
                var counters = evidence.path("counts");
                var passed = counters.path("passed");
                var discovered = counters.path("discovered");
                if (!typed || !passed.isIntegralNumber() || !discovered.isIntegralNumber()
                        || !passed.canConvertToInt() || passed.asInt() < 1 || passed.asInt() != discovered.asInt()
                        || counters.path("failed").asLong(0) != 0 || counters.path("skipped").asLong(0) != 0
                        || counters.path("todo").asLong(0) != 0 || counters.path("cancelled").asLong(0) != 0) {
                    interrupted = true;
                    count = 0;
                } else {
                    behavior = true;
                    count = passed.asInt();
                }
            } else if (key.check().equals("unit") || key.kind().equals("unit")) opaque = true;
            counts.computeIfAbsent(key, ignored -> new ArrayList<>()).add(count);
        }
        counts.values().forEach(values -> values.sort(java.util.Comparator.reverseOrder()));
        return new Coverage(counts, behavior, opaque, interrupted);
    }

    /** Positive = native total known and clean; 0 = known incomplete; -1 = absent or ambiguous. */
    private static int nativeNodeCount(String detail) {
        Map<String,Integer> parts = new HashMap<>();
        for (String segment : detail.split("\\s*\\|\\s*")) {
            var match = NODE_COUNTER.matcher(segment.strip());
            if (!match.matches()) continue;
            try {
                if (parts.putIfAbsent(match.group(1), Integer.parseInt(match.group(2))) != null) return -1;
            } catch (NumberFormatException malformed) { return -1; }
        }
        if (parts.size() != 6) return -1;
        int tests = parts.get("tests");
        int passed = parts.get("pass");
        long other = (long) parts.get("fail") + parts.get("cancelled") + parts.get("skipped") + parts.get("todo");
        if (passed > tests || other > tests || (long) passed + other != tests) return -1;
        return other == 0 ? tests : 0;
    }

    private static TestResult skip(String detail) {
        return new TestResult("skip", "Regression comparison incomplete", true, detail, 0);
    }

    private static TestResult fail(String detail) {
        return new TestResult("regression", "Regression comparison", false, detail, 0);
    }
}
