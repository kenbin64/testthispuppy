package com.testthispuppy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/** Prints the results as a table and writes them to a JSON file for other tools to read. */
public final class Reporter {
    private Reporter() {
    }

    private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

    static boolean skipped(TestResult result) {
        return result.passed() && ("skip".equals(result.kind()) || (!"review".equals(result.kind()) &&
                java.util.Set.of(ExecutionEvidence.VerificationStatus.UNVERIFIED, ExecutionEvidence.VerificationStatus.INCOMPLETE).contains(result.executionEvidence().verificationStatus())));
    }

    private static boolean review(TestResult result) { return result.passed() && "review".equals(result.kind()); }

    private static String status(TestResult result) {
        return skipped(result) ? "SKIP" : review(result) ? "REVIEW" : result.passed() ? "PASS" : "FAIL";
    }

    public static void print(List<TestResult> results) {
        System.out.println();
        for (TestResult r : results) {
            System.out.printf("  %-4s  %-8s %-34s %5d ms  %s%n", status(r), r.kind(), r.name(), r.millis(), r.detail());
        }
        long skipped = results.stream().filter(Reporter::skipped).count();
        long review = results.stream().filter(Reporter::review).count();
        long failed = results.stream().filter(r -> !r.passed()).count();
        System.out.printf("%n  %d passed, %d failed%s%n%n", results.size() - skipped - failed - review, failed,
                (skipped == 0 ? "" : ", " + skipped + " skipped") + (review == 0 ? "" : ", " + review + " need review"));
    }

    public static void write(List<TestResult> results, Path file) throws IOException {
        write(results, file, List.of());
    }

    static void write(List<TestResult> results, Path file, List<com.fasterxml.jackson.databind.node.ObjectNode> webRows) throws IOException {
        var report = JSON.createObjectNode().put("ranAt", LocalDateTime.now().withNano(0).toString());
        long skipped = results.stream().filter(Reporter::skipped).count();
        long review = results.stream().filter(Reporter::review).count();
        long failed = results.stream().filter(r -> !r.passed()).count();
        report.put("passed", results.size() - skipped - failed - review).put("failed", failed).put("skipped", skipped).put("review", review);
        var array = report.putArray("results");
        var evidence = webRows.stream().filter(Reporter::verdict).toList();
        for (int i = 0; i < results.size(); i++) {
            TestResult row = results.get(i);
            var out = array.addObject().put("kind", row.kind()).put("name", row.name()).put("passed", row.passed() && !review(row) && !skipped(row))
                    .put("status", status(row).toLowerCase(java.util.Locale.ROOT)).put("millis", row.millis()).put("detail", row.detail());
            out.set("executionEvidence", row.executionEvidence().json());
            if (i < evidence.size()) {
                var item = evidence.get(i);
                copyLocation(item, out);
                if (item.path("attempt").isInt()) out.put("attempt", item.path("attempt").intValue());
            }
        }
        if (!webRows.isEmpty()) {
            var findings = report.putArray("findings");
            for (var item : webRows) {
                if (!verdict(item)) {
                    var advisory = item.deepCopy();
                    advisory.remove("canFix");
                    findings.add(advisory);
                }
            }
        }
        Files.writeString(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(report) + "\n");
    }

    private static boolean verdict(com.fasterxml.jackson.databind.JsonNode item) {
        return !"finding".equals(item.path("kind").asText());
    }

    private static void copyLocation(com.fasterxml.jackson.databind.JsonNode item,
                                     com.fasterxml.jackson.databind.node.ObjectNode out) {
        if (item.path("source").asText("").isBlank() || item.path("line").asInt() < 1) return;
        out.put("source", item.path("source").asText()).put("line", item.path("line").asInt());
        if (item.path("column").asInt() > 0) out.put("column", item.path("column").asInt());
        if (item.path("locationKind").isTextual()) out.put("locationKind", item.path("locationKind").asText());
    }

    /** A self-contained HTML report: totals by kind of test, a failures-only filter, and every result. */
    public static void writeHtml(List<TestResult> results, Path file) throws IOException {
        writeHtml(results, file, List.of());
    }

    static void writeHtml(List<TestResult> results, Path file, List<com.fasterxml.jackson.databind.node.ObjectNode> webRows) throws IOException {
        long skipped = results.stream().filter(Reporter::skipped).count();
        long review = results.stream().filter(Reporter::review).count();
        long failed = results.stream().filter(r -> !r.passed()).count();
        long passed = results.size() - skipped - failed - review;
        java.util.Map<String, long[]> byKind = new java.util.LinkedHashMap<>();
        for (TestResult r : results) {
            long[] counts = byKind.computeIfAbsent(r.kind(), k -> new long[4]);
            counts[skipped(r) ? 2 : review(r) ? 3 : r.passed() ? 0 : 1]++;
        }
        String kinds = byKind.entrySet().stream().map(e -> "<div class=\"kind\"><b>" + html(e.getKey()) + "</b><span>"
                + e.getValue()[0] + " passed" + (e.getValue()[1] > 0 ? ", <em>" + e.getValue()[1] + " failed</em>" : "")
                + (e.getValue()[2] > 0 ? ", " + e.getValue()[2] + " skipped" : "")
                + (e.getValue()[3] > 0 ? ", " + e.getValue()[3] + " review" : "") + "</span></div>")
                .collect(Collectors.joining());
        var evidence = webRows.stream().filter(Reporter::verdict).toList();
        String rows = java.util.stream.IntStream.range(0, results.size()).mapToObj(i -> {
            TestResult r = results.get(i);
            String location = i < evidence.size() ? locationHtml(evidence.get(i)) : "";
            return "<tr class=\"" + status(r).toLowerCase(java.util.Locale.ROOT) + "\"><td class=\"st\">"
                    + status(r) + "</td><td>" + html(r.kind()) + "</td><td>" + html(r.name()) + "</td><td class=\"ms\">"
                    + r.millis() + " ms</td><td>" + html(r.detail()) + "</td><td class=\"location\">" + location + "</td></tr>";
        }).collect(Collectors.joining("\n"));
        String findings = webRows.stream().filter(item -> !verdict(item)).map(item ->
                "<li><b>[" + html(item.path("status").asText().toUpperCase(java.util.Locale.ROOT)) + "] " + html(item.path("name").asText()) + "</b> " + html(item.path("detail").asText())
                        + locationHtml(item) + "</li>").collect(Collectors.joining());
        if (!findings.isBlank()) findings = "<section><h2>Findings</h2><p>These notes do not change the test totals.</p><ul>"
                + findings + "</ul></section>";
        String page = """
                <!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
                <title>TestThisPuppy report</title><style>
                :root{--bg:#f6f7f9;--card:#fff;--ink:#16202a;--mute:#5b6875;--line:#dde3e9;--ok:#0f7b4a;--bad:#b3261e}
                @media (prefers-color-scheme:dark){:root{--bg:#0d1117;--card:#161b22;--ink:#e6edf3;--mute:#9aa7b4;--line:#2b333d;--ok:#3fb97a;--bad:#ff7b72}}
                body{margin:0;background:var(--bg);color:var(--ink);font:15px/1.45 system-ui,Segoe UI,sans-serif}
                main{max-width:1200px;margin:0 auto;padding:24px 16px}
                h1{margin:0 0 4px;font-size:24px} .sub{color:var(--mute);margin:0 0 18px}
                .totals{display:flex;gap:12px;flex-wrap:wrap;margin-bottom:14px}
                .big{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:12px 18px}
                .big b{display:block;font-size:28px} .big.ok b{color:var(--ok)} .big.bad b{color:var(--bad)}
                .kinds{display:grid;grid-template-columns:repeat(auto-fill,minmax(170px,1fr));gap:8px;margin-bottom:16px}
                .kind{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:8px 12px;display:flex;flex-direction:column}
                .kind span{color:var(--mute);font-size:13px} .kind em{color:var(--bad);font-style:normal}
                label{display:inline-flex;gap:6px;align-items:center;margin-bottom:10px;cursor:pointer}
                .wrap{overflow-x:auto;background:var(--card);border:1px solid var(--line);border-radius:10px}
                table{border-collapse:collapse;width:100%%;min-width:760px} td{padding:7px 10px;border-top:1px solid var(--line);vertical-align:top}
                .st{font-weight:700} tr.pass .st{color:var(--ok)} tr.fail .st{color:var(--bad)} .ms{color:var(--mute);white-space:nowrap}
                .location{overflow-wrap:anywhere;min-width:135px} .location small{color:var(--mute)}
                th{text-align:left;padding:7px 10px}
                body.only-fail tr.pass,body.only-fail tr.skip{display:none}
                </style></head><body><main>
                <h1>TestThisPuppy report</h1><p class="sub">Ran %s. Every row is one step or test, in the order it ran.</p>
                <div class="totals"><div class="big ok"><b>%d</b>passed</div><div class="big bad"><b>%d</b>failed</div><div class="big"><b>%d</b>skipped</div><div class="big"><b>%d</b>need review</div><div class="big"><b>%d</b>in all</div></div>
                <div class="kinds">%s</div>
                <label><input type="checkbox" onchange="document.body.classList.toggle('only-fail', this.checked)"> Show only failures</label>
                <div class="wrap"><table><thead><tr><th>Status</th><th>Type</th><th>Check</th><th>Time</th><th>Detail</th><th>Reported location</th></tr></thead><tbody>%s</tbody></table></div>
                %s
                </main></body></html>
                """.formatted(html(LocalDateTime.now().withNano(0).toString().replace('T', ' ')), passed, failed, skipped, review, results.size(), kinds, rows, findings);
        Files.writeString(file, page);
    }

    private static String html(String text) {
        return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String locationHtml(com.fasterxml.jackson.databind.JsonNode row) {
        String source = row.path("source").asText("");
        int line = row.path("line").asInt(), column = row.path("column").asInt();
        if (source.isBlank() || line < 1) return "";
        String label = switch (row.path("locationKind").asText()) {
            case "test-assertion" -> "Reported test assertion (not the implementation cause)";
            case "test-stack" -> "Reported test stack frame";
            case "compiler" -> "Reported compiler location";
            default -> "Reported source location";
        };
        return "<div class=\"location\"><small>" + html(label) + "</small><br><code>" + html(source)
                + ":" + line + (column > 0 ? ":" + column : "") + "</code></div>";
    }
}
