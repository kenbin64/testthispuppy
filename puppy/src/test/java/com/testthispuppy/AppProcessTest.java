package com.testthispuppy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class AppProcessTest {
    @Test
    void interruptionWhileWaitingForStartupStopsOwnedChild(@TempDir Path folder) throws Exception {
        Path child = folder.resolve("Sleeper.java");
        Path pidFile = folder.resolve("pid.txt");
        Files.writeString(child, "public class Sleeper { public static void main(String[] a) throws Exception { "
                + "java.nio.file.Files.writeString(java.nio.file.Path.of(a[0]), Long.toString(ProcessHandle.current().pid())); "
                + "Thread.sleep(60000); } }");
        Path java = Path.of(System.getProperty("java.home"), "bin",
                ModuleProcess.WINDOWS ? "java.exe" : "java");
        var problem = new AtomicReference<Throwable>();
        Thread waiting = new Thread(() -> {
            try (var app = AppProcess.start(List.of(java.toString(), child.toString(), pidFile.toString()),
                    folder, folder.resolve("app.log"), "http://127.0.0.1:1")) {
                problem.set(new AssertionError("Unexpected startup"));
            } catch (Throwable failure) { problem.set(failure); }
        });
        waiting.start();
        ProcessHandle owned = null;
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            while (System.nanoTime() < deadline && (!Files.isRegularFile(pidFile) || Files.size(pidFile) == 0)) {
                Thread.sleep(100);
            }
            assertTrue(Files.isRegularFile(pidFile), "Child did not start");
            owned = ProcessHandle.of(Long.parseLong(Files.readString(pidFile))).orElseThrow();
            assertTrue(owned.isAlive());
            waiting.interrupt();
            waiting.join(15000);
            assertFalse(waiting.isAlive());
            assertInstanceOf(InterruptedException.class, problem.get());
            owned.onExit().get(5, TimeUnit.SECONDS);
            assertFalse(owned.isAlive());
        } finally {
            waiting.interrupt();
            if (owned != null && owned.isAlive()) owned.destroyForcibly();
            waiting.join(1000);
        }
    }
}
