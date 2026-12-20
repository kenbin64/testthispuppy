package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Session for an explicitly selected, trusted local Node.js project. Never executes shell commands. */
final class WebDebugSession implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> TERMINAL = Set.of("finished", "stopped", "error");
    private ObjectNode current = blank("stopped", "No debugging session");
    private Process process;
    private BufferedWriter commands;

    private static ObjectNode blank(String status, String message) {
        ObjectNode state = JSON.createObjectNode();
        state.put("status", status);
        state.put("message", message);
        state.put("source", "");
        state.put("line", 0);
        state.put("column", 0);
        state.put("output", "");
        state.putArray("variables");
        return state;
    }

    synchronized ObjectNode state() { return current.deepCopy(); }

    synchronized ObjectNode start(Path root, Path source, int line, String mode) throws IOException {
        if (process != null && process.isAlive()) throw new IOException("Stop the current debugging session first.");
        root = root.toRealPath();
        source = source.toRealPath();
        String filename = source.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!Files.isDirectory(root) || !Files.isRegularFile(source) || !source.startsWith(root)
                || !(filename.endsWith(".js") || filename.endsWith(".mjs") || filename.endsWith(".cjs"))) {
            throw new IOException("Select a JavaScript file inside the trusted project.");
        }
        if (line < 1 || line > 1_000_000 || !Set.of("script", "test").contains(mode)) {
            throw new IOException("Invalid breakpoint or debug mode.");
        }
        Path helper = Files.createTempFile("ttp-node-debugger-", ".cjs");
        try (InputStream bundled = WebDebugSession.class.getResourceAsStream("/debug/node-debugger.cjs")) {
            if (bundled == null) throw new IOException("Node debugger helper is not installed.");
            Files.copy(bundled, helper, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            ProcessBuilder builder = new ProcessBuilder(List.of("node", helper.toString(), root.toString(),
                    source.toString(), Integer.toString(line), mode));
            builder.directory(root.toFile());
            builder.environment().remove("NODE_OPTIONS");
            builder.environment().remove("NODE_PATH");
            builder.redirectErrorStream(true);
            process = builder.start();
        } catch (IOException ex) {
            Files.deleteIfExists(helper);
            throw ex;
        }
        Process running = process;
        commands = new BufferedWriter(new OutputStreamWriter(running.getOutputStream(), StandardCharsets.UTF_8));
        current = blank("starting", "Connecting to Node Inspector");
        current.put("source", source.toString());
        current.put("line", line);
        Thread reader = new Thread(() -> collect(running, helper), "ttp-node-debugger");
        reader.setDaemon(true);
        reader.start();
        return state();
    }

    private void collect(Process running, Path helper) {
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(running.getInputStream(), StandardCharsets.UTF_8))) {
            String row;
            while ((row = lines.readLine()) != null) {
                ObjectNode next;
                try {
                    if (!(JSON.readTree(row) instanceof ObjectNode object) || !object.has("status")) continue;
                    next = object;
                } catch (IOException ignored) { continue; }
                synchronized (this) {
                    if (process == running && !TERMINAL.contains(current.path("status").asText())) current = next;
                }
            }
        } catch (IOException ignored) {
            // The controller can be closed while a process is stopping.
        } finally {
            synchronized (this) {
                if (process == running && !TERMINAL.contains(current.path("status").asText())) {
                    current.put("status", "error");
                    current.put("message", "Debugger process disconnected unexpectedly.");
                }
            }
            try { Files.deleteIfExists(helper); } catch (IOException ignored) { }
        }
    }

    ObjectNode control(String action) throws IOException {
        if ("stop".equals(action)) { close(); return state(); }
        synchronized (this) {
            if (!Set.of("resume","stepOver","stepInto").contains(action)) throw new IOException("Unknown debugger action.");
            if (process == null || !process.isAlive() || !"paused".equals(current.path("status").asText())) {
                throw new IOException("The debugger is not paused.");
            }
            commands.write(action);
            commands.newLine();
            commands.flush();
            return state();
        }
    }

    @Override public void close() {
        Process active;
        List<ProcessHandle> descendants;
        synchronized (this) {
            active = process;
            if (active == null || !active.isAlive()) return;
            descendants = active.descendants().toList();
            try {
                commands.write("stop"); commands.newLine(); commands.flush();
            } catch (IOException ignored) { }
            current.put("status", "stopped");
            current.put("message", "Stopped by developer");
            current.putArray("variables");
        }
        try {
            if (!active.waitFor(1, TimeUnit.SECONDS)) active.destroyForcibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            active.destroyForcibly();
        } finally {
            descendants.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        }
    }
}
