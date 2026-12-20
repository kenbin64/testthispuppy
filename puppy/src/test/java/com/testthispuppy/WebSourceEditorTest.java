package com.testthispuppy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class WebSourceEditorTest {
    @TempDir Path folder;
    @Test void opensOnlySourceWithinSelectedTargetAndPreservesExactArguments() throws IOException {
        Path root = Files.createDirectory(folder.resolve("project"));
        Path file = Files.writeString(root.resolve("Code With Spaces.java"), "class Example {}");
        Path outside = Files.writeString(folder.resolve("Other.java"), "class Other {}");
        assertEquals(file.toRealPath(), WebSourceEditor.resolve(root, file.toString()));
        assertEquals(file.toRealPath(), WebSourceEditor.resolve(file, file.toString()));
        assertThrows(IOException.class, () -> WebSourceEditor.resolve(root, outside.toString()));
        assertThrows(IOException.class, () -> WebSourceEditor.resolve(file, outside.toString()));
        assertThrows(IOException.class, () -> WebSourceEditor.resolve(root, "Code With Spaces.java"));
        var args = WebSourceEditor.editorArgs(Path.of("editor"), file, 8, 10);
        assertEquals(file + ":8:10", args.get(3));
        assertEquals("--goto", args.get(2));
    }
}

