package com.testthispuppy;

import java.awt.Desktop;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Opens only a checker-reported local source under the target the developer selected. */
final class WebSourceEditor {
    private WebSourceEditor() {}

    static Path resolve(Path target, String reported) throws IOException {
        if (target == null || reported == null || reported.isBlank() || reported.equals("Pasted snippet"))
            throw new IOException("There is no reported source file to open.");
        Path requested;
        try { requested = Path.of(reported); }
        catch (RuntimeException e) { throw new IOException("Invalid reported path.", e); }
        if (!requested.isAbsolute()) throw new IOException("No verified absolute source path was reported.");
        Path selected = target.toRealPath();
        Path real = requested.toRealPath();
        boolean allowed = Files.isDirectory(selected) ? real.startsWith(selected) : real.equals(selected);
        if (!allowed || !Files.isRegularFile(real)) throw new IOException("The reported file is unavailable or outside the selected target.");
        return real;
    }

    static List<String> editorArgs(Path editor, Path source, int line, int column) {
        String target = source.toString();
        if (line > 0) target += ":" + line + ":" + Math.max(1, column);
        return List.of(editor.toString(), "--reuse-window", "--goto", target);
    }

    static String open(Path target, String reported, int line, int column) throws IOException {
        Path source = resolve(target, reported);
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (windows) {
            List<Path> candidates = new ArrayList<>();
            for (String env : List.of("LOCALAPPDATA", "ProgramFiles", "ProgramFiles(x86)")) {
                String base = System.getenv(env);
                if (base == null || base.isBlank()) continue;
                candidates.add(env.equals("LOCALAPPDATA")
                        ? Path.of(base, "Programs", "Microsoft VS Code", "Code.exe")
                        : Path.of(base, "Microsoft VS Code", "Code.exe"));
            }
            for (Path editor : candidates) {
                if (Files.isRegularFile(editor)) {
                    new ProcessBuilder(editorArgs(editor, source, line, column))
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
                    return "Opened the reported source in VS Code" + (line > 0 ? " at line " + line : "") + ". Save your edit, then rerun.";
                }
            }
            String root = System.getenv("SystemRoot");
            if (root != null) {
                Path notepad = Path.of(root, "System32", "notepad.exe");
                if (Files.isRegularFile(notepad)) {
                    new ProcessBuilder(notepad.toString(), source.toString()).start();
                    return "Opened the reported file in Notepad. Navigate to the reported line manually, then save and rerun.";
                }
            }
        }
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.EDIT)) {
            Desktop.getDesktop().edit(source.toFile());
            return "Opened the reported file in the system editor. Navigate to the reported line manually, then save and rerun.";
        }
        throw new IOException("No supported desktop editor was found. Copy the reported source path into your editor manually.");
    }
}

