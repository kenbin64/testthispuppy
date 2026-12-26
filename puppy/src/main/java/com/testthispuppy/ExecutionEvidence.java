package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Separate process lifecycle, verification and native case counts. */
record ExecutionEvidence(ExecutionStatus executionStatus, VerificationStatus verificationStatus,
        String runner, TestCounts counts, boolean confirmedTestsExecuted, String reason,
        String logPath, String logSha256, Integer exitCode, java.util.Map<String,String> nativeReports) {
    enum ExecutionStatus { NOT_RUN, COMPLETED, FAILED_TO_START, TIMED_OUT, BLOCKED, UNKNOWN }
    enum VerificationStatus { VERIFIED, FAILED, INCOMPLETE, UNVERIFIED }
    private static final ObjectMapper JSON = new ObjectMapper();

    ExecutionEvidence(ExecutionStatus executionStatus, VerificationStatus verificationStatus,
            String runner, TestCounts counts, boolean confirmedTestsExecuted, String reason,
            String logPath, String logSha256, Integer exitCode) {
        this(executionStatus, verificationStatus, runner, counts, confirmedTestsExecuted, reason,
                logPath, logSha256, exitCode, java.util.Map.of());
    }

    ExecutionEvidence withReports(java.util.List<NativeReportEvidence.Captured> reports) {
        var artifacts = new java.util.LinkedHashMap<String,String>();
        for (var report : reports) artifacts.put(report.path().toAbsolutePath().toString(), HeadlessRun.sha256(report.bytes()));
        return new ExecutionEvidence(executionStatus, verificationStatus, runner, counts, confirmedTestsExecuted,
                reason, logPath, logSha256, exitCode, java.util.Map.copyOf(artifacts));
    }

    static ExecutionEvidence nativeOutcome(ModuleProcess.Outcome outcome, String runner, TestCounts counts, String reason) {
        if (counts == null) counts = TestCounts.unknown();
        var verified = counts.hasFailures() ? VerificationStatus.FAILED
                : counts.knownIncomplete() && outcome.exit() == 5 ? VerificationStatus.INCOMPLETE
                : !outcome.ok() ? VerificationStatus.UNVERIFIED
                : counts.completePass() && outcome.lifecycle() == ExecutionStatus.COMPLETED ? VerificationStatus.VERIFIED
                : counts.knownIncomplete() ? VerificationStatus.INCOMPLETE : VerificationStatus.UNVERIFIED;
        boolean observed = counts.observed() && outcome.lifecycle() != ExecutionStatus.FAILED_TO_START;
        return new ExecutionEvidence(outcome.lifecycle(), verified, runner, counts, observed, reason,
                outcome.log().toAbsolutePath().toString(), outcome.logSha256(), outcome.exit() >= 0 ? outcome.exit() : null);
    }

    static ExecutionEvidence legacy(String kind, boolean passed, String detail) {
        boolean assertion = java.util.Set.of("browser-assertion", "api-assertion", "unit-assertion").contains(kind);
        if (assertion) return new ExecutionEvidence(ExecutionStatus.COMPLETED,
                passed ? VerificationStatus.VERIFIED : VerificationStatus.FAILED, kind, TestCounts.one(passed),
                true, detail, null, null, null);
        if (kind.equals("skip") || kind.equals("review")) return new ExecutionEvidence(ExecutionStatus.NOT_RUN,
                VerificationStatus.INCOMPLETE, kind, TestCounts.unknown(), false, detail, null, null, null);
        if (kind.equals("unit")) return new ExecutionEvidence(ExecutionStatus.UNKNOWN, VerificationStatus.UNVERIFIED,
                kind, TestCounts.unknown(), false, detail, null, null, null);
        return new ExecutionEvidence(ExecutionStatus.COMPLETED, passed ? VerificationStatus.VERIFIED : VerificationStatus.FAILED,
                kind, TestCounts.unknown(), false, detail, null, null, null);
    }

    ObjectNode json() {
        ObjectNode object = JSON.valueToTree(this);
        if (java.util.Set.of("browser-assertion", "api-assertion", "unit-assertion").contains(runner))
            object.put("assertionExecutionConfirmed", confirmedTestsExecuted);
        else if (confirmedTestsExecuted || counts.observed()) object.putNull("assertionExecutionConfirmed");
        else object.put("assertionExecutionConfirmed", false);
        return object;
    }
}
