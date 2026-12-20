package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Token-free, specifically reviewed repair queue. Reuses the same guarded source-quality engine as Fix all. */
final class HeadlessDeterministicRepair {
    private static final ObjectMapper JSON = new ObjectMapper();
    record FileWork(SourceQuality.Edit edit, Set<Integer> lines) {}
    record Plan(ObjectNode preview, Path root, byte[] request, Map<Path, FileWork> files) {}
    private HeadlessDeterministicRepair() {}

    static int run(String mode, String request, String report, String selection, String receipt, String result) throws IOException {
        Path receiptPath = HeadlessRepair.absolute(receipt);
        Plan plan = plan(HeadlessRepair.absolute(request), HeadlessRepair.absolute(report), HeadlessRepair.absolute(selection));
        if ("deterministic-preview".equals(mode)) {
            writeNew(receiptPath, plan.preview());
            System.out.println("Deterministic preview only; no code changed: " + receiptPath);
            return 0;
        }
        if (!JSON.readTree(HeadlessRepair.readLocal(receiptPath, 16*1024*1024)).equals(plan.preview()))
            throw new IOException("The reviewed repair list is stale. Preview again.");
        Path output = HeadlessRepair.absolute(result);
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(output.getParent()))
            throw new IOException("Choose a new result JSON in an existing local folder.");
        // Validate every file before edits. The per-file atomic guard checks again at write time.
        for (FileWork item : plan.files().values()) SourceQuality.previewLines(plan.root(), item.edit(), item.lines());
        try (var writer = Files.newBufferedWriter(output, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            var applied = JSON.createArrayNode();
            var skipped = JSON.createArrayNode();
            for (FileWork item : plan.files().values()) {
                try {
                    SourceQuality.applyLines(plan.root(), item.edit(), item.lines());
                    applied.addObject().put("source", item.edit().path().toString()).put("lines", item.lines().size());
                } catch (IOException changed) {
                    skipped.addObject().put("source", item.edit().path().toString()).put("reason", String.valueOf(changed.getMessage()));
                }
            }
            ObjectNode current;
            try {
                current = HeadlessRun.execute(JSON.readTree(plan.request()), HeadlessRun.ROOT);
                current.put("requestSha256", HeadlessRun.sha256(plan.request()));
            } catch (IOException | IllegalArgumentException failure) {
                current = JSON.createObjectNode().put("protocolVersion", 1).put("done", true).put("exitCode", 2)
                        .put("outcome", "runner_error").put("error", String.valueOf(failure.getMessage()));
            }
            current.putObject("deterministicRepair").set("applied", applied);
            ((ObjectNode)current.path("deterministicRepair")).set("skipped", skipped);
            if (!skipped.isEmpty() && current.path("exitCode").asInt() == 0) current.put("outcome", "incomplete").put("exitCode", 3);
            JSON.writerWithDefaultPrettyPrinter().writeValue(writer, current);
            System.out.println("Applied deterministic repairs in " + applied.size() + " file(s); skipped " + skipped.size() + "; reran original request.");
            return current.path("exitCode").asInt(2);
        }
    }

    static Plan plan(Path request, Path report, Path selection) throws IOException {
        byte[] reqBytes = HeadlessRepair.readLocal(request, 1024*1024);
        byte[] reportBytes = HeadlessRepair.readLocal(report, 16*1024*1024);
        byte[] selectBytes = HeadlessRepair.readLocal(selection, 256*1024);
        JsonNode req = JSON.readTree(reqBytes), prior = JSON.readTree(reportBytes), select = JSON.readTree(selectBytes);
        if (req == null || !req.isObject() || !Set.of("file","project").contains(req.path("kind").asText())
                || prior == null || !prior.path("done").asBoolean() || prior.path("protocolVersion").asInt()!=1
                || !HeadlessRun.sha256(reqBytes).equals(prior.path("requestSha256").asText()))
            throw new IOException("Select the actual completed local source run and its exact request.");
        Path scope = HeadlessRepair.absolute(req.path("target").asText());
        if (!scope.toString().equals(prior.path("sourceTarget").asText())) throw new IOException("Source target changed.");
        Path runDir = HeadlessRepair.absolute(prior.path("reportDirectory").asText());
        JsonNode recorded = JSON.readTree(HeadlessRepair.readLocal(runDir.resolve("workflow.json"),16*1024*1024));
        if (!prior.path("rows").equals(recorded.path("rows")) || !prior.path("id").equals(recorded.path("id")))
            throw new IOException("Result does not match the software's saved run.");
        if (select == null || !select.isObject() || (select.path("all").asBoolean() == select.path("indices").isArray()))
            throw new IOException("Choose all:true or an array of exact repairable incident indices.");
        Set<Integer> indices = new LinkedHashSet<>();
        if (select.path("all").asBoolean()) {
            for (var row : prior.path("rows")) if (row.path("canFix").asBoolean()) indices.add(row.path("index").asInt());
        } else for (var item : select.path("indices")) {
            if (!item.isIntegralNumber() || item.asInt() < 0 || !indices.add(item.asInt())) throw new IOException("Invalid repair index.");
        }
        if (indices.isEmpty() || indices.size() > 1000) throw new IOException("Choose one to 1000 reported eligible repairs.");
        Path temp = Files.createTempDirectory("ttp-deterministic-preview-");
        WebRunChecks.Batch checked;
        try {
            WebRunChecks.Request requestValue = WebRunChecks.request(req, null);
            checked = WebRunChecks.run(requestValue, "quality", temp);
        } catch (Exception failure) {
            throw new IOException("Could not recompute safe source repairs.", failure);
        } finally {
            Files.deleteIfExists(temp.resolve("source-quality.md"));
            Files.deleteIfExists(temp);
        }
        Path root = Files.isDirectory(scope) ? scope : scope.getParent();
        var files = new LinkedHashMap<Path, FileWork>();
        ObjectNode preview = JSON.createObjectNode().put("protocolVersion",1).put("done",true).put("exitCode",0)
                .put("outcome","deterministic_preview_only").put("requestSha256", HeadlessRun.sha256(reqBytes))
                .put("reportSha256", HeadlessRun.sha256(reportBytes)).put("selectionSha256",HeadlessRun.sha256(selectBytes))
                .put("message","Verified deterministic preview only. No AI model has been called; no source changed.");
        var rows = preview.putArray("repairs");
        for (int index : indices) {
            JsonNode original = null;
            for (JsonNode row : prior.path("rows")) if (row.path("index").asInt(-1)==index) { original=row; break; }
            if (original == null || !original.path("canFix").asBoolean()) throw new IOException("Not a verified automatic repair: " + index);
            final JsonNode record = original;
            var match = checked.findings().stream().filter(f -> f.edit()!=null && f.name().equals(record.path("name").asText())
                    && f.source().equals(record.path("source").asText()) && f.line()==record.path("line").asInt()).findFirst()
                    .orElseThrow(() -> new IOException("Repair is no longer available: " + index));
            var e=match.edit();
            var line=SourceQuality.previewLines(root,e,Set.of(match.line())).get(match.line());
            files.computeIfAbsent(e.path(), ignored -> new FileWork(e, new LinkedHashSet<>())).lines().add(match.line());
            rows.addObject().put("index",index).put("source",match.source()).put("line",match.line()).put("rule",match.name())
                    .put("before",line.before()).put("after",line.after()).put("fileSha256",HeadlessRun.sha256(HeadlessRepair.readLocal(e.path(),1024*1024)));
        }
        return new Plan(preview,root,reqBytes,files);
    }

    private static void writeNew(Path p, JsonNode value) throws IOException {
        try (var writer = Files.newBufferedWriter(p, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            JSON.writerWithDefaultPrettyPrinter().writeValue(writer,value);
        }
    }
}
