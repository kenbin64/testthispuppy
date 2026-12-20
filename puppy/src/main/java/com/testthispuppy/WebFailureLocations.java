package com.testthispuppy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads only locations explicitly reported by local checkers, never guesses which implementation is wrong. */
final class WebFailureLocations {
    static final String ASSERTION = "test-assertion", STACK = "test-stack", COMPILER = "compiler";
    private static final long MAX_LOG = 2L * 1024 * 1024;
    private static final Pattern ANSI = Pattern.compile("\\x1B\\[[0-?]*[ -/]*[@-~]");
    private static final Pattern LINE_COLUMN = Pattern.compile("^(.+):(\\d+):(\\d+)$");
    private static final Pattern FILE_LINE = Pattern.compile("^(.+):(\\d+)$");
    private static final Pattern PYTHON_FRAME = Pattern.compile("^File \"([^\"]+)\", line (\\d+)(?:, in .*)?$");
    private static final Pattern PYTEST = Pattern.compile("^(.+\\.py):(\\d+): (?:([A-Za-z_][\\w.]*))$");
    private static final Pattern DOTNET_FRAME = Pattern.compile("^at .* in (.+\\.cs):line (\\d+)$");
    private static final Pattern DOTTED_COMPILER = Pattern.compile("^(.+\\.(?:cs|tsx?|mts|cts))\\((\\d+),(\\d+)\\): error (?:CS|TS)\\d+:.*$");
    private static final Pattern MAVEN_COMPILER = Pattern.compile("^(?:\\[ERROR] )(.+\\.java):\\[(\\d+),(\\d+)](?: .*)?$");
    private static final Pattern NODE_STACK_PATH = Pattern.compile(".*\\.(?:cjs|mjs|js|cts|mts|ts|tsx|jsx)", Pattern.CASE_INSENSITIVE);
    private static final Pattern GOOD_FILE = Pattern.compile(".*\\.(?:cjs|mjs|js|cts|mts|ts|tsx|jsx|py|cs|java)", Pattern.CASE_INSENSITIVE);

    record Location(String source, int line, int column, String locationKind) {
        String label() {
            return switch (locationKind) {
                case ASSERTION -> "Reported test assertion";
                case STACK -> "Reported test stack frame";
                case COMPILER -> "Reported compiler location";
                default -> "Reported source location";
            };
        }

        String detail() {
            return locationKind.equals(COMPILER) ? "Location given by the compiler."
                    : "Location reported by the test runner; it does not identify the implementation defect.";
        }
    }

    private WebFailureLocations() {}

    static List<Location> inspect(Path root, String check, Path folder) {
        if (root == null || !Files.isDirectory(root)) return List.of();
        try {
            Path realRoot = root.toRealPath();
            LinkedHashSet<Location> result = new LinkedHashSet<>();
            if ("unit".equals(check)) {
                Path direct = folder.resolve("node-test-direct.log");
                if (Files.isRegularFile(direct)) {
                    result.addAll(node(realRoot, lines(direct)));
                } else {
                    result.addAll(node(realRoot, lines(folder.resolve("node-test.log"))));
                    result.addAll(node(realRoot, lines(folder.resolve("npm-test.log"))));
                }
                result.addAll(python(realRoot, lines(folder.resolve("python-tests.log"))));
                result.addAll(dotnet(realRoot, lines(folder.resolve("dotnet-test.log"))));
                result.addAll(compiler(realRoot, lines(folder.resolve("unit-tests.log")), MAVEN_COMPILER));
            } else if ("module".equals(check)) {
                result.addAll(compiler(realRoot, lines(folder.resolve("maven-compile.log")), MAVEN_COMPILER));
                result.addAll(dotnet(realRoot, lines(folder.resolve("dotnet-build.log"))));
                result.addAll(compiler(realRoot, lines(folder.resolve("typescript-typecheck.log")), DOTTED_COMPILER));
                result.addAll(nodeSyntax(realRoot, lines(folder.resolve("node-syntax.log"))));
            }
            return result.stream().limit(50).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static List<String> lines(Path file) {
        try {
            if (!Files.isRegularFile(file) || Files.size(file) > MAX_LOG) return List.of();
            return new String(Files.readAllBytes(file), StandardCharsets.UTF_8).lines()
                    .map(line -> ANSI.matcher(line).replaceAll("").strip()).toList();
        } catch (IOException denied) {
            return List.of();
        }
    }

    private static List<Location> node(Path root, List<String> lines) {
        var result = new ArrayList<Location>();
        boolean inFailure = false, assertion = false;
        Location first = null;
        for (String line : lines) {
            if (line.startsWith("test at ") || line.matches("^not ok [0-9]+(?: .*)?$")) {
                if (first != null) result.add(asAssertion(first, assertion));
                first = null;
                assertion = false;
                inFailure = true;
                continue;
            }
            if (line.matches("^ok [0-9]+(?: .*)?$")) {
                if (first != null) result.add(asAssertion(first, assertion));
                first = null;
                assertion = false;
                inFailure = false;
            }
            if (!inFailure) continue;
            if (line.contains("ERR_ASSERTION") || line.startsWith("AssertionError")) assertion = true;
            if (first == null && line.startsWith("at ")) {
                String frame = line.substring(3);
                int split = frame.indexOf(" (");
                if (split >= 0 && frame.endsWith(")")) frame = frame.substring(split + 2, frame.length() - 1);
                Matcher match = LINE_COLUMN.matcher(frame);
                if (match.matches() && NODE_STACK_PATH.matcher(match.group(1)).matches())
                    first = verify(root, match.group(1), match.group(2), match.group(3), STACK);
            }
        }
        if (first != null) result.add(asAssertion(first, assertion));
        return result;
    }

    private static Location asAssertion(Location value, boolean assertion) {
        return assertion ? new Location(value.source(), value.line(), value.column(), ASSERTION) : value;
    }

    private static List<Location> nodeSyntax(Path root, List<String> lines) {
        List<Location> result = new ArrayList<>();
        for (int i = 0; i + 1 < lines.size(); i++) {
            Matcher m = FILE_LINE.matcher(lines.get(i));
            if (m.matches() && NODE_STACK_PATH.matcher(m.group(1)).matches()
                    && lines.subList(i + 1, Math.min(i + 6, lines.size())).stream().anyMatch(x -> x.startsWith("SyntaxError:"))) {
                add(result, verify(root, m.group(1), m.group(2), "0", COMPILER));
            }
        }
        return result;
    }

    private static List<Location> python(Path root, List<String> lines) {
        List<Location> result = new ArrayList<>();
        Location latestFrame = null;
        for (String line : lines) {
            if (line.startsWith("Traceback (most recent call last):")) latestFrame = null;
            Matcher frame = PYTHON_FRAME.matcher(line);
            if (frame.matches()) {
                Location current = verify(root, frame.group(1), frame.group(2), "0", STACK);
                if (current != null) latestFrame = current;
            } else {
                Matcher pytest = PYTEST.matcher(line);
                if (pytest.matches()) {
                    add(result, verify(root, pytest.group(1), pytest.group(2), "0",
                            pytest.group(3).endsWith("AssertionError") ? ASSERTION : STACK));
                } else if (latestFrame != null && line.matches("^[A-Za-z_.][\\w.]*(?:Error|Exception)(?::.*)?$")) {
                    result.add(asAssertion(latestFrame, line.startsWith("AssertionError")));
                    latestFrame = null;
                }
            }
        }
        return result;
    }

    private static List<Location> dotnet(Path root, List<String> lines) {
        List<Location> result = new ArrayList<>(compiler(root, lines, DOTTED_COMPILER));
        for (String line : lines) {
            Matcher m = DOTNET_FRAME.matcher(line);
            if (m.matches()) add(result, verify(root, m.group(1), m.group(2), "0", STACK));
        }
        return result;
    }

    private static List<Location> compiler(Path root, List<String> lines, Pattern pattern) {
        List<Location> result = new ArrayList<>();
        for (String line : lines) {
            Matcher m = pattern.matcher(line);
            if (m.matches()) add(result, verify(root, m.group(1), m.group(2), m.group(3), COMPILER));
        }
        return result;
    }

    private static void add(List<Location> list, Location location) {
        if (location != null) list.add(location);
    }

    private static Location verify(Path root, String raw, String number, String col, String kind) {
        try {
            int line = Integer.parseInt(number), column = Integer.parseInt(col);
            if (line < 1 || line > 100000 || column < 0 || column > 100000) return null;
            Path candidate = raw.startsWith("file:")
                    ? Path.of(URI.create(raw)) : root.resolve(raw);
            Path real = candidate.normalize().toRealPath();
            if (!real.startsWith(root) || !Files.isRegularFile(real) || Files.size(real) > MAX_LOG ||
                    !GOOD_FILE.matcher(real.getFileName().toString().toLowerCase(Locale.ROOT)).matches()) return null;
            try (var contents = Files.lines(real)) {
                if (contents.skip(line - 1L).findFirst().isEmpty()) return null;
            }
            return new Location(real.toString(), line, column, kind);
        } catch (IOException | IllegalArgumentException | UncheckedIOException | SecurityException ignored) {
            return null;
        }
    }
}
