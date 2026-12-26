package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Runs checks locally while relaying only AES-GCM encrypted inputs, progress and results to the hosted service. */
public final class HostedRunner {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_LOG_CHARS = 160_000;

    private final URI baseUri;
    private final String runnerToken;
    private final SecretKeySpec jobKey;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    HostedRunner(String baseUrl, String runnerToken, String encodedKey) {
        this.baseUri = normalizeBase(baseUrl);
        if (runnerToken == null || runnerToken.length() < 32) {
            throw new IllegalArgumentException("TESTTHISPUPPY_HOSTED_RUNNER_TOKEN must be set to at least 32 characters");
        }
        this.runnerToken = runnerToken;
        byte[] rawKey;
        try { rawKey = Base64.getDecoder().decode(encodedKey == null ? "" : encodedKey.trim()); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("TESTTHISPUPPY_HOSTED_JOB_KEY must be base64"); }
        if (rawKey.length != 32) throw new IllegalArgumentException("TESTTHISPUPPY_HOSTED_JOB_KEY must decode to exactly 32 bytes");
        this.jobKey = new SecretKeySpec(rawKey, "AES");
        Arrays.fill(rawKey, (byte) 0);
    }

    public static void run(String[] args) throws Exception {
        String baseUrl = System.getenv("TESTTHISPUPPY_HOSTED_URL");
        String token = System.getenv("TESTTHISPUPPY_HOSTED_RUNNER_TOKEN");
        String key = System.getenv("TESTTHISPUPPY_HOSTED_JOB_KEY");
        HostedRunner runner = new HostedRunner(baseUrl, token, key);
        boolean once = Arrays.asList(args).contains("--once");
        System.out.println("TestThisPuppy runner connected to " + runner.baseUri);
        System.out.println("Jobs are decrypted and executed on this computer. Press Ctrl+C to stop.");
        do {
            try {
                JsonNode job = runner.claim();
                if (job == null) {
                    if (once) return;
                    Thread.sleep(1500);
                    continue;
                }
                runner.execute(job);
                if (once) return;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                System.err.println("Runner connection or job failed: " + e.getMessage());
                if (once) throw e;
                Thread.sleep(3000);
            }
        } while (!Thread.currentThread().isInterrupted());
    }

    public static String newSecret() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        String secret = Base64.getEncoder().encodeToString(bytes);
        Arrays.fill(bytes, (byte) 0);
        return secret;
    }

    private JsonNode claim() throws Exception {
        HttpResponse<String> response = send("/api/runner/claim", "POST", "{}", Duration.ofSeconds(20));
        if (response.statusCode() == 204) return null;
        if (response.statusCode() != 200) throw responseError(response);
        return JSON.readTree(response.body());
    }

    private void execute(JsonNode envelope) throws Exception {
        String id = envelope.path("id").asText("");
        if (!id.matches("[0-9a-fA-F-]{36}")) throw new IllegalArgumentException("Relay returned an invalid job id");
        Path outputRoot = Path.of(System.getProperty("user.home"), ".testthispuppy", "hosted-runs").toAbsolutePath().normalize();
        Path outputFolder = newAttemptDirectory(outputRoot, id);
        Instant startedAt = Instant.now();

        LimitedCapture capture = new LimitedCapture(MAX_LOG_CHARS);
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        PrintStream tee = new PrintStream(new TeeOutputStream(capture, originalOut), true, StandardCharsets.UTF_8);
        boolean crashed = false;
        int exitCode = 2;
        String failure = null;
        String requestDigest = null;
        ScheduledExecutorService updates = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "testthispuppy-hosted-progress");
            thread.setDaemon(true);
            return thread;
        });
        try {
            System.setOut(tee);
            System.setErr(tee);
            updates.scheduleAtFixedRate(() -> sendProgressQuietly(id, capture.text()), 1, 2, TimeUnit.SECONDS);
            try {
                JsonNode request = decrypt(envelope.path("request"));
                requestDigest = digest(JSON.writeValueAsBytes(request));
                String kind = request.path("kind").asText("");
                if (!List.of("snippet", "project", "repository", "site").contains(kind)) {
                    throw new IllegalArgumentException("Unknown check type in job");
                }
                var args = WebApp.argsFor(request, outputFolder);
                exitCode = QuickCheck.run(args.toArray(new String[0]));
                crashed = exitCode == 2;
            } catch (Exception e) {
                crashed = true;
                failure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                System.err.println("The local runner could not complete this check: " + failure);
            }
        } finally {
            updates.shutdownNow();
            System.setOut(originalOut);
            System.setErr(originalErr);
            tee.flush();
            tee.close();
        }

        Path reportFile = outputFolder.resolve("report.json");
        ReportRead read = readFreshReport(outputFolder);
        int reportedExit = reportExitCode(exitCode, read);
        ObjectNode result = JSON.createObjectNode().put("exitCode", reportedExit).put("processExitCode", exitCode)
                .put("log", capture.text()).put("jobId", id).put("attemptId", outputFolder.getFileName().toString())
                .put("startedAt", startedAt.toString()).put("completedAt", Instant.now().toString());
        if (requestDigest != null) result.put("requestSha256", requestDigest);
        if (read.report() != null) {
            result.set("report", read.report());
            result.put("reportSha256", read.sha256());
        }
        if (read.message() != null) result.put("reportMessage", read.message());
        if (failure != null) result.put("error", failure);
        post("/api/runner/complete", JSON.createObjectNode().put("id", id)
                .put("crashed", crashed).set("payload", JSON.valueToTree(encrypt(result))));
        System.out.println("Check " + id + (crashed ? " stopped with an error." : " completed; local report: " + reportFile));
    }

    // A retry of even the same relay job gets a different local output directory.
    // A previous report is never an eligible source of evidence.
    static Path newAttemptDirectory(Path root, String jobId) throws IOException {
        if (!jobId.matches("[0-9a-fA-F-]{36}")) throw new IllegalArgumentException("Invalid job id");
        Files.createDirectories(root);
        return Files.createTempDirectory(root, jobId + "-");
    }

    record ReportRead(JsonNode report, String sha256, String message) { }

    static String digest(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    static ReportRead readFreshReport(Path attempt) {
        Path file = attempt.resolve("report.json");
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                return new ReportRead(null, null, "No fresh JSON report from this execution.");
            if (Files.size(file) > 2_000_000)
                return new ReportRead(null, null, "Report is too large to relay; the full report remains on the runner computer.");
            byte[] bytes = Files.readAllBytes(file);
            if (bytes.length > 2_000_000)
                return new ReportRead(null, null, "Report grew beyond the relay limit; review the local evidence.");
            JsonNode report = JSON.readTree(bytes);
            if (report == null || !report.isObject() || !report.path("results").isArray() || report.path("results").isEmpty())
                return new ReportRead(null, null, "No nonempty structured check evidence in the fresh report.");
            long sum = 0;
            for (String key : List.of("passed", "failed", "skipped", "review")) {
                JsonNode count = report.path(key);
                if (!count.isIntegralNumber() || !count.canConvertToLong() || count.longValue() < 0 || count.longValue() > report.path("results").size())
                    return new ReportRead(null, null, "Report has missing or invalid check totals.");
                sum += count.longValue();
            }
            if (sum != report.path("results").size())
                return new ReportRead(null, null, "Report check totals contradict its result rows.");
            var observed = new java.util.HashMap<String, Long>();
            for (JsonNode row : report.path("results")) {
                String key = switch (row.path("status").asText()) {
                    case "pass" -> "passed";
                    case "fail" -> "failed";
                    case "skip" -> "skipped";
                    case "review" -> "review";
                    default -> null;
                };
                if (key == null) return new ReportRead(null, null, "A result row has an unrecognized status.");
                observed.merge(key, 1L, Long::sum);
            }
            for (String key : List.of("passed", "failed", "skipped", "review"))
                if (report.path(key).asLong() != observed.getOrDefault(key, 0L))
                    return new ReportRead(null, null, "Report status totals contradict its individual rows.");
            return new ReportRead(report, digest(bytes), null);
        } catch (IOException malformed) {
            return new ReportRead(null, null, "Fresh report could not be parsed; review the local evidence.");
        }
    }

    // A process failure is never hidden by missing evidence. A successful process
    // is incomplete when its report is missing or shows skipped/review checks.
    static int reportExitCode(int processExit, ReportRead read) {
        if (processExit != 0) return processExit;
        if (read.report() == null) return 3;
        JsonNode report = read.report();
        if (report.path("failed").asLong() > 0) return 1;
        if (report.path("skipped").asLong() > 0 || report.path("review").asLong() > 0 ||
                report.path("passed").asLong() == 0) return 3;
        return 0;
    }

    private void sendProgressQuietly(String id, String log) {
        try {
            ObjectNode update = JSON.createObjectNode().put("log", log);
            post("/api/runner/progress", JSON.createObjectNode().put("id", id)
                    .put("payload", JSON.valueToTree(encrypt(update))));
        } catch (Exception e) {
            System.err.println("Progress update could not reach the hosted dashboard.");
        }
    }

    JsonNode decrypt(JsonNode envelope) throws Exception {
        byte[] iv = Base64.getDecoder().decode(envelope.path("iv").asText());
        byte[] data = Base64.getDecoder().decode(envelope.path("data").asText());
        if (iv.length != 12) throw new IllegalArgumentException("Job envelope has an invalid IV");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, jobKey, new GCMParameterSpec(128, iv));
        byte[] plain = cipher.doFinal(data);
        try { return JSON.readTree(plain); }
        finally { Arrays.fill(plain, (byte) 0); }
    }

    HostedRelay.Envelope encrypt(JsonNode value) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, jobKey, new GCMParameterSpec(128, iv));
        byte[] plain = JSON.writeValueAsBytes(value);
        byte[] encrypted;
        try { encrypted = cipher.doFinal(plain); }
        finally { Arrays.fill(plain, (byte) 0); }
        return new HostedRelay.Envelope(Base64.getEncoder().encodeToString(iv), Base64.getEncoder().encodeToString(encrypted));
    }

    private void post(String path, JsonNode body) throws Exception {
        HttpResponse<String> response = send(path, "POST", JSON.writeValueAsString(body), Duration.ofSeconds(20));
        if (response.statusCode() < 200 || response.statusCode() >= 300) throw responseError(response);
    }

    private HttpResponse<String> send(String path, String method, String body, Duration timeout) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(baseUri.resolve(path)).timeout(timeout)
                .header("Authorization", "Bearer " + runnerToken)
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static IllegalStateException responseError(HttpResponse<String> response) {
        String detail = response.body();
        if (detail == null || detail.isBlank()) detail = "HTTP " + response.statusCode();
        if (detail.length() > 300) detail = detail.substring(0, 300);
        return new IllegalStateException("hosted service returned " + response.statusCode() + ": " + detail);
    }

    private static URI normalizeBase(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("TESTTHISPUPPY_HOSTED_URL is required");
        URI uri = URI.create(value.trim());
        String scheme = uri.getScheme();
        String host = uri.getHost();
        boolean localHttp = "http".equalsIgnoreCase(scheme) && host != null
                && (host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1"));
        if (!"https".equalsIgnoreCase(scheme) && !localHttp) {
            throw new IllegalArgumentException("Use an https:// hosted URL (http://localhost is allowed for development)");
        }
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || (uri.getRawPath() != null && !uri.getRawPath().isEmpty() && !uri.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("TESTTHISPUPPY_HOSTED_URL must be the site origin, without a path or query");
        }
        return URI.create(scheme + "://" + uri.getRawAuthority() + "/");
    }

    private static final class LimitedCapture extends OutputStream {
        private final int limit;
        private final StringBuilder content = new StringBuilder();
        LimitedCapture(int limit) { this.limit = limit; }
        @Override public synchronized void write(int b) { content.append((char) (b & 0xff)); trim(); }
        @Override public synchronized void write(byte[] b, int off, int len) {
            content.append(new String(b, off, len, StandardCharsets.UTF_8));
            trim();
        }
        synchronized String text() { return content.toString(); }
        private void trim() {
            if (content.length() > limit) content.delete(0, content.length() - limit);
        }
    }

    private static final class TeeOutputStream extends OutputStream {
        private final OutputStream capture;
        private final PrintStream echo;
        TeeOutputStream(OutputStream capture, PrintStream echo) { this.capture = capture; this.echo = echo; }
        @Override public void write(int b) throws IOException { capture.write(b); echo.write(b); }
        @Override public void write(byte[] b, int off, int len) throws IOException { capture.write(b, off, len); echo.write(b, off, len); }
        @Override public void flush() throws IOException { capture.flush(); echo.flush(); }
    }
}
