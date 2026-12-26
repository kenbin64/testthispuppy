package com.testthispuppy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Predicate;

/** Conservative freshness boundary for structured native report files. */
final class NativeReportEvidence {
    private NativeReportEvidence() {}
    private static final long MAX = 16_000_000;
    record Captured(Path path, byte[] bytes, TestCounts counts) {}
    static Map<Path,String> snapshot(Path root, Predicate<Path> match) throws IOException {
        Map<Path,String> before = new LinkedHashMap<>();
        if (!Files.isDirectory(root)) return before;
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(match).filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                before.put(file, Files.size(file) <= MAX ? HeadlessRun.sha256(Files.readAllBytes(file)) : "oversized");
            }
        }
        return before;
    }
    static List<Captured> fresh(Path root, Predicate<Path> match, Map<Path,String> before, long started,
                                Path archive, String runner) throws IOException {
        var found = new java.util.ArrayList<Captured>();
        Files.createDirectories(archive);
        if (!Files.isDirectory(root)) return found;
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(match).filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS)).sorted().toList()) {
                if (Files.getLastModifiedTime(file).toMillis() < started) continue;
                if (Files.size(file) > MAX) {
                    // Record the unresolved fresh report rather than omit it from completeness.
                    byte[] marker = ("Oversized native report not parsed: " + file.getFileName()
                            + "; bytes=" + Files.size(file)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    Path copy = archive.resolve("report-" + found.size() + "-oversized.txt");
                    Files.write(copy, marker, StandardOpenOption.CREATE_NEW);
                    found.add(new Captured(copy, marker, null));
                    continue;
                }
                byte[] bytes = Files.readAllBytes(file);
                String hash = HeadlessRun.sha256(bytes);
                if (hash.equals(before.get(file))) continue;
                Path copy = archive.resolve("report-" + found.size() + "-" + file.getFileName());
                Files.write(copy, bytes, StandardOpenOption.CREATE_NEW);
                TestCounts counts = NativeTestParsers.parse(runner, new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                found.add(new Captured(copy, bytes, counts));
            }
        }
        return found;
    }
    static TestCounts sum(List<Captured> reports) {
        if (reports.isEmpty()) return null;
        var unique = new java.util.LinkedHashMap<String,TestCounts>();
        boolean incomplete = false;
        for (Captured report : reports) {
            if (report.counts() == null || unique.putIfAbsent(HeadlessRun.sha256(report.bytes()), report.counts()) != null)
                incomplete = true;
        }
        if (unique.isEmpty()) return null;
        if (incomplete) {
            var observed = List.copyOf(unique.values());
            // Do not discard a measured failure from a valid report because another report is missing.
            return new TestCounts(null, total(observed, TestCounts::passed), total(observed, TestCounts::failed),
                    null, null, null);
        }
        var counts = reports.stream().map(Captured::counts).toList();
        return new TestCounts(total(counts, TestCounts::discovered), total(counts, TestCounts::passed),
                total(counts, TestCounts::failed), total(counts, TestCounts::skipped),
                total(counts, TestCounts::todo), total(counts, TestCounts::cancelled));
    }
    private static Long total(List<TestCounts> counts, java.util.function.Function<TestCounts,Long> get) {
        long sum = 0;
        for (TestCounts row : counts) {
            Long value = get.apply(row);
            if (value == null) return null;
            sum = Math.addExact(sum, value);
        }
        return sum;
    }
}
