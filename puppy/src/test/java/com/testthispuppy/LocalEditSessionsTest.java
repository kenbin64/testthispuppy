package com.testthispuppy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LocalEditSessionsTest {
    @TempDir Path folder;

    @Test
    void opensAndExplicitlySavesBomAndCrLfWithVersionAndCoordinates() throws Exception {
        Path file = Files.writeString(folder.resolve("Sample.java"), "\ufeffclass Sample {\r\n    int n;\r\n}\r\n");
        var store = new LocalEditSessions();
        var open = store.open(file, folder, 2, 5);
        assertEquals("class Sample {\n    int n;\n}\n", open.content());
        assertEquals(2, open.line());
        assertEquals(5, open.column());
        assertEquals(folder.toRealPath(), store.target(open.id()).root());
        assertEquals("\ufeffclass Sample {\r\n    int n;\r\n}\r\n", Files.readString(file));
        var saved = store.save(open.id(), open.version(), "class Sample {\n    int n = 7;\n}\n");
        assertEquals("\ufeffclass Sample {\r\n    int n = 7;\r\n}\r\n", Files.readString(file));
        assertNotEquals(saved.version(), open.version());
        assertThrows(IOException.class, () -> store.save(open.id(), open.version(), "never"));
        assertEquals("class Sample {\n    int n = 7;\n}\n", saved.content());
    }

    @Test
    void refusesStaleExternalEditAndRejectsPathsOutsideBothKindsOfScope() throws Exception {
        Path project = Files.createDirectory(folder.resolve("project"));
        Path other = Files.writeString(folder.resolve("Other.java"), "other");
        Path file = Files.writeString(project.resolve("Sample.java"), "initial");
        Path sibling = Files.writeString(project.resolve("Sibling.java"), "sibling");
        var store = new LocalEditSessions();
        var open = store.open(file, project, 0, 0);
        assertThrows(IOException.class, () -> store.open(other, project, 0, 0));
        assertThrows(IOException.class, () -> store.open(sibling, file, 0, 0));
        Files.writeString(file, "external");
        assertThrows(IOException.class, () -> store.target(open.id()));
        assertThrows(IOException.class, () -> store.save(open.id(), open.version(), "never"));
        assertEquals("external", Files.readString(file));
        assertEquals("other", Files.readString(other));
    }

    @Test
    void rejectsBinaryAndMixedLineEndingRewrites() throws Exception {
        var store = new LocalEditSessions();
        Path binary = Files.write(folder.resolve("bad.js"), new byte[]{(byte) 0xff, 0});
        assertThrows(IOException.class, () -> store.open(binary, null, 0, 0));
        Path valid = Files.writeString(folder.resolve("valid.js"), "a\r\nb\n");
        var open = store.open(valid, null, 0, 0);
        assertThrows(IOException.class, () -> store.save(open.id(), open.version(), "c\nb\n"));
        assertEquals("a\r\nb\n", Files.readString(valid));
        Path limit = Files.writeString(folder.resolve("too-large.ts"), "a".repeat(262145));
        assertThrows(IOException.class, () -> store.open(limit, null, 0, 0));
    }
}

