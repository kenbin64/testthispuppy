package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceQualityTest {
    @Test
    void previewsThenAppliesOnlyJavaWhitespacePreservingCrLf(@TempDir Path dir) throws Exception {
        Path src = Files.createDirectory(dir.resolve("src"));
        Path file = src.resolve("Example.java");
        Path out = dir.resolve("report");
        String original = "class Example {  \r\n\tint answer() { return 42; }\t\r\n}\r\n";
        Files.writeString(file, original);
        assertTrue(SourceQuality.run(src, out, false).getFirst().passed());
        assertEquals(original, Files.readString(file));
        String report = Files.readString(out.resolve("source-quality.md"));
        assertTrue(report.contains("Example.java:1") && report.contains("TabIndent"), report);
        assertTrue(SourceQuality.run(src, out, true).getFirst().passed());
        assertEquals("class Example {\r\n    int answer() { return 42; }\r\n}\r\n", Files.readString(file));
        SourceQuality.run(src, out, true);
        assertTrue(Files.readString(out.resolve("source-quality.md")).contains("No eligible edits"));
    }

    @Test
    void preservesTextBlocksAndPythonIndentation(@TempDir Path dir) throws Exception {
        String java = "class Block {\n\tString text = \"\"\"\n\t  hello  \n\t  \"\"\";\n}\n";
        String python = "def f():\n\treturn 'hello'  \n";
        Path javaFile = Files.writeString(dir.resolve("Block.java"), java);
        Path pyFile = Files.writeString(dir.resolve("work.py"), python);
        assertTrue(SourceQuality.run(dir, dir.resolve("report"), true).getFirst().passed());
        assertEquals(java, Files.readString(javaFile));
        assertEquals(python, Files.readString(pyFile));
    }

    @Test
    void pmdFindsUnusedCodeAndDoesNotRewriteBrokenFiles(@TempDir Path dir) throws Exception {
        Path file = Files.writeString(dir.resolve("Example.java"),
                "class Example {\n\tvoid work() { try { int num = 1; } catch (RuntimeException unexpected) {} }\n}\n");
        Path out = dir.resolve("report");
        assertTrue(SourceQuality.run(dir, out, false).getFirst().passed());
        String report = Files.readString(out.resolve("source-quality.md"));
        assertTrue(report.contains("UnusedLocalVariable") && report.contains("EmptyCatchBlock"), report);
        String malformed = "class Example { \n\tint value = ;  \n}";
        Files.writeString(file, malformed);
        assertFalse(SourceQuality.run(dir, out, true).getFirst().passed());
        assertEquals(malformed, Files.readString(file));
        assertTrue(Files.readString(out.resolve("source-quality.md")).contains("**Syntax**"));
    }
}
