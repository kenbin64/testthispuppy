package com.testthispuppy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** An explicit expectation about observed result counts, not an interpretation of business requirements. */
final class WebExpectedResult {
    private static final Pattern RULE = Pattern.compile("(passed|failed|skipped|review)\\s*=\\s*([0-9]{1,9})");
    private WebExpectedResult() {}

    static TestResult check(List<TestResult> rows, String expected) {
        long passed = rows.stream().filter(r -> r.passed() && !r.kind().equals("skip") && !r.kind().equals("review") && !unverified(r)).count();
        long failed = rows.stream().filter(r -> !r.passed()).count();
        long skipped = rows.stream().filter(r -> r.passed() && (r.kind().equals("skip") || (!r.kind().equals("review") && unverified(r)))).count();
        long review = rows.stream().filter(r -> r.passed() && r.kind().equals("review")).count();
        String rule = expected == null ? "" : expected.strip().toLowerCase(Locale.ROOT);
        String actual = "Actual: passed=" + passed + ", failed=" + failed + ", skipped=" + skipped + ", review=" + review + ".";
        if (rows.isEmpty()) return new TestResult("skip", "Expected result", true,
                "No selected test emitted a result to compare. " + actual, 0);
        if (rule.equals("all pass") || rule.equals("all passed")) {
            boolean met = passed > 0 && failed == 0 && skipped == 0 && review == 0;
            return new TestResult("expected", "Expected all pass", met, actual, 0);
        }
        Map<String, Long> want = new LinkedHashMap<>();
        if (rule.length() <= 200) {
            for (String part : rule.split(",", -1)) {
                var matcher = RULE.matcher(part.strip());
                if (!matcher.matches() || want.putIfAbsent(matcher.group(1), Long.parseLong(matcher.group(2))) != null) {
                    return unmeasured(actual);
                }
            }
        }
        if (want.isEmpty()) return unmeasured(actual);
        Map<String, Long> observed = Map.of("passed", passed, "failed", failed, "skipped", skipped, "review", review);
        boolean met = want.entrySet().stream().allMatch(entry -> entry.getValue().equals(observed.get(entry.getKey())));
        return new TestResult("expected", "Expected counts: " + rule, met, actual, 0);
    }

    private static boolean unverified(TestResult row) {
        return java.util.Set.of(ExecutionEvidence.VerificationStatus.UNVERIFIED, ExecutionEvidence.VerificationStatus.INCOMPLETE)
                .contains(row.executionEvidence().verificationStatus());
    }

    private static TestResult unmeasured(String actual) {
        return new TestResult("skip", "Expected result needs an assertion", true,
                "Stored as a review note, not evaluated. Use 'all pass' or count rules like 'failed=0, skipped=0', "
                        + "or encode specific behavior in a project test. " + actual, 0);
    }
}

