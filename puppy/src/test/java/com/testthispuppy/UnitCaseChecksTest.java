package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class UnitCaseChecksTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path temp;

    private static void requireNode() throws Exception {
        try {
            Process node = new ProcessBuilder("node", "--version").start();
            Assumptions.assumeTrue(node.waitFor(5, TimeUnit.SECONDS) && node.exitValue() == 0,
                    "Node is not installed.");
        } catch (java.io.IOException e) {
            Assumptions.assumeTrue(false, "Node is not installed.");
        }
    }

    @Test void actualResultsAndErrorsAreComparedByNode() throws Exception {
        requireNode();
        Files.writeString(temp.resolve("cart.cjs"), """
                exports.checkout = async function checkout(lines) {
                  if (!Array.isArray(lines)) throw new TypeError("Cart must be an array");
                  const subtotalCents = lines.reduce((sum,line)=>sum+line.priceCents*line.quantity,0);
                  const taxCents=Math.round(subtotalCents*0.0825);
                  return {subtotalCents,taxCents,totalCents:subtotalCents+taxCents};
                };
                """);
        var plan = UnitCaseChecks.parse(JSON.readTree("""
                {"file":"cart.cjs","exportName":"checkout","cases":[
                  {"name":"two units","args":[[{"priceCents":500,"quantity":2}]],
                   "expected":{"subtotalCents":1000,"taxCents":83,"totalCents":1083}},
                  {"name":"red assertion","args":[[{"priceCents":500,"quantity":2}]],
                   "expected":{"subtotalCents":500,"taxCents":41,"totalCents":541}},
                  {"name":"invalid input","args":[null],"expectedError":"must be an array"},
                  {"name":"wrong error","args":[null],"expectedError":"not found"}
                ]}
                """), temp);
        var results = UnitCaseChecks.run(plan, temp);
        assertEquals(4, results.size());
        assertTrue(results.get(0).passed(), results.get(0).detail());
        assertEquals("unit", results.get(0).kind());
        assertFalse(results.get(1).passed(), results.get(1).detail());
        assertTrue(results.get(1).detail().contains("1083"), results.get(1).detail());
        assertTrue(results.get(1).detail().contains("541"), results.get(1).detail());
        assertTrue(results.get(2).passed(), results.get(2).detail());
        assertFalse(results.get(3).passed(), results.get(3).detail());
    }

    @Test void rejectsEscapingModulePathAndAmbiguousExpectations() throws Exception {
        Files.writeString(temp.resolve("cart.cjs"), "exports.checkout = () => null;");
        ObjectNode spec = (ObjectNode) JSON.readTree("""
                {"file":"cart.cjs","exportName":"checkout","cases":[
                  {"name":"null","args":[],"expected":null}
                ]}
                """);
        assertNotNull(UnitCaseChecks.parse(spec, temp));
        spec.put("file", "../cart.cjs");
        assertThrows(IllegalArgumentException.class, () -> UnitCaseChecks.parse(spec, temp));
        spec.put("file", temp.resolve("cart.cjs").toString());
        assertThrows(IllegalArgumentException.class, () -> UnitCaseChecks.parse(spec, temp));
        spec.put("file", "cart.cjs");
        spec.put("exportName", "constructor");
        assertThrows(IllegalArgumentException.class, () -> UnitCaseChecks.parse(spec, temp));
        spec.put("exportName", "checkout");
        ((ObjectNode) spec.path("cases").get(0)).put("expectedError", "bad input");
        assertThrows(IllegalArgumentException.class, () -> UnitCaseChecks.parse(spec, temp));
    }

    @Test void missingExportAndNeverSettledPromiseHaveNoConfirmedAssertion() throws Exception {
        requireNode();
        Files.writeString(temp.resolve("cart.cjs"), "exports.pending = () => new Promise(()=>{});");
        ObjectNode spec = (ObjectNode) JSON.readTree("""
                {"file":"cart.cjs","exportName":"missing","cases":[
                  {"name":"case","args":[],"expected":null}
                ]}
                """);
        assertEquals("skip", UnitCaseChecks.run(UnitCaseChecks.parse(spec, temp), temp).getFirst().kind());
        spec.put("exportName","pending");
        var result = UnitCaseChecks.run(UnitCaseChecks.parse(spec, temp), temp).getFirst();
        assertEquals("skip", result.kind(), result.detail());
        assertEquals(ExecutionEvidence.ExecutionStatus.TIMED_OUT, result.executionEvidence().executionStatus());
        assertEquals(ExecutionEvidence.VerificationStatus.UNVERIFIED, result.executionEvidence().verificationStatus());
        assertFalse(result.executionEvidence().confirmedTestsExecuted());
    }
    @Test void timeoutBeforeComparisonIsUnverifiedEvenIfFunctionStarted(@TempDir Path temp) throws Exception {
        try { assertTrue(new ProcessBuilder("node","--version").start().waitFor(5, TimeUnit.SECONDS)); }
        catch (java.io.IOException unavailable) { org.junit.jupiter.api.Assumptions.abort("Node unavailable"); }
        Files.writeString(temp.resolve("slow.cjs"), "exports.wait = async () => { await new Promise(r => setTimeout(r, 8000)); return 1; };");
        var json = new ObjectMapper().readTree("{\"file\":\"slow.cjs\",\"exportName\":\"wait\",\"cases\":[{\"name\":\"timeout\",\"args\":[],\"expected\":1}]}");
        var result = UnitCaseChecks.run(UnitCaseChecks.parse(json, temp), temp).getFirst();
        assertEquals("skip", result.kind());
        assertEquals(ExecutionEvidence.ExecutionStatus.TIMED_OUT, result.executionEvidence().executionStatus());
        assertFalse(result.executionEvidence().confirmedTestsExecuted());
    }
}
