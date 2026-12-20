package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RegressionComparisonTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test void stableNativeVerdictsPassAndIgnorePriorRegressionAndAdvisoryRows() {
        var baseline = workflow("unit", "expected");
        row(baseline,"unit","unit","CartTest.total", "pass", "Passed in Surefire.");
        row(baseline,"expected","expected","Expected result", "pass", "all pass");
        row(baseline,"quality","finding","Advisory", "repair", "");
        row(baseline,"regression","skip","Old comparison", "skip", "");
        var current = workflow("unit", "expected");
        row(current,"expected","expected","Expected result", "pass", "all pass");
        row(current,"unit","unit","CartTest.total", "pass", "Passed in Surefire.").put("millis", 55);
        var result = RegressionComparison.compare(baseline, current);
        assertEquals("regression", result.kind());
        assertTrue(result.passed(), result.detail());
    }

    @Test void changedProfilePreventsComparison() {
        var baseline = browserWorkflow();
        var current = browserWorkflow();
        ((ObjectNode) current.path("configuration")).put("testFingerprint", "changed-test");
        assertEquals("skip", RegressionComparison.compare(baseline, current).kind());
    }

    @Test void unavailableSourceFingerprintCannotBecomeItsOwnMatchingBaseline() {
        var report = browserWorkflow();
        ((ObjectNode) report.path("configuration")).put("testSourceFingerprint", "unavailable");
        assertEquals("skip", RegressionComparison.compare(report, report).kind());
    }

    @Test void missingPriorAssertionIsAFailureEvenWithOtherPassingAssertions() {
        var baseline = browserWorkflow();
        row(baseline,"browser","browser-assertion","active total", "pass", "");
        var result = RegressionComparison.compare(baseline, browserWorkflow());
        assertEquals("regression",result.kind());
        assertFalse(result.passed());
        assertTrue(result.detail().contains("active total"));
    }

    @Test void newActualFailureIsNotDisguisedAsSkipOrMatch() {
        var current = browserWorkflow().put("exitCode",1);
        row(current,"browser","browser-assertion","new alert", "fail", "div was visible");
        var result = RegressionComparison.compare(browserWorkflow(), current);
        assertEquals("regression",result.kind());
        assertFalse(result.passed());
        assertTrue(result.detail().contains("new alert"));
    }

    @Test void skippedBaselineAndNewlySkippedCurrentAreNeverGreen() {
        var baseline = browserWorkflow();
        row(baseline,"browser","skip","not executed", "skip", "");
        assertEquals("skip", RegressionComparison.compare(baseline, browserWorkflow()).kind());
        assertEquals("skip", RegressionComparison.compare(browserWorkflow(), baseline).kind());
    }

    @Test void recognizedNativeNodeSummariesDetectReducedCoverageAndSkipWithoutEvidence() {
        var matching = RegressionComparison.compare(nodeWorkflow(summary("#", 5)), nodeWorkflow(summary("?", 5)));
        assertEquals("regression", matching.kind());
        assertTrue(matching.passed());
        var fewer = RegressionComparison.compare(nodeWorkflow(summary("#", 5)), nodeWorkflow(summary("\u2139", 4)));
        assertFalse(fewer.passed());
        assertTrue(fewer.detail().contains("fell from 5 to 4"));
        assertEquals("skip", RegressionComparison.compare(nodeWorkflow(summary("#", 5)), nodeWorkflow("Completed: command exit 0")).kind());
        assertEquals("skip", RegressionComparison.compare(nodeWorkflow(summary("#", 0)), nodeWorkflow(summary("#", 1))).kind());
        var hiddenSkip = summary("#", 5).replace("pass 5", "pass 4").replace("skipped 0", "skipped 1");
        assertEquals("skip", RegressionComparison.compare(nodeWorkflow(summary("#", 5)), nodeWorkflow(hiddenSkip)).kind());
    }

    @Test void projectRequiresBehaviorAndAllConfiguredAttempts() {
        var syntactic = workflow("code");
        row(syntactic,"code","syntax","Works", "pass", "");
        assertEquals("skip", RegressionComparison.compare(syntactic, syntactic).kind());
        var repeated = browserWorkflow();
        ((ObjectNode) repeated.path("configuration")).put("repeat", 2);
        assertEquals("skip", RegressionComparison.compare(repeated, repeated).kind());
        row(repeated,"browser","browser-assertion","expected status", "pass", "").put("attempt",2);
        assertEquals("regression", RegressionComparison.compare(repeated, repeated).kind());
    }

    private static ObjectNode browserWorkflow() {
        var report = workflow("browser");
        row(report,"browser","browser-assertion","expected status", "pass", "");
        return report;
    }

    private static ObjectNode nodeWorkflow(String detail) {
        var report = workflow("unit");
        row(report,"unit","unit","npm test", "pass", detail);
        return report;
    }

    private static String summary(String prefix, int count) {
        return "Completed: detailed output | " + prefix + " tests " + count
                + " | " + prefix + " suites 0 | " + prefix + " pass " + count
                + " | " + prefix + " fail 0 | " + prefix + " cancelled 0 | " + prefix + " skipped 0 | "
                + prefix + " todo 0 | " + prefix + " duration_ms 112 (log: npm-test.log)";
    }

    private static ObjectNode workflow(String... checks) {
        var report = JSON.createObjectNode().put("done",true).put("exitCode",0);
        report.putArray("rows");
        var config = report.putObject("configuration").put("kind","project").put("target","sample")
                .put("testFingerprint","unchanged").put("repeat",1);
        var selected = config.putArray("checks");
        for (String check : checks) selected.add(check);
        return report;
    }

    private static ObjectNode row(ObjectNode report, String check, String kind, String name, String status, String detail) {
        return report.withArray("rows").addObject().put("kind",kind).put("check",check)
                .put("name",name).put("status",status).put("detail",detail).put("attempt",1);
    }
}
