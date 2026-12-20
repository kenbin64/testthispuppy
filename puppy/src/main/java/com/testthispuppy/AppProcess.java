package com.testthispuppy;

import java.io.IOException;
import java.nio.file.Files;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * Starts the application under test as its own process, waits until it answers HTTP, and stops it at the end.
 * Used in internal mode, so the app can be pointed at the throwaway database.
 */
public final class AppProcess implements AutoCloseable {
    private final Process process;
    private final Thread logWriter;

    private AppProcess(Process process, Thread logWriter) {
        this.process = process;
        this.logWriter = logWriter;
    }

    /** Starts the command and waits up to two minutes for any HTTP answer at baseUrl. */
    public static AppProcess start(List<String> command, Path workingFolder, Path logFile, String baseUrl) throws Exception {
        // Keep ownership of the log file in this JVM. A redirected Windows file
        // handle can remain locked briefly even after the child has terminated.
        var logOutput = Files.newOutputStream(logFile);
        Process process;
        try {
            process = new ProcessBuilder(command).directory(workingFolder.toFile())
                    .redirectErrorStream(true).start();
        } catch (IOException | RuntimeException failure) {
            try { logOutput.close(); } catch (IOException closeFailure) { failure.addSuppressed(closeFailure); }
            throw failure;
        }
        var logWriter = Thread.ofPlatform().daemon(true).name("puppy-app-log").start(() -> {
            try (var output = logOutput; var input = process.getInputStream()) {
                input.transferTo(output);
            } catch (IOException failure) {
                // Forced process termination can close its output pipe.
                if (process.isAlive()) System.err.println("Application log could not be read: " + failure);
            }
        });
        AppProcess app = new AppProcess(process, logWriter);
        boolean started = false;
        try {
            long deadline = System.currentTimeMillis() + 120_000;
            boolean answering = false;
            try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()) {
                while (!answering && process.isAlive() && System.currentTimeMillis() < deadline) {
                    try {
                        client.send(HttpRequest.newBuilder(URI.create(baseUrl)).timeout(Duration.ofSeconds(2)).build(),
                                HttpResponse.BodyHandlers.discarding());
                        answering = true;
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw interrupted;
                    } catch (java.io.IOException notYet) {
                        Thread.sleep(500);
                    }
                }
            }
            if (!answering) throw new IllegalStateException("The app did not start answering at " + baseUrl + "; see " + logFile);
            started = true;
            return app;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        } finally {
            if (!started) app.close();
        }
    }

    @Override
    public void close() {
        // Cleanup must finish even if the calling thread was interrupted.
        // Restore its interrupt flag only after waiting for the owned process.
        boolean interrupted = Thread.interrupted();
        var descendants = process.descendants().toList().reversed();
        try {
            descendants.forEach(ProcessHandle::destroy);
            process.destroy();
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (!interrupted && process.isAlive() && System.nanoTime() < deadline) {
                try {
                    process.waitFor(Math.max(1, deadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            descendants.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
            if (process.isAlive()) process.destroyForcibly();
            long forcedDeadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (process.isAlive() && System.nanoTime() < forcedDeadline) {
                try {
                    process.waitFor(Math.max(1, forcedDeadline - System.nanoTime()), java.util.concurrent.TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (process.isAlive()) throw new IllegalStateException("Owned application process did not terminate");
            long logDeadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (logWriter.isAlive() && System.nanoTime() < logDeadline) {
                try {
                    logWriter.join(Math.max(1, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(logDeadline - System.nanoTime())));
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
            if (logWriter.isAlive()) throw new IllegalStateException("Owned application log did not close");
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
