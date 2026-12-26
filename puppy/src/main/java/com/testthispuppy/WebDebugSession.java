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

/** Session for explicitly selected, trusted local code. Native adapters use one structured debugger protocol. */
final class WebDebugSession implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> TERMINAL = Set.of("finished", "stopped", "error");
    private ObjectNode current = blank("stopped", "No debugging session");
    private Process process;
    private BufferedWriter commands;
    private Thread collector;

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
        if (!Files.isDirectory(root) || !Files.isRegularFile(source) || !source.startsWith(root)) {
            throw new IOException("Select a saved source file inside the trusted project.");
        }
        if (line < 1 || line > 1_000_000 || !Set.of("script", "test").contains(mode)) {
            throw new IOException("Invalid breakpoint or debug mode.");
        }
        String resource, suffix, label;
        List<String> invocation;
        if (filename.endsWith(".js") || filename.endsWith(".mjs") || filename.endsWith(".cjs")) {
            resource = "node-debugger.cjs"; suffix = ".cjs"; label = "Node Inspector";
            invocation = List.of("node");
        } else if (filename.endsWith(".ts") || filename.endsWith(".mts") || filename.endsWith(".cts")) {
            if (!mode.equals("script")) throw new IOException("TypeScript debugging currently supports Node erasable-types script mode only.");
            resource = "node-debugger.cjs"; suffix = ".cjs"; label = "Node Inspector (erasable TypeScript)";
            invocation = List.of("node");
        } else if (filename.endsWith(".py")) {
            resource = "python-debugger.py"; suffix = ".py"; label = "Python bdb";
            invocation = List.of("python", "-I");
        } else if (filename.endsWith(".cs")) {
            if (!mode.equals("script")) throw new IOException("C# debugging currently supports an unambiguous prebuilt runnable Debug project, not native test runners.");
            resource = "dotnet-debugger.cjs"; suffix = ".cjs"; label = "Samsung NetCoreDbg";
            invocation = List.of("node");
        } else if (filename.endsWith(".java")) {
            if (!mode.equals("script")) throw new IOException("Java debugging currently supports a standalone source main only, not JUnit/Maven/Gradle test sessions.");
            resource = "JavaDebuggerAdapter.java"; suffix = ".java"; label = "Java JDI";
            String executable = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
            invocation = List.of(Path.of(System.getProperty("java.home"), "bin", executable).toString(), "--add-modules", "jdk.jdi");
        } else {
            throw new IOException("Runtime debugger is available for JavaScript, erasable TypeScript, Python, standalone Java and prebuilt C# Debug projects. Other languages require a compatible adapter.");
        }
        Path helper = Files.createTempFile("ttp-debugger-", suffix);
        try (InputStream bundled = WebDebugSession.class.getResourceAsStream("/debug/" + resource)) {
            if (bundled == null) throw new IOException(label + " debugger helper is not installed.");
            Files.copy(bundled, helper, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            var command = new java.util.ArrayList<>(invocation);
            command.addAll(List.of(helper.toString(), root.toString(), source.toString(), Integer.toString(line), mode));
            ProcessBuilder builder = new ProcessBuilder(command);
            // The C# controller uses absolute paths and must not lock the project before validation.
            // NetCoreDbg and its actual debuggee still receive the selected project as their cwd.
            builder.directory(filename.endsWith(".cs") ? helper.getParent().toFile() : root.toFile());
            for (String key : List.of("NODE_OPTIONS","NODE_PATH","PYTHONPATH","PYTHONHOME","JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH")) builder.environment().remove(key);
            builder.redirectErrorStream(true);
            process = builder.start();
        } catch (IOException ex) {
            Files.deleteIfExists(helper);
            throw ex;
        }
        Process running = process;
        commands = new BufferedWriter(new OutputStreamWriter(running.getOutputStream(), StandardCharsets.UTF_8));
        current = blank("starting", "Connecting to " + label);
        current.put("source", source.toString());
        current.put("line", line);
        Thread reader = new Thread(() -> collect(running, helper), "ttp-runtime-debugger");
        collector = reader;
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
        Thread reader;
        List<ProcessHandle> descendants;
        synchronized (this) {
            active = process;
            if (active == null) return;
            reader = collector;
            descendants = active.descendants().toList();
            if (active.isAlive()) {
                try {
                    commands.write("stop"); commands.newLine(); commands.flush();
                } catch (IOException ignored) { }
                if (!TERMINAL.contains(current.path("status").asText())) {
                    current.put("status", "stopped");
                    current.put("message", "Stopped by developer");
                    current.putArray("variables");
                }
            }
            // Release the controller's input pipe even if it reached a terminal state itself.
            try { commands.close(); } catch (IOException ignored) { }
        }
        try {
            if (!active.waitFor(1, TimeUnit.SECONDS)) {
                active.destroyForcibly();
                active.waitFor(3, TimeUnit.SECONDS);
            }
            for (ProcessHandle descendant : descendants.reversed()) {
                if (descendant.isAlive()) descendant.destroyForcibly();
                try { descendant.onExit().get(3, TimeUnit.SECONDS); }
                catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException ignored) { }
            }
            // The collector owns the output pipe and temporary helper. Join it outside the state lock.
            if (reader != null) reader.join(3000);
        } catch (InterruptedException e) {
            active.destroyForcibly();
            descendants.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
            Thread.currentThread().interrupt();
        }
    }
}
