package com.testthispuppy;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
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
        Files.createFile(log); // never overwrite evidence from an earlier process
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
            return new Outcome(-1, log, "Could not start " + args.getFirst() + ": " + e.getMessage(), elapsed(start), ExecutionEvidence.ExecutionStatus.FAILED_TO_START, digest(log));
        }
        try {
            process.getOutputStream().close();
            if (!process.waitFor(TIMEOUT_MINUTES, TimeUnit.MINUTES)) {
                stop(process);
                return new Outcome(-1, log, "Timed out after " + TIMEOUT_MINUTES + " minutes.\n" + tail(log), elapsed(start), ExecutionEvidence.ExecutionStatus.TIMED_OUT, digest(log));
            }
            return new Outcome(process.exitValue(), log, tail(log), elapsed(start), ExecutionEvidence.ExecutionStatus.COMPLETED, digest(log));
        } catch (InterruptedException | IOException e) {
            stop(process);
            throw e;
        }
    }

    static void stop(Process process) {
        var descendants = process.descendants().toList().reversed();
        descendants.forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        // Windows retains the child's working directory until its exit is observed.
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        try {
            process.waitFor(2, TimeUnit.SECONDS);
            for (var child : descendants) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                try { child.onExit().get(remaining, TimeUnit.NANOSECONDS); }
                catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException unavailable) { break; }
            }
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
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

    static String digest(Path path) throws IOException {
        try (var stream = Files.newInputStream(path)) {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            for (int read; (read = stream.read(buffer)) != -1;) md.update(buffer, 0, read);
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    record Outcome(int exit, Path log, String output, long millis,
                   ExecutionEvidence.ExecutionStatus lifecycle, String logSha256) {
        Outcome(int exit, Path log, String output, long millis) {
            this(exit, log, output, millis, exit < 0 ? ExecutionEvidence.ExecutionStatus.FAILED_TO_START
                    : ExecutionEvidence.ExecutionStatus.COMPLETED, null);
        }
        TestResult nativeResult(String runner, String name, TestCounts counts, String reason, boolean noTestsExit) {
            var evidence = ExecutionEvidence.nativeOutcome(this, runner, counts, reason);
            if (counts != null && (counts.hasFailures() || (counts.cancelled() != null && counts.cancelled() > 0))) return new TestResult("unit", name, false, excerpt(), millis, evidence);
            if (lifecycle != ExecutionEvidence.ExecutionStatus.COMPLETED)
                return new TestResult("skip", name, true, excerpt(), millis, evidence);
            if (!ok() && !noTestsExit) return new TestResult("unit", name, false, excerpt(), millis, evidence);
            if (evidence.verificationStatus() == ExecutionEvidence.VerificationStatus.VERIFIED)
                return new TestResult("unit", name, true, excerpt(), millis, evidence);
            return new TestResult(evidence.confirmedTestsExecuted() ? "unit" : "skip", name, true, reason + " (log: " + log.getFileName() + ")", millis, evidence);
        }

        boolean ok() { return exit == 0; }

        boolean matches(String regex) { return Pattern.compile(regex).matcher(output).find(); }

        private String excerpt() {
            List<String> lines = output.lines().map(String::strip).filter(s -> !s.isBlank()).toList();
            int first = Math.max(0, lines.size() - 10);
            String excerpt = String.join(" | ", lines.subList(first, lines.size()));
            if (excerpt.length() > 2400) excerpt = excerpt.substring(excerpt.length() - 2400);
            return (ok() ? "Completed" : exit < 0 ? "Could not complete" : "Exit " + exit)
                    + (excerpt.isEmpty() ? "" : ": " + excerpt) + " (log: " + log.getFileName() + ")";
        }

        TestResult result(String kind, String name) {
            if (kind.equals("unit")) return nativeResult("unknown", name, null, "No supported test evidence.", false);
            var evidence = new ExecutionEvidence(lifecycle, !ok() ? ExecutionEvidence.VerificationStatus.UNVERIFIED
                    : ExecutionEvidence.VerificationStatus.VERIFIED, kind, TestCounts.unknown(), false, excerpt(),
                    log.toAbsolutePath().toString(), logSha256, exit < 0 ? null : exit);
            return new TestResult(lifecycle != ExecutionEvidence.ExecutionStatus.COMPLETED ? "skip" : kind, name,
                    lifecycle != ExecutionEvidence.ExecutionStatus.COMPLETED || ok(), excerpt(), millis, evidence);
        }

        TestResult skipped(String name, String reason) {
            return new TestResult("skip", name, true, reason + " (log: " + log.getFileName() + ")", millis);
        }
    }
}
