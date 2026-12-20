package com.testthispuppy;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Bounded local source editor. A save requires both a matching session version and an exact disk snapshot. */
final class LocalEditSessions {
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_SESSIONS = 24;
    private static final byte[] BOM = {(byte) 0xef, (byte) 0xbb, (byte) 0xbf};
    private static final Pattern BREAK = Pattern.compile("\r\n|\n|\r");
    private static final Set<String> SOURCE_TYPES = Set.of("java", "kt", "kts", "groovy", "scala", "cs", "fs", "vb",
            "js", "mjs", "cjs", "ts", "tsx", "jsx", "py", "rb", "php", "go", "rs", "c", "h", "cpp", "hpp",
            "swift", "sql", "html", "htm", "css", "scss", "sass", "less", "vue", "svelte", "json", "jsonc",
            "xml", "yaml", "yml", "toml", "md", "txt", "gradle", "csproj", "sh", "ps1");
    record Selection(Path path, Path root) {}
    record View(String id, String path, String root, String content, String version, int line, int column, String message) {}
    private record Snapshot(byte[] bytes, Object identity, String content, String newline, boolean mixed, boolean bom) {}
    private record Edit(Selection selection, Snapshot snapshot, String version, int line, int column) {}
    private final LinkedHashMap<String, Edit> sessions = new LinkedHashMap<>(16, .75f, true);

    synchronized View open(Path path, Path scope, int line, int column) throws IOException {
        Selection selection = verifyScope(path, scope);
        Snapshot saved = read(selection);
        String id = UUID.randomUUID().toString();
        int displayedLine = line > 0 ? Math.min(line, 1 + (int) saved.content().chars().filter(ch -> ch == '\n').count()) : 1;
        int displayedColumn = Math.max(1, column);
        var edit = new Edit(selection, saved, UUID.randomUUID().toString(), displayedLine, displayedColumn);
        sessions.put(id, edit);
        if (sessions.size() > MAX_SESSIONS) sessions.pollFirstEntry();
        return view(id, edit, "Opened the local file. Nothing has been saved.");
    }

    synchronized Selection target(String id) throws IOException {
        Edit edit = require(id);
        matching(edit);
        return edit.selection();
    }

    synchronized View save(String id, String version, String content) throws IOException {
        Edit edit = require(id);
        if (!edit.version().equals(version)) throw stale();
        matching(edit);
        Snapshot previous = edit.snapshot();
        String normalized = normalize(content);
        if (previous.content().equals(normalized)) return view(id, edit, "No changes to save.");
        if (previous.mixed()) throw new IOException("This file has mixed line endings. Save it in an external editor to preserve them.");
        String restored = normalized.replace("\n", previous.newline());
        var buffer = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(restored));
        int prefix = previous.bom() ? BOM.length : 0;
        if (buffer.remaining() + prefix > MAX_BYTES) throw new IOException("Source files are limited to 256 KiB.");
        byte[] bytes = new byte[buffer.remaining() + prefix];
        if (prefix > 0) System.arraycopy(BOM, 0, bytes, 0, prefix);
        buffer.get(bytes, prefix, buffer.remaining());

        Path file = edit.selection().path();
        Path temp = Files.createTempFile(file.getParent(), ".puppy-editor-", ".tmp");
        try {
            Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES,
                    LinkOption.NOFOLLOW_LINKS);
            if (!Files.isRegularFile(temp, LinkOption.NOFOLLOW_LINKS)) throw stale();
            Files.write(temp, bytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING,
                    LinkOption.NOFOLLOW_LINKS);
            matching(edit);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
        Snapshot actual = read(edit.selection());
        if (!Arrays.equals(bytes, actual.bytes())) throw stale();
        var saved = new Edit(edit.selection(), actual, UUID.randomUUID().toString(), edit.line(), edit.column());
        sessions.put(id, saved);
        return view(id, saved, "Saved the local file. Rerun the checks to verify the change.");
    }

    private static Selection verifyScope(Path path, Path scope) throws IOException {
        if (path == null || !path.isAbsolute() || scope != null && !scope.isAbsolute()) {
            throw new IOException("Choose an absolute local file path and, if provided, an absolute project folder.");
        }
        if (networkRoot(path) || scope != null && networkRoot(scope)) {
            throw new IOException("Network-share paths are not supported by the local source editor.");
        }
        Path given = path.normalize();
        Path selected = (scope == null ? given : scope.normalize()).toRealPath();
        Path actual = given.toRealPath();
        if (!given.equals(actual) || Files.isSymbolicLink(given)
                || scope != null && (!scope.normalize().equals(selected) || Files.isSymbolicLink(scope.normalize()))) {
            throw new IOException("Source paths redirected by links cannot be edited here.");
        }
        boolean folder = Files.isDirectory(selected, LinkOption.NOFOLLOW_LINKS);
        Path root = folder ? selected : selected.getParent();
        if (root == null || (folder ? !actual.startsWith(root) : !actual.equals(selected))
                || !Files.isRegularFile(actual, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Choose a regular source file inside the selected target.");
        }
        for (Path element = actual; element != null && element.startsWith(root); element = element.getParent()) {
            if (Files.isSymbolicLink(element)) throw new IOException("Source paths redirected by links cannot be edited here.");
        }
        String name = actual.getFileName().toString().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        if (dot < 0 || !SOURCE_TYPES.contains(name.substring(dot + 1))) {
            throw new IOException("Choose a supported text source file.");
        }
        return new Selection(actual, root);
    }

    private static boolean networkRoot(Path path) {
        return path.getRoot() != null && path.getRoot().toString().startsWith("\\\\");
    }

    private static Snapshot read(Selection selection) throws IOException {
        Path file = selection.path();
        if (!verifyScope(file, selection.root()).equals(selection)) throw stale();
        BasicFileAttributes before = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (before.size() > MAX_BYTES) throw new IOException("Source files are limited to 256 KiB.");
        byte[] bytes;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        BasicFileAttributes after = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (bytes.length > MAX_BYTES) throw new IOException("Source files are limited to 256 KiB.");
        if (!verifyScope(file, selection.root()).equals(selection) || !Objects.equals(before.fileKey(), after.fileKey())
                || before.size() != bytes.length || after.size() != bytes.length
                || !before.lastModifiedTime().equals(after.lastModifiedTime())) throw stale();
        boolean bom = bytes.length >= BOM.length && Arrays.equals(bytes, 0, BOM.length, BOM, 0, BOM.length);
        int offset = bom ? BOM.length : 0;
        String text = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
        var matcher = BREAK.matcher(text);
        String newline = matcher.find() ? matcher.group() : "\n";
        boolean mixed = false;
        while (matcher.find()) if (!newline.equals(matcher.group())) mixed = true;
        return new Snapshot(bytes, after.fileKey(), normalize(text), newline, mixed, bom);
    }

    private static String normalize(String text) throws IOException {
        if (text == null || text.length() > MAX_BYTES) throw new IOException("Source files are limited to 256 KiB.");
        if (text.chars().anyMatch(ch -> ch < 32 && ch != '\t' && ch != '\n' && ch != '\r' && ch != '\f')) {
            throw new IOException("Binary data or unsupported control characters cannot be opened as source.");
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private Edit require(String id) throws IOException {
        Edit edit = sessions.get(id);
        if (edit == null) throw new IOException("This editor session has expired. Open the source file again.");
        return edit;
    }

    private static void matching(Edit edit) throws IOException {
        Snapshot actual = read(edit.selection());
        Snapshot expected = edit.snapshot();
        if (!Objects.equals(actual.identity(), expected.identity()) || !Arrays.equals(actual.bytes(), expected.bytes())) throw stale();
    }

    private static IOException stale() {
        return new IOException("The source changed or the editor version is stale. Reopen the file before saving or debugging.");
    }

    private static View view(String id, Edit edit, String message) {
        return new View(id, edit.selection().path().toString(), edit.selection().root().toString(), edit.snapshot().content(),
                edit.version(), edit.line(), edit.column(), message);
    }
}

