package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeReportEvidenceTest {
    @Test void oversizedFreshArtifactRemainsUnresolvedAndCannotMaskKnownFailures(@TempDir Path root) throws Exception {
        var report = Files.createDirectory(root.resolve("incoming"));
        String valid = "<testsuite tests='1' failures='0' errors='0'><testcase name='ok'/></testsuite>";
        Files.writeString(report.resolve("good.xml"), valid);
        Files.write(report.resolve("oversized.xml"), new byte[16_000_001]);
        var captures = NativeReportEvidence.fresh(report, f -> f.toString().endsWith(".xml"), Map.of(), 0,
                root.resolve("evidence"), "junit");
        assertEquals(2, captures.size());
        var counts = NativeReportEvidence.sum(captures);
        assertNotNull(counts);
        assertFalse(counts.completePass());
        assertEquals(1L, counts.passed());
        assertNull(counts.discovered());
        var stale = NativeReportEvidence.snapshot(report, f -> f.toString().endsWith(".xml"));
        var next = NativeReportEvidence.fresh(report, f -> f.toString().endsWith(".xml"), stale,
                System.currentTimeMillis() + 500, root.resolve("next"), "junit");
        assertTrue(next.isEmpty());
    }
    @Test void malformedNestedGhostTestCannotBecomeAnExecutedCase() {
        assertNull(NativeTestParsers.parse("surefire",
                "<testsuite tests='0' failures='0' errors='0'><properties><testcase name='ghost'/></properties></testsuite>"));
    }
    @Test void unittestStructuredResultNeverTrustsConsoleSummary() {
        assertNull(ProjectModules.unittestReport("Ran 1 test in 0.000s\n\nOK"));
        var skipped = ProjectModules.unittestReport("{\"discovered\":1,\"passed\":0,\"failed\":0,\"skipped\":1,\"todo\":0,\"cancelled\":0,\"infrastructureErrors\":0,\"complete\":true}");
        assertNotNull(skipped);
        assertFalse(skipped.completePass());
        assertFalse(skipped.observed());
    }
}
