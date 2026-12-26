package com.testthispuppy;

/** One observed check result; structured evidence is independent of its legacy verdict. */
public record TestResult(String kind, String name, boolean passed, String detail, long millis,
                         ExecutionEvidence executionEvidence) {
    public TestResult(String kind, String name, boolean passed, String detail, long millis) {
        this(kind, name, passed, detail, millis, ExecutionEvidence.legacy(kind, passed, detail));
    }
    TestResult withReports(java.util.List<NativeReportEvidence.Captured> reports) {
        return new TestResult(kind, name, passed, detail, millis, executionEvidence.withReports(reports));
    }
}
