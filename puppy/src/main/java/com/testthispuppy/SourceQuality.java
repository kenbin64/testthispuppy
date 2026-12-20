package com.testthispuppy;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import net.sourceforge.pmd.PMDConfiguration;
import net.sourceforge.pmd.PmdAnalysis;
import net.sourceforge.pmd.lang.LanguageRegistry;

/** Local source assessment. Preview never edits source, and apply only normalizes Java whitespace. */
final class SourceQuality {
    private static final Set<String> EXCLUDED = Set.of(".git", "node_modules", "target", "bin", "obj", "build",
            "dist", ".venv", "venv", "vendor", "coverage", "puppy-check");
    private static final Set<String> EXTENSIONS = Set.of("java", "cs", "py", "js", "mjs", "cjs", "jsx", "ts",
            "mts", "cts", "tsx", "html", "htm", "css");
    private static final Pattern LINE = Pattern.compile("([^\\r\\n]*)(\\r\\n|\\r|\\n|\\z)");
    private static final List<String> RULES = List.of("design/CognitiveComplexity", "design/CyclomaticComplexity",
            "design/NcssCount", "design/GodClass", "design/AvoidUncheckedExceptionsInSignatures",
            "bestpractices/UnusedLocalVariable", "bestpractices/UnusedPrivateMethod", "bestpractices/UnusedPrivateField",
            "codestyle/UnnecessaryImport", "codestyle/IdenticalCatchBranches", "errorprone/EmptyCatchBlock",
            "errorprone/AvoidCatchingThrowable", "errorprone/AvoidLosingExceptionInformation",
            "errorprone/UseCorrectExceptionLogging", "errorprone/AvoidDuplicateLiterals");

    private record Finding(String file, int line, String rule, String detail) {
    }

    private record Edit(Path path, String file, String before, String after, List<Integer> lines) {
    }

    private SourceQuality() {
    }

    static List<TestResult> run(Path target, Path reportDir, boolean apply) throws IOException {
        long start = System.currentTimeMillis();
        target = target.toAbsolutePath().normalize();
        reportDir = reportDir.toAbsolutePath().normalize();
        if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(target)) {
            return List.of(new TestResult("quality", "Invalid source target", false, target.toString(), 0));
        }
        Path root = Files.isDirectory(target) ? target : target.getParent();
        List<Path> files = collect(target, root, reportDir);
        Files.createDirectories(reportDir);
        List<Path> java = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        List<Edit> edits = new ArrayList<>();
        for (Path file : files) {
            String name = name(root, file);
            if (Files.size(file) > 1024 * 1024) {
                findings.add(new Finding(name, 0, "NotScanned", "File exceeds the 1 MiB source scan limit."));
                continue;
            }
            try {
                String original = Files.readString(file);
                boolean isJava = extension(file).equals("java");
                if (isJava) java.add(file);
                Edit edit = checkLines(file, name, original, isJava, findings);
                if (!edit.lines().isEmpty()) edits.add(edit);
            } catch (IOException e) {
                findings.add(new Finding(name, 0, "ReadError", "Could not read UTF-8 source: " + e.getClass().getSimpleName()));
            }
        }
        Set<String> failed = javaFindings(root, java, findings);
        List<Edit> eligible = edits.stream().filter(e -> !failed.contains(e.file())).toList();
        List<Edit> applied = new ArrayList<>();
        if (apply) {
            for (Edit edit : eligible) {
                try {
                    replace(root, edit);
                    applied.add(edit);
                } catch (IOException e) {
                    findings.add(new Finding(edit.file(), 0, "WriteError", oneLine(e.getMessage())));
                }
            }
        }
        findings.sort(Comparator.comparing(Finding::file).thenComparingInt(Finding::line).thenComparing(Finding::rule));
        Path report = reportDir.resolve("source-quality.md");
        Files.writeString(report, render(files.size(), findings, apply ? applied : eligible, apply));
        long skipped = findings.stream().filter(f -> f.rule().equals("NotScanned")).count();
        long errors = findings.stream().filter(f -> Set.of("Syntax", "AnalyzerError", "ReadError", "WriteError").contains(f.rule())).count();
        return List.of(new TestResult("quality", apply ? "Source quality and safe formatting" : "Source quality preview",
                files.size() > skipped && errors == 0, files.size() + " source file(s), " + findings.size() + " finding(s), "
                + errors + " error(s), " + (apply ? applied.size() + " formatted" : eligible.size() + " eligible for formatting")
                + "; see " + report.getFileName(), System.currentTimeMillis() - start));
    }

    private static List<Path> collect(Path target, Path root, Path reportDir) throws IOException {
        if (Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) {
            return usable(target, root) ? List.of(target) : List.of();
        }
        List<Path> files = new ArrayList<>();
        Path realRoot = root.toRealPath();
        Files.walkFileTree(target, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(target) && (dir.equals(reportDir) || EXCLUDED.contains(lower(dir))
                        || !dir.toRealPath().startsWith(realRoot))) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile() && usable(file, root)) files.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        files.sort(Comparator.naturalOrder());
        return files;
    }

    private static boolean usable(Path file, Path root) throws IOException {
        return EXTENSIONS.contains(extension(file)) && !lower(file).contains(".min.")
                && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath().startsWith(root.toRealPath());
    }

    private static String lower(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT);
    }

    private static String extension(Path path) {
        String name = lower(path);
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String name(Path root, Path file) {
        return root.relativize(file).toString().replace('\\', '/');
    }

    private static Edit checkLines(Path path, String file, String original, boolean java, List<Finding> findings) {
        // Text blocks and pre-tokenization Unicode escapes need a semantic formatter. Never edit these files.
        boolean format = java && !original.contains("\"\"\"") && !original.contains("\\" + "u") && !original.startsWith("\ufeff");
        var output = new StringBuilder(original.length());
        var changes = new ArrayList<Integer>();
        var lines = LINE.matcher(original);
        int number = 0;
        while (lines.find() && lines.start() < original.length()) {
            number++;
            String line = lines.group(1);
            int trailing = line.length();
            while (trailing > 0 && indentChar(line.charAt(trailing - 1))) trailing--;
            if (trailing != line.length()) findings.add(new Finding(file, number, "TrailingWhitespace", "Trailing space or tab."));
            int endOfIndent = 0;
            int column = 0;
            boolean tab = false;
            while (endOfIndent < trailing && indentChar(line.charAt(endOfIndent))) {
                char ch = line.charAt(endOfIndent++);
                if (ch == '\t') {
                    tab = true;
                    column += 4 - column % 4;
                } else column++;
            }
            if (tab) findings.add(new Finding(file, number, "TabIndent", "Review tab indentation against the project convention."));
            if (line.length() > 120) findings.add(new Finding(file, number, "LongLine", "Line exceeds 120 UTF-16 units."));
            String replacement = format ? " ".repeat(column) + line.substring(endOfIndent, trailing) : line;
            if (!replacement.equals(line)) changes.add(number);
            output.append(replacement).append(lines.group(2));
        }
        return new Edit(path, file, original, output.toString(), changes);
    }

    private static boolean indentChar(char ch) {
        return ch == ' ' || ch == '\t';
    }

    private static Set<String> javaFindings(Path root, List<Path> files, List<Finding> findings) {
        Set<String> failed = new HashSet<>();
        if (files.isEmpty()) return failed;
        var cfg = new PMDConfiguration();
        cfg.setDefaultLanguageVersion(LanguageRegistry.PMD.getLanguageById("java").getVersion("21"));
        cfg.setIgnoreIncrementalAnalysis(true);
        files.forEach(cfg::addInputPath);
        RULES.forEach(rule -> cfg.addRuleSet("category/java/" + rule.replace("/", ".xml/")));
        try (var pmd = PmdAnalysis.create(cfg)) {
            var report = pmd.performAnalysisAndCollectReport();
            for (var error : report.getProcessingErrors()) {
                String file = name(root, Path.of(error.getFileId().getAbsolutePath()));
                failed.add(file);
                boolean parse = CodeCheck.isParseError(error.getError());
                String detail = error.getError().getMessage();
                findings.add(new Finding(file, parse ? parseLine(detail) : 0,
                        parse ? "Syntax" : "AnalyzerError", oneLine(detail)));
            }
            for (var issue : report.getViolations()) {
                String file = name(root, Path.of(issue.getFileId().getAbsolutePath()));
                findings.add(new Finding(file, issue.getBeginLine(), issue.getRule().getName(), oneLine(issue.getDescription())));
            }
        } catch (RuntimeException e) {
            files.forEach(p -> failed.add(name(root, p)));
            findings.add(new Finding(".", 0, "AnalyzerError", "PMD did not complete: " + oneLine(e.getMessage())));
        }
        return failed;
    }

    private static int parseLine(String message) {
        if (message == null) return 0;
        var match = Pattern.compile("(?i)(?:line\\s+(\\d+)|\\b(\\d+):\\d+\\b)").matcher(message);
        if (!match.find()) return 0;
        try {
            return Integer.parseInt(match.group(1) != null ? match.group(1) : match.group(2));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void replace(Path root, Edit edit) throws IOException {
        Path file = edit.path();
        unchanged(root, edit);
        Path temp = Files.createTempFile(file.getParent(), ".puppy-format-", ".tmp");
        try {
            Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
            Files.writeString(temp, edit.after());
            unchanged(root, edit);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void unchanged(Path root, Edit edit) throws IOException {
        if (!usable(edit.path(), root) || !Files.readString(edit.path()).equals(edit.before())) {
            throw new IOException("Source changed after the scan; rerun before applying.");
        }
    }

    private static String render(int count, List<Finding> findings, List<Edit> changes, boolean apply) {
        var report = new StringBuilder("# Source quality\n\nMode: ");
        report.append(apply ? "explicit apply" : "preview, source unchanged").append("\n\n")
                .append("Supported files: ").append(count).append("\n\n")
                .append("PMD analyzes Java 21 syntax, complexity, exception handling and selected redundancy rules. ")
                .append("Other languages get line-style diagnostics here; use the native project module for syntax and behavior.\n\n")
                .append("Apply only normalizes Java leading tabs at four-column tab stops and removes trailing whitespace ")
                .append("after successful parsing. Files with text blocks, Unicode escapes or a byte-order mark are left alone. ")
                .append("No tokens or comments are inserted or removed. This does not prove security or behavior.\n\n## Findings\n\n");
        if (findings.isEmpty()) report.append("None from the enabled checks.\n");
        for (Finding f : findings) {
            report.append("- ").append(escape(f.file()));
            if (f.line() > 0) report.append(':').append(f.line());
            report.append(" **").append(f.rule()).append("**: ").append(escape(f.detail())).append('\n');
        }
        report.append("\n## Formatting ").append(apply ? "applied" : "preview").append("\n\n");
        if (changes.isEmpty()) report.append("No eligible edits.\n");
        for (Edit e : changes) {
            report.append("- ").append(escape(e.file())).append(": ").append(e.lines().size())
                    .append(" line(s); first affected lines ").append(e.lines().stream().limit(20).toList()).append('\n');
        }
        return report.toString();
    }

    private static String oneLine(String text) {
        if (text == null) return "No additional detail.";
        String line = text.lines().filter(s -> !s.isBlank()).findFirst().orElse("No additional detail.").strip();
        return line.substring(0, Math.min(line.length(), 360));
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("[", "&#91;").replace("]", "&#93;").replace("\n", " ").replace("\r", " ");
    }
}
