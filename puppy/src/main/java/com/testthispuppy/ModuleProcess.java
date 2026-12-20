package com.testthispuppy;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Launches reviewed local project tools without building a shell command from user input. */
final class ModuleProcess {
    static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    private static final long TIMEOUT_MINUTES = 5;
    private static final int LOG_TAIL_BYTES = 64 * 1024;

    private ModuleProcess() {
    }

    static Outcome run(Path root, Path out, String name, List<String> args) throws IOException, InterruptedException {
        return run(root, out, name, args, null);
    }

    static Outcome run(Path root, Path out, String name, List<String> args, Path prependPath)
            throws IOException, InterruptedException {
        Path log = out.resolve(name + ".log");
        long start = System.currentTimeMillis();
        ProcessBuilder builder = new ProcessBuilder(args).directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        if (prependPath != null) {
            var environment = builder.environment();
            String nativeKey = WINDOWS ? "Path" : "PATH";
            String previous = environment.getOrDefault(nativeKey, "");
            if (WINDOWS) environment.keySet().removeIf(k -> k.equalsIgnoreCase("PATH"));
            environment.put(nativeKey, prependPath + (previous.isEmpty() ? "" : java.io.File.pathSeparator + previous));
        }
        builder.environment().put("CI", "true");
        builder.environment().put("DOTNET_CLI_TELEMETRY_OPTOUT", "1");
        builder.environment().put("PYTHONIOENCODING", "utf-8");
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            return new Outcome(-1, log, "Could not start " + args.getFirst() + ": " + e.getMessage(), elapsed(start));
        }
        try {
            process.getOutputStream().close();
            if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                stop(process);
                return new Outcome(-1, log, "Timed out after " + TIMEOUT_MINUTES + " minutes.\n" + tail(log), elapsed(start));
            }
            return new Outcome(process.exitValue(), log, tail(log), elapsed(start));
        } catch (InterruptedException | IOException e) {
            stop(process);
            throw e;
        }
    }

    private static void stop(Process process) {
        process.descendants().toList().reversed().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static String tail(Path log) throws IOException {
        try (var file = new RandomAccessFile(log.toFile(), "r")) {
            long offset = Math.max(0, file.length() - LOG_TAIL_BYTES);
            file.seek(offset);
            byte[] bytes = new byte[(int) (file.length() - offset)];
            file.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static long elapsed(long start) {
        return System.currentTimeMillis() - start;
    }

    record Outcome(int exit, Path log, String output, long millis) {
        boolean ok() { return exit == 0; }

        boolean matches(String regex) { return Pattern.compile(regex).matcher(output).find(); }

        TestResult result(String kind, String name) {
            List<String> lines = output.lines().map(String::strip).filter(s -> !s.isBlank()).toList();
            int first = Math.max(0, lines.size() - 10);
            String excerpt = String.join(" | ", lines.subList(first, lines.size()));
            if (excerpt.length() > 2400) excerpt = excerpt.substring(excerpt.length() - 2400);
            return new TestResult(kind, name, ok(),
                    (ok() ? "Completed" : exit < 0 ? "Could not complete" : "Exit " + exit)
                            + (excerpt.isEmpty() ? "" : ": " + excerpt) + " (log: " + log.getFileName() + ")", millis);
        }

        TestResult skipped(String name, String reason) {
            return new TestResult("skip", name, true, reason + " (log: " + log.getFileName() + ")", millis);
        }
    }
}
