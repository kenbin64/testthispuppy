package com.testthispuppy;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * Single-tenant hosted relay for the dashboard and a user's local runner.
 * The server stores encrypted request, progress and result envelopes; it never receives the job key.
 */
public final class HostedRelay {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_BODY_BYTES = 5_000_000;
    private static final int MAX_ENVELOPE_BYTES = 3_500_000;
    private static final int MAX_JOBS = 100;

    private final String adminToken;
    private final String runnerToken;
    private final Path storeFile;
    private final Object lock = new Object();
    private final LinkedHashMap<String, Job> jobs = new LinkedHashMap<>();
    private final ArrayDeque<String> queue = new ArrayDeque<>();
    private volatile Instant runnerSeenAt;

    HostedRelay(String adminToken, String runnerToken, Path dataDirectory) throws IOException {
        this.adminToken = requireSecret(adminToken, "TESTTHISPUPPY_HOSTED_ADMIN_TOKEN");
        this.runnerToken = requireSecret(runnerToken, "TESTTHISPUPPY_HOSTED_RUNNER_TOKEN");
        Files.createDirectories(dataDirectory);
        this.storeFile = dataDirectory.resolve("jobs.json");
        load();
    }

    public static void run() throws Exception {
        String admin = System.getenv("TESTTHISPUPPY_HOSTED_ADMIN_TOKEN");
        String runner = System.getenv("TESTTHISPUPPY_HOSTED_RUNNER_TOKEN");
        Path data = Path.of(System.getenv().getOrDefault("TESTTHISPUPPY_HOSTED_DATA_DIR",
                Path.of(System.getProperty("user.home"), ".testthispuppy", "hosted").toString()));
        int port = Integer.parseInt(System.getenv().getOrDefault("TESTTHISPUPPY_HOSTED_PORT", "8080"));
        HostedRelay relay = new HostedRelay(admin, runner, data);
        HttpServer server = serve(relay, port);
        System.out.println("TestThisPuppy hosted relay listening on port " + server.getAddress().getPort());
        System.out.println("Dashboard data directory: " + data.toAbsolutePath());
        Thread.currentThread().join();
    }

    /** Starts the relay's HTTP server on a port (0 picks a free port); the caller keeps the server so it can stop it. */
    static HttpServer serve(HostedRelay relay, int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/", relay::handle);
        server.setExecutor(Executors.newFixedThreadPool(8, task -> {
            Thread thread = new Thread(task, "testthispuppy-hosted-relay");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return server;
    }

    private void handle(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (path.equals("/") && method.equals("GET")) {
                sendDashboard(ex);
            } else if (method.equals("GET") && (path.equals("/hosted.css") || path.equals("/hosted.js"))) {
                sendAsset(ex, path);
            } else if (path.equals("/api/health") && method.equals("GET")) {
                sendJson(ex, 200, JSON.createObjectNode().put("ok", true));
            } else if (path.startsWith("/api/runner/")) {
                if (!authorized(ex, runnerToken)) {
                    sendError(ex, 401, "runner authentication required");
                } else {
                    handleRunner(ex, path, method);
                }
            } else if (path.startsWith("/api/")) {
                if (!authorized(ex, adminToken)) {
                    sendError(ex, 401, "dashboard authentication required");
                } else {
                    handleDashboardApi(ex, path, method);
                }
            } else {
                sendError(ex, 404, "not found");
            }
        } catch (ApiException e) {
            sendError(ex, e.status, e.getMessage());
        } catch (Exception e) {
            System.err.println("Hosted relay request failed: " + e.getClass().getSimpleName());
            sendError(ex, 500, "request failed");
        } finally {
            ex.close();
        }
    }

    private void handleDashboardApi(HttpExchange ex, String path, String method) throws Exception {
        if (path.equals("/api/status") && method.equals("GET")) {
            Instant seen = runnerSeenAt;
            boolean online = seen != null && seen.isAfter(Instant.now().minusSeconds(45));
            ObjectNode status = JSON.createObjectNode().put("runnerOnline", online);
            if (seen != null) status.put("runnerSeenAt", seen.toString());
            sendJson(ex, 200, status);
            return;
        }
        if (path.equals("/api/jobs") && method.equals("GET")) {
            sendJson(ex, 200, listJobs());
            return;
        }
        if (path.equals("/api/jobs") && method.equals("POST")) {
            JsonNode body = readJson(ex);
            Envelope payload = envelope(body.path("payload"));
            Job job = new Job();
            job.id = UUID.randomUUID().toString();
            job.state = "queued";
            job.createdAt = Instant.now().toString();
            job.updatedAt = job.createdAt;
            job.request = payload;
            synchronized (lock) {
                jobs.put(job.id, job);
                queue.addLast(job.id);
                trimJobs();
                persist();
            }
            ObjectNode response = JSON.createObjectNode().put("id", job.id).put("state", job.state);
            sendJson(ex, 201, response);
            return;
        }
        if (method.equals("GET") && path.startsWith("/api/jobs/")) {
            String id = path.substring("/api/jobs/".length());
            Job job;
            synchronized (lock) { job = jobs.get(id); }
            if (job == null) {
                sendError(ex, 404, "job not found");
                return;
            }
            sendJson(ex, 200, jobJson(job, true));
            return;
        }
        sendError(ex, 404, "not found");
    }

    private void handleRunner(HttpExchange ex, String path, String method) throws Exception {
        if (path.equals("/api/runner/claim") && method.equals("POST")) {
            runnerSeenAt = Instant.now();
            Job job = claim();
            if (job == null) {
                ex.sendResponseHeaders(204, -1);
            } else {
                ObjectNode response = jobJson(job, true);
                sendJson(ex, 200, response);
            }
            return;
        }
        if (path.equals("/api/runner/progress") && method.equals("POST")) {
            JsonNode body = readJson(ex);
            String id = body.path("id").asText("");
            Envelope payload = envelope(body.path("payload"));
            updateRunning(id, job -> job.progress = payload);
            runnerSeenAt = Instant.now();
            sendJson(ex, 200, JSON.createObjectNode().put("ok", true));
            return;
        }
        if (path.equals("/api/runner/complete") && method.equals("POST")) {
            JsonNode body = readJson(ex);
            String id = body.path("id").asText("");
            Envelope payload = envelope(body.path("payload"));
            boolean crashed = body.path("crashed").asBoolean(false);
            updateRunning(id, job -> {
                job.result = payload;
                job.state = crashed ? "failed" : "complete";
            });
            runnerSeenAt = Instant.now();
            sendJson(ex, 200, JSON.createObjectNode().put("ok", true));
            return;
        }
        sendError(ex, 404, "not found");
    }

    private Job claim() throws IOException {
        synchronized (lock) {
            while (!queue.isEmpty()) {
                String id = queue.removeFirst();
                Job job = jobs.get(id);
                if (job == null || !"queued".equals(job.state)) continue;
                job.state = "running";
                job.updatedAt = Instant.now().toString();
                persist();
                return job;
            }
            return null;
        }
    }

    private void updateRunning(String id, JobUpdate update) throws IOException, ApiException {
        synchronized (lock) {
            Job job = jobs.get(id);
            if (job == null) throw new ApiException(404, "job not found");
            if (!"running".equals(job.state)) throw new ApiException(409, "job is not running");
            update.apply(job);
            job.updatedAt = Instant.now().toString();
            persist();
        }
    }

    private ArrayNode listJobs() {
        synchronized (lock) {
            ArrayNode out = JSON.createArrayNode();
            List<Job> reverse = new ArrayList<>(jobs.values());
            for (int i = reverse.size() - 1; i >= 0; i--) out.add(jobJson(reverse.get(i), false));
            return out;
        }
    }

    private static ObjectNode jobJson(Job job, boolean includePayloads) {
        ObjectNode out = JSON.createObjectNode().put("id", job.id).put("state", job.state)
                .put("createdAt", job.createdAt).put("updatedAt", job.updatedAt);
        if (job.error != null) out.put("error", job.error);
        if (includePayloads) {
            if (job.request != null) out.set("request", JSON.valueToTree(job.request));
            if (job.progress != null) out.set("progress", JSON.valueToTree(job.progress));
            if (job.result != null) out.set("result", JSON.valueToTree(job.result));
        }
        return out;
    }

    private void trimJobs() throws IOException {
        while (jobs.size() > MAX_JOBS) {
            String oldest = jobs.keySet().iterator().next();
            Job job = jobs.get(oldest);
            if (job != null && ("queued".equals(job.state) || "running".equals(job.state))) break;
            jobs.remove(oldest);
        }
    }

    private void load() throws IOException {
        if (!Files.exists(storeFile)) return;
        List<Job> loaded = JSON.readValue(storeFile.toFile(), new TypeReference<>() {});
        synchronized (lock) {
            for (Job job : loaded) {
                if (job == null || job.id == null || !job.id.matches("[0-9a-fA-F-]{36}")) continue;
                if ("running".equals(job.state)) {
                    job.state = "interrupted";
                    job.error = "The hosted service restarted while this check was running. Start a new check if needed.";
                    job.updatedAt = Instant.now().toString();
                } else if ("queued".equals(job.state)) {
                    queue.addLast(job.id);
                }
                jobs.put(job.id, job);
            }
            trimJobs();
            persist();
        }
    }

    private void persist() throws IOException {
        Path temp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
        JSON.writeValue(temp.toFile(), jobs.values());
        try {
            Files.move(temp, storeFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, storeFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Envelope envelope(JsonNode node) throws ApiException {
        String iv = node.path("iv").asText("");
        String data = node.path("data").asText("");
        try {
            if (Base64.getDecoder().decode(iv).length != 12) throw new IllegalArgumentException();
            byte[] decoded = Base64.getDecoder().decode(data);
            if (decoded.length < 16 || decoded.length > MAX_ENVELOPE_BYTES) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw new ApiException(400, "payload must be a valid encrypted envelope");
        }
        return new Envelope(iv, data);
    }

    private static JsonNode readJson(HttpExchange ex) throws IOException, ApiException {
        long length = -1;
        try { length = Long.parseLong(ex.getRequestHeaders().getFirst("Content-Length")); }
        catch (Exception ignored) { }
        if (length > MAX_BODY_BYTES) throw new ApiException(413, "request is too large");
        byte[] bytes;
        try (InputStream in = ex.getRequestBody()) { bytes = in.readNBytes(MAX_BODY_BYTES + 1); }
        if (bytes.length > MAX_BODY_BYTES) throw new ApiException(413, "request is too large");
        try {
            JsonNode json = JSON.readTree(bytes);
            if (json == null || !json.isObject()) throw new ApiException(400, "request must be a JSON object");
            return json;
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new ApiException(400, "request is not valid JSON");
        }
    }

    private static boolean authorized(HttpExchange ex, String expected) {
        String header = ex.getRequestHeaders().getFirst("Authorization");
        if (header == null || !header.startsWith("Bearer ")) return false;
        byte[] a = header.substring(7).getBytes(StandardCharsets.UTF_8);
        byte[] b = expected.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(a, b);
    }

    private static void sendDashboard(HttpExchange ex) throws IOException {
        sendAsset(ex, "/hosted.html");
    }

    private static void sendAsset(HttpExchange ex, String path) throws IOException {
        String file = switch (path) {
            case "/hosted.html" -> "hosted.html";
            case "/hosted.css" -> "hosted.css";
            case "/hosted.js" -> "hosted.js";
            default -> null;
        };
        if (file == null) {
            sendError(ex, 404, "not found");
            return;
        }
        String type = file.endsWith(".css") ? "text/css; charset=utf-8"
                : file.endsWith(".js") ? "text/javascript; charset=utf-8" : "text/html; charset=utf-8";
        try (InputStream in = HostedRelay.class.getResourceAsStream("/web/" + file)) {
            if (in == null) {
                send(ex, 500, "text/plain; charset=utf-8", "Hosted dashboard is missing from the build.");
                return;
            }
            send(ex, 200, type, new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static void sendJson(HttpExchange ex, int status, JsonNode body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", JSON.writeValueAsString(body));
    }

    private static void sendError(HttpExchange ex, int status, String message) throws IOException {
        ObjectNode error = JSON.createObjectNode().put("error", message);
        sendJson(ex, status, error);
    }

    private static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; frame-ancestors 'none'");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) { out.write(bytes); }
    }

    private static String requireSecret(String value, String name) {
        if (value == null || value.length() < 32) {
            throw new IllegalArgumentException(name + " must be set to at least 32 characters");
        }
        return value;
    }

    private interface JobUpdate { void apply(Job job); }

    public record Envelope(String iv, String data) {}

    public static final class Job {
        public String id;
        public String state;
        public String createdAt;
        public String updatedAt;
        public String error;
        public Envelope request;
        public Envelope progress;
        public Envelope result;

        public Job() {}
    }

    private static final class ApiException extends Exception {
        final int status;
        ApiException(int status, String message) { super(message); this.status = status; }
    }
}
