package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;

/** One local, noninteractive execution of the same runner used by the browser. No server or AI calls. */
final class HeadlessRun {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final Path ROOT = Path.of(System.getProperty("ttp.headless.runs",
            Path.of(System.getProperty("user.home"), ".testthispuppy", "headless-runs").toString()));
    private static final Set<String> REQUEST_FIELDS = Set.of("kind", "target", "code", "language", "module", "checks",
            "trust", "level", "repeat", "expected", "browser", "api", "unitCases", "capsule", "baselineId");
    private HeadlessRun() {}

    static int run(String requestPath, String resultPath) throws IOException {
        Path input = localAbsolute(requestPath, "request JSON");
        Path output = localAbsolute(resultPath, "new result JSON");
        if (!Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(input))
            throw new IllegalArgumentException("Choose an existing local request JSON file.");
        if (Files.size(input) > 1024 * 1024) throw new IllegalArgumentException("Request JSON is limited to 1 MiB.");
        if (output.getParent() == null || !Files.isDirectory(output.getParent()))
            throw new IllegalArgumentException("The result JSON parent folder must already exist.");
        // Create new, never overwrite (including an existing source file or symlink).
        try (Writer writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ObjectNode result;
            try {
                byte[] requestBytes;
                try (var stream = Files.newInputStream(input, LinkOption.NOFOLLOW_LINKS)) { requestBytes = stream.readNBytes(1024 * 1024 + 1); }
                if (requestBytes.length > 1024 * 1024) throw new IllegalArgumentException("Request JSON is limited to 1 MiB.");
                result = execute(JSON.readTree(requestBytes), ROOT);
                result.put("requestSha256", sha256(requestBytes));
            } catch (IOException | IllegalArgumentException error) {
                result = JSON.createObjectNode().put("protocolVersion", 1).put("outcome", "invalid_request")
                        .put("exitCode", 2).put("error", String.valueOf(error.getMessage())).put("done", true);
            }
            JSON.writerWithDefaultPrettyPrinter().writeValue(writer, result);
            System.out.println("TestThisPuppy result: " + output);
            return result.path("exitCode").asInt(2);
        }
    }

    static ObjectNode execute(JsonNode raw, Path runRoot) throws IOException {
        if (!(raw instanceof ObjectNode supplied)) throw new IllegalArgumentException("Request must be a JSON object.");
        var names = supplied.fieldNames();
        while (names.hasNext()) if (!REQUEST_FIELDS.contains(names.next())) throw new IllegalArgumentException("Unknown request field.");
        ObjectNode request = supplied.deepCopy();
        String kind = request.path("kind").asText("");
        if (!Set.of("file", "project", "snippet").contains(kind))
            throw new IllegalArgumentException("Only local file, project, or snippet requests are supported.");
        if (!kind.equals("snippet")) {
            Path path = localAbsolute(request.path("target").asText(""), "local source");
            request.put("target", path.toString());
        }
        if (!request.has("checks")) {
            var defaults = request.putArray("checks").add("code").add("quality");
            if (kind.equals("project")) defaults.add("unit").add("module");
        }
        if (request.has("expected") && !request.path("expected").asText("").isBlank()) {
            if (!request.path("checks").isArray()) throw new IllegalArgumentException("checks must be an array.");
            var checks = (com.fasterxml.jackson.databind.node.ArrayNode) request.path("checks");
            boolean included = false;
            for (var item : checks) if (item.asText().equals("expected")) included = true;
            if (!included) checks.add("expected");
        }
        WebApp.Run run = WebApp.prepareRun(request, runRoot);
        WebApp.execute(run);
        ObjectNode response = WebApp.snapshot(run);
        if (!kind.equals("snippet")) response.put("sourceTarget", request.path("target").asText());
        response.put("protocolVersion", 1).put("reportDirectory", run.folder.toAbsolutePath().toString());
        ObjectNode reports = response.putObject("reports");
        for (String filename : List.of("report.json", "report.html", "workflow.json", "source-quality.md", "code-fixes.md", "browser-map.json")) {
            Path file = run.folder.resolve(filename);
            if (Files.isRegularFile(file)) reports.put(filename, file.toAbsolutePath().toString());
        }
        return response;
    }

    /** One conservative verdict policy for the GUI and CLI; a failure cannot be hidden by review or missing evidence. */
    static ObjectNode verdict(ObjectNode response, String kind, boolean done, int runnerExit) {
        boolean behavior = false, incomplete = false;
        for (JsonNode row : response.path("rows")) {
            String status = row.path("status").asText();
            var evidence = row.path("executionEvidence");
            behavior |= evidence.path("confirmedTestsExecuted").asBoolean(false);
            if (Set.of("review", "repair", "notice", "skip").contains(status)) incomplete = true;
            if (!"finding".equals(row.path("kind").asText()) &&
                    Set.of("UNVERIFIED", "INCOMPLETE").contains(evidence.path("verificationStatus").asText())) incomplete = true;
        }
        int code;
        String outcome;
        if (!done) { code = runnerExit; outcome = "running"; }
        else if (response.path("failed").asInt() > 0 || runnerExit == 1) { code = 1; outcome = "failed"; }
        else if (runnerExit == 2) { code = 2; outcome = "runner_error"; }
        else if (incomplete || ("project".equals(kind) && !behavior) || response.path("passed").asInt() == 0) {
            code = 3; outcome = "incomplete";
        } else { code = 0; outcome = "passed_selected_checks"; }
        String verification = !done || code == 2 ? "UNVERIFIED" : code == 0 ? "VERIFIED" : code == 1 ? "FAILED" : "INCOMPLETE";
        return response.put("exitCode", code).put("outcome", outcome).put("verificationStatus", verification)
                .put("behaviorTestsExecuted", behavior)
                .put("scope", behavior ? "Selected behavioral tests executed; this is not proof of defect-free code."
                        : "No behavioral test execution confirmed; do not claim correctness.");
    }

    static String sha256(byte[] bytes) {
        try { return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    private static Path localAbsolute(String raw, String label) {
        if (raw == null || raw.isBlank() || raw.startsWith("\\") || raw.startsWith("//"))
            throw new IllegalArgumentException("Provide an absolute local path for " + label + ".");
        Path path = Path.of(raw);
        if (!path.isAbsolute()) throw new IllegalArgumentException("Provide an absolute local path for " + label + ".");
        return path.normalize();
    }
}
