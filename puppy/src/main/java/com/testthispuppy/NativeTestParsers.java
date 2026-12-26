package com.testthispuppy;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.*;

/** Validates complete, freshly captured native reports. The caller owns freshness and process status. */
final class NativeTestParsers {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final long MAX_COUNT = 10_000_000;
    private NativeTestParsers() {}

    /** Null means no verified counts. Unknown categories remain null, never inferred as zero. */
    static TestCounts parse(String runner, String report) {
        if (runner == null || report == null || report.isBlank() || report.length() > 16_000_000) return null;
        try {
            return switch (runner.toLowerCase(Locale.ROOT)) {
                case "junit", "surefire", "failsafe", "gradle", "pytest" -> junit(xml(report)).counts(false, false);
                case "trx", "dotnet" -> trx(xml(report)).counts(false, true);
                case "jest", "vitest" -> jest(JSON.readTree(report));
                case "mocha" -> mocha(JSON.readTree(report));
                case "unittest" -> ProjectModules.unittestReport(report);
                default -> null;
            };
        } catch (Exception ignored) { return null; }
    }

    private record Totals(long passed, long failed, long skipped, long todo, long cancelled) {
        long total() { return passed + failed + skipped + todo + cancelled; }
        Totals plus(Totals b) {
            Totals sum = new Totals(passed+b.passed, failed+b.failed, skipped+b.skipped, todo+b.todo, cancelled+b.cancelled);
            require(sum.total() <= MAX_COUNT);
            return sum;
        }
        TestCounts counts(boolean knowsTodo, boolean knowsCancelled) {
            return new TestCounts(total(), passed, failed, skipped, knowsTodo ? todo : null, knowsCancelled ? cancelled : null);
        }
    }
    private static final Totals ZERO = new Totals(0,0,0,0,0);
    private static Totals outcome(String value) {
        return switch (value) {
            case "passed" -> new Totals(1,0,0,0,0);
            case "failed" -> new Totals(0,1,0,0,0);
            case "skipped" -> new Totals(0,0,1,0,0);
            case "todo" -> new Totals(0,0,0,1,0);
            case "cancelled" -> new Totals(0,0,0,0,1);
            default -> throw new IllegalArgumentException("Unknown outcome");
        };
    }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("Invalid native report"); }
    private static long nonnegative(String value) {
        require(value.matches("[0-9]+"));
        long result = Long.parseLong(value);
        require(result <= MAX_COUNT);
        return result;
    }
    private static long attr(Element el, String key) { return nonnegative(el.getAttribute(key)); }
    private static void optionalAttr(Element el, String key, long expected) {
        if (el.hasAttribute(key)) require(attr(el,key) == expected);
    }
    private static Element xml(String report) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new DefaultHandler());
        // Character readers do not strip the UTF-8 BOM emitted by VSTest.
        if (report.startsWith("\uFEFF")) report = report.substring(1);
        return builder.parse(new InputSource(new StringReader(report))).getDocumentElement();
    }
    private static List<Element> children(Element parent, String name) {
        List<Element> result = new ArrayList<>();
        for (var n = parent.getFirstChild(); n != null; n=n.getNextSibling()) {
            if (n instanceof Element el && name.equals(el.getLocalName())) result.add(el);
        }
        return result;
    }
    private static Element single(Element parent, String name) {
        var values = children(parent,name); require(values.size()==1); return values.getFirst();
    }
    private static Totals junit(Element root) {
        String name = root.getLocalName();
        require(name.equals("testsuites") || name.equals("testsuite"));
        Totals sum = ZERO;
        long failures=0, errors=0;
        if (name.equals("testsuite")) {
            require(children(root,"testsuite").isEmpty()); // nested suite format is not certified
            for (Element test: children(root,"testcase")) {
                require(test.hasAttribute("name") && !test.getAttribute("name").isBlank());
                int f=children(test,"failure").size(), e=children(test,"error").size(), s=children(test,"skipped").size();
                require(f+e+s <= 1);
                require(children(test,"flakyFailure").isEmpty() && children(test,"flakyError").isEmpty()
                        && children(test,"rerunFailure").isEmpty() && children(test,"rerunError").isEmpty());
                failures += f; errors += e;
                sum=sum.plus(outcome(f+e>0 ? "failed" : s>0 ? "skipped" : "passed"));
            }
            require(attr(root,"tests") == sum.total());
            require(attr(root,"failures")==failures && attr(root,"errors")==errors);
            optionalAttr(root,"skipped",sum.skipped);
            optionalAttr(root,"disabled",sum.skipped);
        } else {
            require(children(root,"testcase").isEmpty());
            var suites=children(root,"testsuite"); require(!suites.isEmpty());
            for (Element suite:suites) {
                sum=sum.plus(junit(suite)); failures+=attr(suite,"failures"); errors+=attr(suite,"errors");
            }
            optionalAttr(root,"tests",sum.total()); optionalAttr(root,"failures",failures);
            optionalAttr(root,"errors",errors); optionalAttr(root,"skipped",sum.skipped);
        }
        require(root.getElementsByTagNameNS("*", "testcase").getLength() == sum.total());
        return sum;
    }
    private static Totals trx(Element root) {
        require("TestRun".equals(root.getLocalName()));
        require("http://microsoft.com/schemas/VisualStudio/TeamTest/2010".equals(root.getNamespaceURI()));
        Element summary=single(root,"ResultSummary"), counters=single(summary,"Counters");
        Element results=single(root,"Results");
        Totals sum=ZERO; long rawFailed=0,error=0,timeout=0,aborted=0,notExecuted=0;
        Set<String> ids=new HashSet<>();
        for (Element test:children(results,"UnitTestResult")) {
            require(test.hasAttribute("executionId") && !test.getAttribute("executionId").isBlank()
                    && ids.add(test.getAttribute("executionId")));
            require(children(test,"InnerResults").isEmpty());
            String status=test.getAttribute("outcome");
            switch (status) {
                case "Passed" -> sum=sum.plus(outcome("passed"));
                case "Failed" -> { rawFailed++; sum=sum.plus(outcome("failed")); }
                case "Error" -> { error++; sum=sum.plus(outcome("failed")); }
                case "Timeout" -> { timeout++; sum=sum.plus(outcome("failed")); }
                case "Aborted" -> { aborted++; sum=sum.plus(outcome("cancelled")); }
                case "NotExecuted" -> { notExecuted++; sum=sum.plus(outcome("skipped")); }
                default -> throw new IllegalArgumentException("Unsupported TRX outcome");
            }
        }
        require(attr(counters,"total")==sum.total() && attr(counters,"executed")==sum.total()-notExecuted);
        require(attr(counters,"passed")==sum.passed && attr(counters,"failed")==rawFailed);
        // VSTest 17.14.1 reports notExecuted=0 for skipped xUnit cases; total-executed and explicit outcomes still reconcile.
        require(attr(counters,"notExecuted")==notExecuted || attr(counters,"notExecuted")==0);
        optionalAttr(counters,"error",error); optionalAttr(counters,"timeout",timeout); optionalAttr(counters,"aborted",aborted);
        for (String other:List.of("inconclusive","passedButRunAborted","notRunnable","disconnected","warning","completed","inProgress","pending")) optionalAttr(counters,other,0);
        String result=summary.getAttribute("outcome");
        require(Set.of("Completed","Passed","Failed","Aborted","Error","Timeout").contains(result));
        if (result.equals("Passed")) require(sum.failed==0 && sum.cancelled==0);
        return sum;
    }
    private static long number(JsonNode root,String key) {
        JsonNode n=root.path(key); require(n.isIntegralNumber() && n.canConvertToLong());
        long v=n.longValue(); require(v>=0 && v<=MAX_COUNT); return v;
    }
    private static JsonNode array(JsonNode root,String key) { JsonNode a=root.path(key); require(a.isArray()); return a; }
    private static void optionalNumber(JsonNode root,String key,long expected) { if(root.has(key)) require(number(root,key)==expected); }
    private static TestCounts jest(JsonNode root) {
        require(root.isObject()); Totals sum=ZERO;
        JsonNode suites=array(root,"testResults");
        if (root.has("numTotalTestSuites")) require(number(root,"numTotalTestSuites")==suites.size());
        optionalNumber(root,"numRuntimeErrorTestSuites",0);
        for (JsonNode suite:suites) {
            long failedBefore=sum.failed;
            for (JsonNode test:array(suite,"assertionResults")) {
                require(test.path("title").isTextual());
                String value=switch(test.path("status").asText()) {
                    case "passed" -> "passed"; case "failed" -> "failed";
                    case "pending", "disabled", "skipped" -> "skipped"; case "todo" -> "todo";
                    case "cancelled" -> "cancelled"; default -> throw new IllegalArgumentException("Unsupported test status");
                };
                sum=sum.plus(outcome(value));
            }
            if (suite.path("status").asText().equals("failed")) require(sum.failed>failedBefore);
            if (suite.path("status").asText().equals("passed")) require(sum.failed==failedBefore);
        }
        require(number(root,"numTotalTests")==sum.total() && number(root,"numPassedTests")==sum.passed
                && number(root,"numFailedTests")==sum.failed && number(root,"numPendingTests")==sum.skipped);
        require(number(root,"numTodoTests")==sum.todo);
        optionalNumber(root,"numCancelledTests",sum.cancelled);
        require(root.path("success").isBoolean());
        if(root.path("success").booleanValue()) require(sum.failed==0 && sum.cancelled==0);
        if(root.has("wasInterrupted")) require(root.path("wasInterrupted").isBoolean() && !root.path("wasInterrupted").booleanValue());
        // A suite abort/setup error can make success false even with no reported failing assertion.
        if(!root.path("success").booleanValue() && sum.failed==0 && sum.cancelled==0) return null;
        return sum.counts(true,root.has("numCancelledTests") || sum.cancelled>0);
    }
    private static TestCounts mocha(JsonNode root) {
        JsonNode stats=root.path("stats"); require(stats.isObject());
        require(stats.path("end").isTextual() && !stats.path("end").asText().isBlank());
        long p=array(root,"passes").size(), f=array(root,"failures").size(), s=array(root,"pending").size();
        long n=array(root,"tests").size();
        require(number(stats,"tests")==n && number(stats,"passes")==p && number(stats,"failures")==f
                && number(stats,"pending")==s && n==p+f+s);
        Map<JsonNode,Integer> partition=new HashMap<>();
        for(String key:List.of("passes","failures","pending")) for(JsonNode row:array(root,key)) partition.merge(row,1,Integer::sum);
        for(JsonNode row:array(root,"tests")) { Integer count=partition.get(row); require(count!=null && count>0); if(count==1)partition.remove(row);else partition.put(row,count-1); }
        require(partition.isEmpty());
        return new TestCounts(n,p,f,s,null,null);
    }
}
