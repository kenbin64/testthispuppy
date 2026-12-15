package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The hosted relay: public dashboard, token separation, job lifecycle, validation, persistence and trimming. */
class HostedRelayTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ADMIN = "a".repeat(40);
    private static final String RUNNER = "r".repeat(40);
    private static final String IV = Base64.getEncoder().encodeToString(new byte[12]);
    private static final String DATA = Base64.getEncoder().encodeToString(new byte[16]);
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static final class Running implements AutoCloseable {
        final HostedRelay relay;
        final HttpServer server;
        final String base;

        Running(Path dir) throws Exception {
            this.relay = new HostedRelay(ADMIN, RUNNER, dir);
            this.server = HostedRelay.serve(relay, 0);
            this.base = "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private HttpResponse<String> send(String method, String base, String path, String token, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(10));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (method.equals("POST")) {
            request.header("Content-Type", "application/json");
            request.POST(HttpRequest.BodyPublishers.ofString(body == null ? "" : body, StandardCharsets.UTF_8));
        } else {
            request.GET();
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> get(Running r, String path, String token) throws Exception {
        return send("GET", r.base, path, token, null);
    }

    private HttpResponse<String> post(Running r, String path, String token, String body) throws Exception {
        return send("POST", r.base, path, token, body);
    }

    private static String envelope() {
        return "{\"iv\":\"" + IV + "\",\"data\":\"" + DATA + "\"}";
    }

    private static String jobBody() {
        return "{\"payload\":" + envelope() + "}";
    }

    private String createJob(Running r) throws Exception {
        HttpResponse<String> response = post(r, "/api/jobs", ADMIN, jobBody());
        assertEquals(201, response.statusCode(), response.body());
        return JSON.readTree(response.body()).path("id").asText();
    }

    @Test
    void healthDashboardAndAssetsArePublic(@TempDir Path dir) throws Exception {
        try (Running r = new Running(dir)) {
            HttpResponse<String> health = get(r, "/api/health", null);
            assertEquals(200, health.statusCode());
            assertTrue(health.body().contains("\"ok\":true"), health.body());

            HttpResponse<String> page = get(r, "/", null);
            assertEquals(200, page.statusCode());
            assertTrue(page.headers().firstValue("Content-Type").orElse("").startsWith("text/html"));
            assertTrue(page.headers().firstValue("Content-Security-Policy").orElse("").contains("default-src 'self'"));
            assertEquals("nosniff", page.headers().firstValue("X-Content-Type-Options").orElse(""));
            assertEquals("no-referrer", page.headers().firstValue("Referrer-Policy").orElse(""));
            assertEquals("no-store", page.headers().firstValue("Cache-Control").orElse(""));
            assertFalse(page.body().isBlank());

            HttpResponse<String> css = get(r, "/hosted.css", null);
            assertEquals(200, css.statusCode());
            assertTrue(css.headers().firstValue("Content-Type").orElse("").startsWith("text/css"));
            HttpResponse<String> js = get(r, "/hosted.js", null);
            assertEquals(200, js.statusCode());
            assertTrue(js.headers().firstValue("Content-Type").orElse("").startsWith("text/javascript"));

            HttpResponse<String> missing = get(r, "/not-a-page", null);
            assertEquals(404, missing.statusCode());
            assertTrue(missing.body().contains("not found"), missing.body());
        }
    }

    @Test
    void adminAndRunnerTokensDoNotCross(@TempDir Path dir) throws Exception {
        try (Running r = new Running(dir)) {
            HttpResponse<String> noAuth = get(r, "/api/jobs", null);
            assertEquals(401, noAuth.statusCode());
            assertTrue(noAuth.body().contains("dashboard authentication required"), noAuth.body());
            assertEquals(401, get(r, "/api/jobs", "wrong").statusCode());
            assertEquals(401, get(r, "/api/jobs", RUNNER).statusCode());

            HttpResponse<String> runnerWithAdmin = post(r, "/api/runner/claim", ADMIN, "{}");
            assertEquals(401, runnerWithAdmin.statusCode());
            assertTrue(runnerWithAdmin.body().contains("runner authentication required"), runnerWithAdmin.body());

            HttpResponse<String> claim = post(r, "/api/runner/claim", RUNNER, "{}");
            assertEquals(204, claim.statusCode(), "nothing queued means No Content");
        }
    }

    @Test
    void jobLifecycleProgressAndCompletion(@TempDir Path dir) throws Exception {
        try (Running r = new Running(dir)) {
            assertEquals(200, get(r, "/api/status", ADMIN).statusCode());
            assertTrue(get(r, "/api/status", ADMIN).body().contains("\"runnerOnline\":false"));

            String id = createJob(r);
            HttpResponse<String> list = get(r, "/api/jobs", ADMIN);
            assertEquals(200, list.statusCode());
            ArrayNode jobs = (ArrayNode) JSON.readTree(list.body());
            assertEquals(1, jobs.size());
            assertEquals(id, jobs.get(0).path("id").asText());
            assertEquals("queued", jobs.get(0).path("state").asText());
            assertFalse(jobs.get(0).has("request"), "the list omits encrypted payloads");

            JsonNode detail = JSON.readTree(get(r, "/api/jobs/" + id, ADMIN).body());
            assertEquals("queued", detail.path("state").asText());
            assertEquals(IV, detail.path("request").path("iv").asText());

            HttpResponse<String> claimed = post(r, "/api/runner/claim", RUNNER, "{}");
            assertEquals(200, claimed.statusCode(), claimed.body());
            JsonNode running = JSON.readTree(claimed.body());
            assertEquals(id, running.path("id").asText());
            assertEquals("running", running.path("state").asText());
            assertEquals(DATA, running.path("request").path("data").asText());
            assertEquals(204, post(r, "/api/runner/claim", RUNNER, "{}").statusCode());

            JsonNode status = JSON.readTree(get(r, "/api/status", ADMIN).body());
            assertTrue(status.path("runnerOnline").asBoolean());
            assertTrue(status.has("runnerSeenAt"));

            HttpResponse<String> progress = post(r, "/api/runner/progress", RUNNER,
                    "{\"id\":\"" + id + "\",\"payload\":" + envelope() + "}");
            assertEquals(200, progress.statusCode(), progress.body());
            assertTrue(JSON.readTree(get(r, "/api/jobs/" + id, ADMIN).body()).has("progress"));

            HttpResponse<String> complete = post(r, "/api/runner/complete", RUNNER,
                    "{\"id\":\"" + id + "\",\"crashed\":false,\"payload\":" + envelope() + "}");
            assertEquals(200, complete.statusCode(), complete.body());
            JsonNode done = JSON.readTree(get(r, "/api/jobs/" + id, ADMIN).body());
            assertEquals("complete", done.path("state").asText());
            assertTrue(done.has("result"));

            HttpResponse<String> late = post(r, "/api/runner/progress", RUNNER,
                    "{\"id\":\"" + id + "\",\"payload\":" + envelope() + "}");
            assertEquals(409, late.statusCode(), "a finished job is no longer running");
            assertTrue(late.body().contains("job is not running"), late.body());

            String unknown = "00000000-0000-0000-0000-000000000000";
            assertEquals(404, post(r, "/api/runner/complete", RUNNER,
                    "{\"id\":\"" + unknown + "\",\"crashed\":false,\"payload\":" + envelope() + "}").statusCode());
            assertEquals(404, post(r, "/api/runner/progress", RUNNER,
                    "{\"id\":\"" + unknown + "\",\"payload\":" + envelope() + "}").statusCode());
            assertEquals(404, get(r, "/api/jobs/" + unknown, ADMIN).statusCode());
        }
    }

    @Test
    void aCrashedCompletionMarksTheJobFailed(@TempDir Path dir) throws Exception {
        try (Running r = new Running(dir)) {
            String id = createJob(r);
            assertEquals(200, post(r, "/api/runner/claim", RUNNER, "{}").statusCode());
            HttpResponse<String> complete = post(r, "/api/runner/complete", RUNNER,
                    "{\"id\":\"" + id + "\",\"crashed\":true,\"payload\":" + envelope() + "}");
            assertEquals(200, complete.statusCode(), complete.body());
            assertEquals("failed", JSON.readTree(get(r, "/api/jobs/" + id, ADMIN).body()).path("state").asText());
        }
    }

    @Test
    void malformedRequestsAndEnvelopesAreRejected(@TempDir Path dir) throws Exception {
        try (Running r = new Running(dir)) {
            HttpResponse<String> badJson = post(r, "/api/jobs", ADMIN, "{not json");
            assertEquals(400, badJson.statusCode());
            assertTrue(badJson.body().contains("request is not valid JSON"), badJson.body());

            HttpResponse<String> notObject = post(r, "/api/jobs", ADMIN, "[]");
            assertEquals(400, notObject.statusCode());
            assertTrue(notObject.body().contains("request must be a JSON object"), notObject.body());

            HttpResponse<String> emptyObject = post(r, "/api/jobs", ADMIN, "{}");
            assertEquals(400, emptyObject.statusCode());
            assertTrue(emptyObject.body().contains("payload must be a valid encrypted envelope"), emptyObject.body());

            String shortIv = Base64.getEncoder().encodeToString(new byte[11]);
            HttpResponse<String> badIv = post(r, "/api/jobs", ADMIN,
                    "{\"payload\":{\"iv\":\"" + shortIv + "\",\"data\":\"" + DATA + "\"}}");
            assertEquals(400, badIv.statusCode());
            assertTrue(badIv.body().contains("payload must be a valid encrypted envelope"), badIv.body());

            String shortData = Base64.getEncoder().encodeToString(new byte[15]);
            HttpResponse<String> badData = post(r, "/api/jobs", ADMIN,
                    "{\"payload\":{\"iv\":\"" + IV + "\",\"data\":\"" + shortData + "\"}}");
            assertEquals(400, badData.statusCode());

            HttpResponse<String> notBase64 = post(r, "/api/jobs", ADMIN,
                    "{\"payload\":{\"iv\":\"" + IV + "\",\"data\":\"not base64!\"}}");
            assertEquals(400, notBase64.statusCode());

            HttpResponse<String> badProgress = post(r, "/api/runner/progress", RUNNER, "{\"id\":\"x\"}");
            assertEquals(400, badProgress.statusCode(), "the envelope is validated before the job is looked up");
        }
    }

    @Test
    void jobsSurviveARestartAndRunningJobsBecomeInterrupted(@TempDir Path dir) throws Exception {
        String completedId;
        String runningId;
        String queuedId;
        try (Running r = new Running(dir)) {
            completedId = createJob(r);
            post(r, "/api/runner/claim", RUNNER, "{}");
            post(r, "/api/runner/complete", RUNNER,
                    "{\"id\":\"" + completedId + "\",\"crashed\":false,\"payload\":" + envelope() + "}");
            runningId = createJob(r);
            assertEquals(runningId, JSON.readTree(post(r, "/api/runner/claim", RUNNER, "{}").body()).path("id").asText());
            queuedId = createJob(r);
        }
        assertTrue(Files.exists(dir.resolve("jobs.json")), "the store is written into the data directory");
        try (Running r = new Running(dir)) {
            JsonNode done = JSON.readTree(get(r, "/api/jobs/" + completedId, ADMIN).body());
            assertEquals("complete", done.path("state").asText());
            assertTrue(done.has("result"));

            JsonNode interrupted = JSON.readTree(get(r, "/api/jobs/" + runningId, ADMIN).body());
            assertEquals("interrupted", interrupted.path("state").asText());
            assertTrue(interrupted.path("error").asText().contains("restarted"), interrupted.path("error").asText());

            HttpResponse<String> claimed = post(r, "/api/runner/claim", RUNNER, "{}");
            assertEquals(200, claimed.statusCode());
            assertEquals(queuedId, JSON.readTree(claimed.body()).path("id").asText(), "queued work is still claimable");
        }
    }

    @Test
    void completedJobsBeyondOneHundredDropTheOldest(@TempDir Path dir) throws Exception {
        try (Running r = new Running(dir)) {
            String first = null;
            String last = null;
            for (int i = 0; i < 101; i++) {
                String id = createJob(r);
                if (first == null) {
                    first = id;
                }
                last = id;
                assertEquals(200, post(r, "/api/runner/claim", RUNNER, "{}").statusCode());
                assertEquals(200, post(r, "/api/runner/complete", RUNNER,
                        "{\"id\":\"" + id + "\",\"crashed\":false,\"payload\":" + envelope() + "}").statusCode());
            }
            ArrayNode jobs = (ArrayNode) JSON.readTree(get(r, "/api/jobs", ADMIN).body());
            assertEquals(100, jobs.size());
            assertEquals(404, get(r, "/api/jobs/" + first, ADMIN).statusCode(), "the oldest completed job is trimmed");
            assertNotEquals(first, last);
            assertEquals(200, get(r, "/api/jobs/" + last, ADMIN).statusCode());
        }
    }
}
