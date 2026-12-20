package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.List;
import java.util.Set;

/** Apply one human-approved, AI-proposed implementation edit, then rerun the exact original request.
 * No AI model runs here; the test outcome is produced only by the deterministic headless runner. */
final class HeadlessRepair {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> BLOCKED = Set.of(".git", "target", "build", "dist", "node_modules", "vendor",
            "test", "tests", "__tests__", "spec", "specs", "fixtures", "coverage");
    record Plan(ObjectNode preview, LocalEditSessions editor, LocalEditSessions.View opened, String updated,
                byte[] requestBytes) {}

    private HeadlessRepair() {}

    static int run(String mode, String request, String report, String proposal, String receipt, String result) throws IOException {
        if ("deterministic-preview".equals(mode) || "deterministic-apply-approved".equals(mode))
            return HeadlessDeterministicRepair.run(mode, request, report, proposal, receipt, result);
        Path receiptPath = absolute(receipt);
        Plan plan = plan(absolute(request), absolute(report), absolute(proposal));
        if ("preview".equals(mode)) {
            writeNew(receiptPath, plan.preview());
            System.out.println("Preview only. No source changed. Review: " + receiptPath);
            return 0;
        }
        if (!"apply-approved".equals(mode)) throw new IOException("Choose preview or apply-approved after human review.");
        JsonNode accepted = JSON.readTree(readLocal(receiptPath, 1024 * 1024));
        if (!accepted.equals(plan.preview())) throw new IOException("Preview is stale or does not match this proposal. Review again.");
        Path resultPath = absolute(result);
        if (Files.exists(resultPath, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Choose a new result path.");
        if (!Files.isDirectory(resultPath.getParent())) throw new IOException("Result parent must exist.");
        // Reserve the fresh report before making the one approved change. The shared editor
        // checks exact source bytes/identity again and writes atomically, preserving line endings.
        try (var out = Files.newBufferedWriter(resultPath, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ObjectNode current;
            boolean applied = false;
            try {
                plan.editor().save(plan.opened().id(), plan.opened().version(), plan.updated());
                applied = true;
                System.out.println("Applied approved implementation edit: " + plan.opened().path());
                System.out.println("Rerunning the exact original request. The runner, not AI, supplies the verdict.");
                current = HeadlessRun.execute(JSON.readTree(plan.requestBytes()), HeadlessRun.ROOT);
                current.put("requestSha256", HeadlessRun.sha256(plan.requestBytes()));
            } catch (IOException | IllegalArgumentException failure) {
                current = JSON.createObjectNode().put("protocolVersion", 1).put("outcome", "runner_error")
                        .put("exitCode", 2).put("done", true).put("error", String.valueOf(failure.getMessage()));
            }
            current.putObject("repair").put("applied", applied).put("source", plan.opened().path())
                    .put("priorReportSha256", plan.preview().path("reportSha256").asText())
                    .put("incidentIndex", plan.preview().path("incidentIndex").asInt())
                    .put("approvalReceipt", receiptPath.toString());
            JSON.writerWithDefaultPrettyPrinter().writeValue(out, current);
            return current.path("exitCode").asInt(2);
        }
    }

    static Plan plan(Path requestPath, Path reportPath, Path proposalPath) throws IOException {
        byte[] reqBytes = readLocal(requestPath, 1024 * 1024);
        byte[] reportBytes = readLocal(reportPath, 16 * 1024 * 1024);
        byte[] proposalBytes = readLocal(proposalPath, 256 * 1024);
        JsonNode request = JSON.readTree(reqBytes), report = JSON.readTree(reportBytes), proposal = JSON.readTree(proposalBytes);
        if (request == null || !request.isObject() || !Set.of("file", "project").contains(request.path("kind").asText()))
            throw new IOException("Repair needs a tested local file or project request.");
        if (report == null || !report.isObject() || report.path("protocolVersion").asInt() != 1
                || !report.path("done").asBoolean() || !Set.of("failed", "incomplete").contains(report.path("outcome").asText())
                || !HeadlessRun.sha256(reqBytes).equals(report.path("requestSha256").asText()))
            throw new IOException("Provide the actual failed/incomplete result of this exact request.");
        // Compare the supplied report against the software's preserved raw run receipt.
        // This is a consistency check, not a cryptographic trust boundary against a filesystem owner.
        Path recordedRun = absolute(report.path("reportDirectory").asText());
        JsonNode recorded = JSON.readTree(readLocal(recordedRun.resolve("workflow.json"), 16 * 1024 * 1024));
        for (String field : List.of("id", "label", "done", "passed", "failed", "skipped", "review", "rows")) {
            if (recorded == null || !report.path(field).equals(recorded.path(field)))
                throw new IOException("Result does not match the preserved software run: " + field);
        }
        Path scope = absolute(request.path("target").asText());
        if (!scope.toString().equals(report.path("sourceTarget").asText())) throw new IOException("The report target does not match.");
        if (proposal == null || !proposal.isObject() || !proposal.path("incidentIndex").isIntegralNumber()
                || !proposal.path("file").isTextual() || !proposal.path("before").isTextual()
                || !proposal.path("after").isTextual() || !proposal.path("reason").isTextual())
            throw new IOException("Proposal requires incidentIndex, file, before, after and reason.");
        int incident = proposal.path("incidentIndex").asInt(-1);
        boolean observed = false;
        for (JsonNode row : report.path("rows")) if (row.path("index").asInt(-2) == incident
                && Set.of("fail", "review", "repair").contains(row.path("status").asText())) observed = true;
        if (!observed) throw new IOException("Choose an actual reported incident, not a passing check.");
        Path root = Files.isDirectory(scope) ? scope : scope.getParent();
        Path relative = Path.of(proposal.path("file").asText());
        if (relative.isAbsolute() || relative.getNameCount() == 0) throw new IOException("Specify a file relative to the selected project.");
        for (Path part : relative) {
            String name = part.toString().toLowerCase(Locale.ROOT);
            if (name.equals("..") || name.equals(".") || BLOCKED.contains(name))
                throw new IOException("Scope escape, test and generated folders are not editable in this repair workflow.");
        }
        String name = relative.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.contains(".test.") || name.contains(".spec.") || name.startsWith("test_") || name.endsWith("_test.py")
                || name.matches(".*(?:test|tests|spec)\\.(?:java|cs|kt)$") || name.equals("pom.xml")
                || name.equals("package.json") || name.endsWith(".csproj"))
            throw new IOException("Do not change tests or build definitions to manufacture a passing result.");
        Path target = root.resolve(relative).normalize();
        var editor = new LocalEditSessions();
        var opened = editor.open(target, scope, 1, 1);
        String before = proposal.path("before").asText().replace("\r\n", "\n").replace('\r', '\n');
        String after = proposal.path("after").asText().replace("\r\n", "\n").replace('\r', '\n');
        String reason = proposal.path("reason").asText().strip();
        if (before.isBlank() || before.equals(after) || reason.isBlank()) throw new IOException("Provide a nonempty exact change and reason.");
        String content = opened.content();
        int first = content.indexOf(before);
        if (first < 0 || content.indexOf(before, first + 1) >= 0)
            throw new IOException("The before text must match exactly once in the implementation source.");
        String proposed = content.substring(0, first) + after + content.substring(first + before.length());
        // A human reviews the exact text, file and hashes. The launcher cannot authenticate who
        // passed apply-approved; the caller must only invoke it after actual human approval.
        ObjectNode preview = JSON.createObjectNode().put("protocolVersion", 1).put("done", true).put("exitCode", 0)
                .put("outcome", "preview_only").put("requestSha256", HeadlessRun.sha256(reqBytes))
                .put("reportSha256", HeadlessRun.sha256(reportBytes)).put("proposalSha256", HeadlessRun.sha256(proposalBytes))
                .put("sourceSha256", HeadlessRun.sha256(readLocal(target, 256 * 1024))).put("source", opened.path())
                .put("incidentIndex", incident).put("line", 1 + (int) content.substring(0, first).chars().filter(c -> c == '\n').count())
                .put("before", before).put("after", after).put("reason", reason)
                .put("message", "Preview only. Human approval required; no source has changed.");
        return new Plan(preview, editor, opened, proposed, reqBytes);
    }

    static Path absolute(String value) throws IOException {
        if (value == null || value.isBlank() || value.startsWith("\\") || value.startsWith("//")) throw new IOException("Use absolute local paths.");
        Path p = Path.of(value);
        if (!p.isAbsolute()) throw new IOException("Use absolute local paths.");
        return p.normalize();
    }

    static byte[] readLocal(Path p, int max) throws IOException {
        if (!Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(p) || Files.size(p) > max)
            throw new IOException("Select a regular bounded local JSON file: " + p);
        byte[] bytes;
        try (var input = Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS)) { bytes = input.readNBytes(max + 1); }
        if (bytes.length > max) throw new IOException("Input is too large.");
        return bytes;
    }

    private static void writeNew(Path p, ObjectNode value) throws IOException {
        try (var out = Files.newBufferedWriter(p, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            JSON.writerWithDefaultPrettyPrinter().writeValue(out, value);
        }
    }
}
