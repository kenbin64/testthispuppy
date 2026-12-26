package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Local evidence only. No application test connection or raw diagnostic input is stored here. */
final class EvidenceStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final String url;

    EvidenceStore(Path file) throws IOException, SQLException {
        Path path = file.toAbsolutePath().normalize();
        if (path.getParent() == null || path.toString().contains(";")) {
            throw new IOException("Use a regular local evidence database file path.");
        }
        Files.createDirectories(path.getParent());
        url = "jdbc:h2:file:" + path.toString().replace('\\', '/');
        try (var conn = DriverManager.getConnection(url); var statement = conn.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS evidence (
                        id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        saved_at VARCHAR(40) NOT NULL,
                        kind VARCHAR(20) NOT NULL,
                        title VARCHAR(100) NOT NULL,
                        evidence_json CLOB NOT NULL
                    )
                    """);
        }
    }

    record Entry(long id, String date, String kind, String title, String json) {}

    void saveDiagnostic(LogAnalyzer.Summary summary) throws IOException, SQLException {
        save("diagnostic", "Pasted diagnostic summary", JSON.writeValueAsString(summary));
    }

    void saveReport(List<TestResult> rows) throws IOException, SQLException {
        long skipped = rows.stream().filter(Reporter::skipped).count();
        long failed = rows.stream().filter(r -> !r.passed()).count();
        long review = rows.stream().filter(r -> r.passed() && r.kind().equals("review")).count();
        String totals = JSON.writeValueAsString(java.util.Map.of("passed", rows.size() - failed - skipped - review,
                "failed", failed, "skipped", skipped, "review", review));
        save("report", "Test report totals", totals);
    }

    void importReport(String raw) throws IOException, SQLException {
        if (raw.length() > 128 * 1024) throw new IllegalArgumentException("Report too large.");
        com.fasterxml.jackson.databind.JsonNode report;
        try {
            report = JSON.reader()
                    .with(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                    .with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(raw);
        } catch (IOException e) {
            throw new IllegalArgumentException("Expected valid report JSON.");
        }
        if (report == null || !report.isObject() || !report.path("ranAt").isTextual()
                || !report.path("results").isArray()) throw new IllegalArgumentException("Invalid report schema.");
        try {
            java.time.LocalDateTime.parse(report.path("ranAt").asText());
        } catch (java.time.format.DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid report timestamp.");
        }
        int passed = 0, failed = 0, skipped = 0, review = 0;
        for (var row : report.path("results")) {
            if (!row.isObject() || !row.path("passed").isBoolean() || !row.path("kind").isTextual()
                    || !row.path("name").isTextual() || !row.path("detail").isTextual()) {
                throw new IllegalArgumentException("Invalid report row.");
            }
            count(row, "millis");
            boolean ok = row.path("passed").booleanValue();
            String kind = row.path("kind").asText();
            String status;
            if ("review".equals(kind)) {
                // Reporter deliberately exports review as not passed, with its separate disposition.
                if (ok || !"review".equals(row.path("status").asText()))
                    throw new IllegalArgumentException("Inconsistent review row.");
                status = "review";
            } else {
                String evidence = row.path("executionEvidence").path("verificationStatus").asText();
                boolean typedSkip = java.util.Set.of("UNVERIFIED", "INCOMPLETE").contains(evidence)
                        && "skip".equals(row.path("status").asText()) && !ok;
                // Older exports stored skips as passed=true; current exports do not.
                status = typedSkip || kind.equals("skip") ? "skip" : !ok ? "fail" : "pass";
            }
            if (row.has("status") && (!row.path("status").isTextual() || !status.equals(row.path("status").asText()))) {
                throw new IllegalArgumentException("Inconsistent report row.");
            }
            switch (status) {
                case "pass" -> passed++;
                case "fail" -> failed++;
                case "skip" -> skipped++;
                case "review" -> review++;
            }
        }
        if (count(report, "passed") != passed || count(report, "failed") != failed
                || (report.has("skipped") ? count(report, "skipped") : 0) != skipped
                || (report.has("review") ? count(report, "review") : 0) != review) {
            throw new IllegalArgumentException("Report totals do not match its rows.");
        }
        save("report", "Imported test report totals", JSON.writeValueAsString(
                java.util.Map.of("passed", passed, "failed", failed, "skipped", skipped, "review", review)));
    }

    private static long count(com.fasterxml.jackson.databind.JsonNode node, String key) {
        var value = node.path(key);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() < 0) {
            throw new IllegalArgumentException("Invalid report counter.");
        }
        return value.longValue();
    }

    String exportRecent() throws IOException, SQLException {
        var data = JSON.createArrayNode();
        for (Entry entry : recent()) {
            var row = data.addObject();
            row.put("id", entry.id());
            row.put("savedAt", entry.date());
            row.put("kind", entry.kind());
            row.put("title", entry.title());
            row.set("evidence", JSON.readTree(entry.json()));
        }
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(data);
    }

    private void save(String kind, String title, String json) throws SQLException {
        try (var conn = DriverManager.getConnection(url); var statement = conn.prepareStatement(
                "INSERT INTO evidence (saved_at,kind,title,evidence_json) VALUES (?,?,?,?)")) {
            statement.setString(1, Instant.now().toString());
            statement.setString(2, kind);
            statement.setString(3, title);
            statement.setString(4, json);
            statement.executeUpdate();
        }
    }

    List<Entry> recent() throws SQLException {
        List<Entry> entries = new ArrayList<>();
        try (var conn = DriverManager.getConnection(url); var statement = conn.createStatement();
                var rows = statement.executeQuery("SELECT id,saved_at,kind,title,evidence_json FROM evidence ORDER BY id DESC FETCH FIRST 25 ROWS ONLY")) {
            while (rows.next()) {
                entries.add(new Entry(rows.getLong(1), rows.getString(2), rows.getString(3), rows.getString(4), rows.getString(5)));
            }
        }
        return List.copyOf(entries);
    }
}
