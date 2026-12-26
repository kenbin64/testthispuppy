package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EvidenceWorkbenchTest {
    @Test
    void acceptsLocalFormAndPersistsOnlyOptedInSummary(@TempDir Path folder) throws Exception {
        Path db = folder.resolve("evidence");
        var store = new EvidenceStore(db);
        var server = EvidenceWorkbench.start(store, 0);
        try (var client = HttpClient.newHttpClient()) {
            var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            var form = client.send(HttpRequest.newBuilder(url).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, form.statusCode());
            assertTrue(form.body().contains("Stack trace or log excerpt"));
            var token = Pattern.compile("name=\"token\" value=\"([a-f0-9]+)\"").matcher(form.body());
            assertTrue(token.find());
            String log = "INFO irrelevant raw line\njava.lang.RuntimeException: first\n    at a.A.run(A.java:5)\n"
                    + "Caused by: java.lang.IllegalStateException: token=hidden-seed <private-tag> marker-extra\n"
                    + "    at a.B.run(B.java:12)\nERROR network fixture";
            String data = "token=" + token.group(1) + "&log=" + URLEncoder.encode(log, StandardCharsets.UTF_8)
                    + "&redact=marker-extra";
            var noSave = post(client, url, data);
            assertEquals(200, noSave.statusCode());
            assertTrue(noSave.body().contains("IllegalStateException"));
            assertTrue(noSave.body().contains("&lt;private-tag&gt;"));
            assertFalse(noSave.body().contains("hidden-seed"));
            assertFalse(noSave.body().contains("marker-extra"));
            assertTrue(store.recent().isEmpty());
            assertEquals(403, post(client, url, "log=something").statusCode());
            assertEquals(200, post(client, url, data + "&save=yes").statusCode());
            String report = """
                    {"ranAt":"2026-12-19T15:00:00","passed":1,"failed":0,"skipped":0,
                    "results":[{"kind":"http","name":"private-name","passed":true,
                    "status":"pass","millis":2,"detail":"private-result"}]}
                    """;
            String reportData = "token=" + token.group(1) + "&report=";
            assertEquals(403, post(client, url, "/import-report", "report=%7B%7D").statusCode());
            assertEquals(400, post(client, url, "/import-report", reportData
                    + URLEncoder.encode(report.replace("\"passed\":1", "\"passed\":2"), StandardCharsets.UTF_8)).statusCode());
            assertEquals(1, store.recent().size());
            assertEquals(200, post(client, url, "/import-report", reportData
                    + URLEncoder.encode(report, StandardCharsets.UTF_8)).statusCode());
            assertEquals(403, post(client, url, "/export", "token=wrong").statusCode());
            var result = post(client, url, "/export", "token=" + token.group(1));
            assertEquals(200, result.statusCode());
            assertTrue(result.headers().firstValue("Content-Type").orElseThrow().startsWith("application/json"));
            var export = new com.fasterxml.jackson.databind.ObjectMapper().readTree(result.body());
            assertEquals(1, export.get(0).path("evidence").path("passed").asInt());
            assertTrue(export.get(1).path("evidence").path("findings").isArray());
            assertFalse(result.body().contains("private-result"));
            assertFalse(result.body().contains("private-name"));
            assertFalse(result.body().contains("hidden-seed"));

        } finally {
            server.stop(0);
        }
        var reopening = new EvidenceStore(db);
        var saved = reopening.recent().get(1);
        assertEquals("diagnostic", saved.kind());
        assertTrue(saved.json().contains("B.java:12"));
        assertFalse(saved.json().contains("hidden-seed"));
        assertFalse(saved.json().contains("irrelevant raw line"));
        reopening.saveReport(List.of(new TestResult("http", "private fixture", true, "private body", 4)));
        assertEquals("report", reopening.recent().getFirst().kind());
        assertFalse(reopening.recent().getFirst().json().contains("private body"));
        assertTrue(reopening.recent().getFirst().json().contains("\"passed\":1"));
    }

    private static HttpResponse<String> post(HttpClient client, URI base, String data) throws Exception {
        return post(client, base, "/analyze", data);
    }

    private static HttpResponse<String> post(HttpClient client, URI base, String path, String data) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(data)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
    @Test
    void reviewRowsRemainSeparateWhenImportedOrSaved(@TempDir Path folder) throws Exception {
        var store = new EvidenceStore(folder.resolve("evidence-review"));
        var rows = List.of(new TestResult("unit-assertion", "verified", true, "pass", 0),
                new TestResult("review", "uncertain", true, "ambiguous", 0), new TestResult("unit", "opaque", true, "unknown", 0));
        Path report = folder.resolve("review-report.json");
        Reporter.write(rows, report);
        store.importReport(java.nio.file.Files.readString(report));
        store.saveReport(rows);
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        for (var entry : store.recent()) {
            var totals = json.readTree(entry.json());
            assertEquals(1, totals.path("passed").asInt());
            assertEquals(0, totals.path("failed").asInt());
            assertEquals(1, totals.path("review").asInt());
            assertEquals(1, totals.path("skipped").asInt());
        }
    }
}
