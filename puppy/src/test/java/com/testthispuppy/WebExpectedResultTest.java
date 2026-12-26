package com.testthispuppy;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class WebExpectedResultTest {
    private static final TestResult PASS = new TestResult("unit-assertion","known value",true,"",0);
    private static final TestResult FAIL = new TestResult("unit-assertion","wrong value",false,"",0);
    private static final TestResult SKIP = new TestResult("skip","not run",true,"",0);

    @Test void explicitCountPredicatesUseOnlyObservedRows() {
        assertTrue(WebExpectedResult.check(List.of(PASS, FAIL, SKIP), "passed=1, failed=1, skipped=1").passed());
        assertFalse(WebExpectedResult.check(List.of(PASS, FAIL, SKIP), "failed=0").passed());
    }

    @Test void allPassRequiresExecutedPassingChecksAndNoSkippedChecks() {
        assertTrue(WebExpectedResult.check(List.of(PASS), "All pass").passed());
        assertFalse(WebExpectedResult.check(List.of(PASS, SKIP), "all pass").passed());
        assertFalse(WebExpectedResult.check(List.of(FAIL), "all pass").passed());
        assertEquals("skip", WebExpectedResult.check(List.of(), "all pass").kind());
    }

    @Test void proseOrAmbiguousPredicateIsAnExplicitSkipNotAClaimOfBehavior() {
        for (String text : List.of("return 15", "passed=1, passed=2", "failed=999999999999", "", "failed=0,")) {
            TestResult result = WebExpectedResult.check(List.of(PASS), text);
            assertEquals("skip", result.kind(), text);
        }
    }
    @Test void ambiguousResultsAreNotPassedOrFailed() {
        var review = new TestResult("review", "Potential issue", true, "Ambiguous - check code", 0);
        assertFalse(WebExpectedResult.check(List.of(PASS, review), "all pass").passed());
        assertTrue(WebExpectedResult.check(List.of(PASS, review), "passed=1, failed=0, review=1").passed());
    }
    @Test void unknownUnitExecutionCannotSatisfyExpectedAllPass() {
        var opaque = new TestResult("unit", "Unverified custom command", true, "", 0);
        assertFalse(WebExpectedResult.check(List.of(opaque), "all pass").passed());
        assertTrue(WebExpectedResult.check(List.of(opaque), "passed=0, skipped=1").passed());
    }
}

