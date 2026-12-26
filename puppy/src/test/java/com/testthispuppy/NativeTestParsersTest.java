package com.testthispuppy;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class NativeTestParsersTest {
    private static final String JUNIT = """
            <testsuites tests="4" failures="1" errors="1" skipped="1">
              <testsuite tests="4" failures="1" errors="1" skipped="1">
                <testcase name="works"/><testcase name="fails"><failure/></testcase>
                <testcase name="error"><error/></testcase><testcase name="skip"><skipped/></testcase>
              </testsuite>
            </testsuites>
            """;
    private static final String JEST = """
            {"success":false,"numTotalTests":4,"numPassedTests":1,"numFailedTests":1,
            "numPendingTests":1,"numTodoTests":1,"testResults":[{"assertionResults":[
              {"title":"ok","status":"passed"},{"title":"bad","status":"failed"},
              {"title":"skip","status":"pending"},{"title":"later","status":"todo"}]}]}
            """;
    private static final String TRX = """
            <TestRun xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010">
              <Results><UnitTestResult executionId="1" outcome="Passed"/><UnitTestResult executionId="2" outcome="Failed"/>
               <UnitTestResult executionId="3" outcome="NotExecuted"/><UnitTestResult executionId="4" outcome="Aborted"/></Results>
              <ResultSummary outcome="Failed"><Counters total="4" executed="3" passed="1" failed="1" notExecuted="1" aborted="1"/></ResultSummary>
            </TestRun>
            """;
    private static final String MOCHA = """
            {"stats":{"tests":3,"passes":1,"failures":1,"pending":1,"end":"2026-12-26T00:00:00Z"},
            "tests":[{"title":"a"},{"title":"b"},{"title":"c"}],"passes":[{"title":"a"}],"failures":[{"title":"b"}],"pending":[{"title":"c"}]}
            """;
    @Test void junitReconcilesCasesAndSeparatesSkipped() {
        for(String runner:new String[]{"junit","surefire","failsafe","gradle","pytest"})
            assertEquals(new TestCounts(4L,1L,2L,1L,null,null),NativeTestParsers.parse(runner,JUNIT));
        assertEquals(new TestCounts(0L,0L,0L,0L,null,null),NativeTestParsers.parse("junit","<testsuite tests='0' failures='0' errors='0'/>"));
    }
    @Test void refusesBrokenXmlCountsRetriesAndExternalEntities() {
        assertNull(NativeTestParsers.parse("junit",JUNIT.replace("tests=\"4\"","tests=\"5\"")));
        assertNull(NativeTestParsers.parse("junit",JUNIT.replace("<failure/>","<failure/><skipped/>")));
        assertNull(NativeTestParsers.parse("junit",JUNIT.replace("<failure/>","<failure/><flakyFailure/>")));
        assertNull(NativeTestParsers.parse("junit",JUNIT.substring(0,JUNIT.length()-20)));
        assertNull(NativeTestParsers.parse("junit","<!DOCTYPE testsuite [<!ENTITY x SYSTEM 'file:///C:/Windows/win.ini'>]><testsuite tests='0' failures='0' errors='0'>&x;</testsuite>"));
    }
    @Test void jestAndVitestReconcileCompleteAssertions() {
        for(String runner:new String[]{"jest","vitest"})
            assertEquals(new TestCounts(4L,1L,1L,1L,1L,null),NativeTestParsers.parse(runner,JEST));
        assertNull(NativeTestParsers.parse("jest",JEST.replace("\"success\":false","\"success\":true")));
        assertNull(NativeTestParsers.parse("jest",JEST.replace("\"numTotalTests\":4","\"numTotalTests\":3")));
        assertNull(NativeTestParsers.parse("jest",JEST.replace("\"numTotalTests\":4","\"numTotalTests\":4,\"numTotalTests\":4")));
        assertNull(NativeTestParsers.parse("jest",JEST+"{}"));
        assertNull(NativeTestParsers.parse("jest",JEST.replace("\"success\":false","\"success\":false,\"numRuntimeErrorTestSuites\":1")));
        assertNull(NativeTestParsers.parse("jest",JEST.replace("\"success\":false","\"success\":false,\"numTotalTestSuites\":2")));
        assertEquals(new TestCounts(4L,1L,1L,1L,0L,1L),NativeTestParsers.parse("jest",JEST.replace("\"numTodoTests\":1","\"numTodoTests\":0").replace("\"status\":\"todo\"","\"status\":\"cancelled\"")));
        assertNull(NativeTestParsers.parse("jest",JEST.replace("\"success\":false","\"success\":false,\"wasInterrupted\":true")));
    }
    @Test void trxDistinguishesAbortedAndNotExecuted() {
        assertEquals(new TestCounts(4L,1L,1L,1L,null,1L),NativeTestParsers.parse("trx",TRX));
        assertNull(NativeTestParsers.parse("trx",TRX.replace("executed=\"3\"","executed=\"4\"")));
        assertNull(NativeTestParsers.parse("trx",TRX.replace("executionId=\"4\"","executionId=\"1\"")));
        assertNull(NativeTestParsers.parse("trx",TRX.replace("Aborted\"/>","Unknown\"/>")));
    }
    @Test void mochaReconcilesStatusPartition() {
        assertEquals(new TestCounts(3L,1L,1L,1L,null,null),NativeTestParsers.parse("mocha",MOCHA));
        assertNull(NativeTestParsers.parse("mocha",MOCHA.replace("\"pending\":[{\"title\":\"c\"}]","\"pending\":[{\"title\":\"a\"}]")));
    }
    @Test void unknownAndSuccessTextAreNotProof() {
        for(String runner:new String[]{"junit","jest","vitest","mocha","trx","pytest","unknown"})
            assertNull(NativeTestParsers.parse(runner,"3 passed, 0 failed"));
    }
    @Test void realReportFilesWhenProvided() throws Exception {
        // Explicit optional local fixture paths generated by native runners outside the checkout.
        for(String runner:new String[]{"pytest","trx","surefire","vitest"}) {
            String fixture=System.getProperty("native.fixture."+runner);
            if(fixture!=null) {
                TestCounts result=NativeTestParsers.parse(runner,Files.readString(Path.of(fixture)));
                assertNotNull(result,runner);
                assertEquals(runner.equals("vitest") ? 4L : 3L,result.discovered()); assertEquals(1L,result.passed());
                if(runner.equals("vitest")) assertEquals(1L,result.todo());
                assertEquals(1L,result.failed()); assertEquals(1L,result.skipped());
            }
        }
    }
}
