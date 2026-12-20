package com.testthispuppy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class NativeSourcePickerTest {
    @TempDir Path folder;

    @Test void initialFileOpensItsExistingParent() throws IOException {
        Path file = Files.writeString(folder.resolve("Example.java"), "class Example {}");
        assertEquals(folder.toAbsolutePath().normalize(), NativeSourcePicker.startingDirectory(file.toString()));
        assertEquals(folder.toAbsolutePath().normalize(), NativeSourcePicker.startingDirectory(folder.toString()));
    }

    @Test void cancellationAndUnicodePathsArePreserved() {
        assertTrue(NativeSourcePicker.normalizeSelection(null).isEmpty());
        Path file = folder.resolve("example spaced \u03bb.java").toAbsolutePath().normalize();
        assertEquals(file, NativeSourcePicker.normalizeSelection(file).orElseThrow());
    }

    @Test void folderNavigationDistinguishesCurrentFolderFromItsChildren() throws IOException {
        Path nested = Files.createDirectories(folder.resolve("one").resolve("two"));
        assertTrue(NativeSourcePicker.canEnter(folder.toFile(), nested.getParent().toFile()));
        assertTrue(NativeSourcePicker.canEnter(nested.getParent().toFile(), nested.toFile()));
        assertFalse(NativeSourcePicker.canEnter(nested.toFile(), nested.toFile()));
        assertFalse(NativeSourcePicker.canEnter(nested.toFile(), Files.writeString(nested.resolve("sample.java"), "class X {}").toFile()));
    }

    @Test void openingSelectedFoldersKeepsDrillingDownWithoutCommitting() throws Exception {
        Path second = Files.createDirectories(folder.resolve("first").resolve("second"));
        javax.swing.SwingUtilities.invokeAndWait(() -> {
            var picker = new javax.swing.JFileChooser(folder.toFile());
            picker.setFileSelectionMode(javax.swing.JFileChooser.DIRECTORIES_ONLY);
            picker.setSelectedFile(second.getParent().toFile());
            NativeSourcePicker.enterSelectedFolder(picker);
            assertEquals(second.getParent(), picker.getCurrentDirectory().toPath());
            picker.setSelectedFile(second.toFile());
            NativeSourcePicker.enterSelectedFolder(picker);
            assertEquals(second, picker.getCurrentDirectory().toPath());
        });
    }

    @Test void unknownPickerKindIsRejectedBeforeOpeningAnything() {
        assertThrows(IllegalArgumentException.class, () -> NativeSourcePicker.choose("wrong", folder.toString()));
    }
}

