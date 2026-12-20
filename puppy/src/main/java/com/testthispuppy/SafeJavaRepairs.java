package com.testthispuppy;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import java.util.List;
import java.util.regex.Pattern;

/** Narrow deterministic Java repair proposals. No source write and no guessed token. */
final class SafeJavaRepairs {
    record Proposal(int line, String rule, String detail, String replacement) {}
    private static final Pattern IMPORT = Pattern.compile(
            "^\\s*import\\s+([A-Za-z_$][\\w$]*(?:\\.[A-Za-z_$][\\w$]*)+)\\s*;\\s*$");
    private static final Pattern CLOSING = Pattern.compile("^\\s*}[;,]?\\s*$");
    private static final Pattern LOCAL = Pattern.compile(
            "(?:boolean|byte|short|char|int|long|float|double|String|var)[ \\t]+"
            + "([\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*)"
            + "(?:[ \\t]*=[ \\t]*.+)?[ \\t]*;");
    private SafeJavaRepairs() {}

    static List<Proposal> propose(String original) {
        if (original == null || original.contains("\"\"\"") || original.contains("\\" + "u") || original.startsWith("\ufeff"))
            return List.of();
        var semicolon = missingSemicolon(original);
        if (semicolon != null) return List.of(semicolon);
        String[] lines = original.split("\\r\\n|\\r|\\n", -1);
        List<Proposal> changes = new ArrayList<>();
        // Explicit single-type imports only. The imported simple name must be absent everywhere else,
        // including comments and strings, so Javadoc references and ambiguous uses are not removed.
        boolean blockComment = false;
        var braces = new ArrayDeque<Integer>();
        int parentheses = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int indent = indentation(line);
            boolean normalAtStart = !blockComment;
            int parenthesesAtStart = parentheses;
            var imp = IMPORT.matcher(line);
            if (normalAtStart && braces.isEmpty() && imp.matches()) {
                String qualified = imp.group(1);
                String simple = qualified.substring(qualified.lastIndexOf('.') + 1);
                if (absentElsewhere(lines, i, simple)) changes.add(new Proposal(i + 1, "VerifiedUnusedImport",
                        "An explicit imported name is absent elsewhere; flag it and retain the declaration as a comment.",
                        flag(line, "unused import")));
            }
            char quote = 0;
            boolean escape = false;
            for (int j = 0; j < line.length(); j++) {
                char c = line.charAt(j);
                char n = j + 1 < line.length() ? line.charAt(j + 1) : 0;
                if (blockComment) {
                    if (c == '*' && n == '/') { blockComment = false; j++; }
                    continue;
                }
                if (quote != 0) {
                    if (escape) escape = false;
                    else if (c == '\\') escape = true;
                    else if (c == quote) quote = 0;
                    continue;
                }
                if (c == '/' && n == '/') break;
                if (c == '/' && n == '*') { blockComment = true; j++; continue; }
                if (c == '"' || c == '\'') { quote = c; continue; }
                if (c == '(') parentheses++;
                if (c == ')') parentheses--;
                if (parentheses < 0) return List.of();
                if (c == '{') {
                    // A continued method declaration, condition, try resource list or call can put
                    // the opening brace on a deeply indented continuation line. That indentation
                    // is not the block's alignment. Leave ambiguous blocks untouched.
                    int parent = braces.isEmpty() ? -1 : braces.peek();
                    boolean certain = parenthesesAtStart == 0 && parentheses == 0
                            && (parent < 0 ? indent == 0 : indent <= parent + 4);
                    braces.push(certain ? indent : -1);
                }
                if (c == '}') {
                    if (braces.isEmpty()) return List.of();
                    int depth = braces.size();
                    int expected = braces.pop();
                    if (expected >= 0 && normalAtStart && CLOSING.matcher(line).matches()) {
                        String token = line.strip();
                        if (depth == 1 && token.equals("};")) {
                            changes.add(new Proposal(i + 1, "RedundantTopLevelSemicolon",
                                    "A redundant empty top-level declaration follows the closing type brace.",
                                    " ".repeat(expected) + "}"));
                        } else if (indent != expected) {
                            changes.add(new Proposal(i + 1, "ClosingBraceIndent",
                                    "Align the closing brace's indentation with its matching opening brace.",
                                    " ".repeat(expected) + token));
                        }
                    }
                }
            }
            if (quote != 0) return List.of(); // ambiguous or invalid string/character literal
        }
        if (!braces.isEmpty() || parentheses != 0 || blockComment) return List.of();
        if (changes.isEmpty() && java.util.Arrays.stream(lines).noneMatch(line -> LOCAL.matcher(line.strip()).matches()))
            return List.of();
        // Inspect the original parse tree first. Only syntax is parsed; target code is not loaded.
        if (!parse(original, (unit, positions) -> findUnusedLocals(original, lines, unit, positions, changes)))
            return List.of();
        if (changes.isEmpty()) return List.of();
        changes.sort(Comparator.comparingInt(Proposal::line));
        String[] revised = lines.clone();
        for (Proposal p : changes) revised[p.line() - 1] = p.replacement();
        return parse(String.join("\n", revised), null) ? List.copyOf(changes) : List.of();
    }

    private static void findUnusedLocals(String original, String[] lines, CompilationUnitTree unit,
                                         SourcePositions positions, List<Proposal> changes) {
        new TreePathScanner<Void, Void>() {
            @Override public Void visitVariable(VariableTree declaration, Void ignored) {
                if (getCurrentPath().getParentPath().getLeaf() instanceof BlockTree
                        && declaration.getModifiers().getFlags().isEmpty()
                        && declaration.getModifiers().getAnnotations().isEmpty()) {
                    long start = positions.getStartPosition(unit, declaration);
                    long end = positions.getEndPosition(unit, declaration);
                    if (start >= 0 && end > start && end <= original.length()
                            && unit.getLineMap().getLineNumber(start) == unit.getLineMap().getLineNumber(end - 1)) {
                        int index = Math.toIntExact(unit.getLineMap().getLineNumber(start)) - 1;
                        String statement = original.substring((int) start, (int) end);
                        var match = LOCAL.matcher(statement);
                        if (statement.equals(lines[index].strip()) && !statement.contains("/*")
                                && !statement.contains("//") && match.matches()
                                && match.group(1).contentEquals(declaration.getName())
                                && safeValue(statement.substring(0, match.start(1)).strip(), declaration.getInitializer())
                                && absentElsewhere(lines, index, match.group(1))) {
                            changes.add(new Proposal(index + 1, "VerifiedUnusedLocal",
                                    "A standalone local has no reference elsewhere and no side-effecting initializer; retain it as a flagged comment.",
                                    flag(lines[index], "unused local")));
                        }
                    }
                }
                return super.visitVariable(declaration, ignored);
            }
        }.scan(unit, null);
    }

    private static boolean safeValue(String type, Tree value) {
        if (value == null) return !type.equals("var");
        return switch (type) {
            case "boolean" -> value.getKind() == Tree.Kind.BOOLEAN_LITERAL;
            case "char" -> value.getKind() == Tree.Kind.CHAR_LITERAL;
            case "int" -> value.getKind() == Tree.Kind.INT_LITERAL;
            case "long" -> Set.of(Tree.Kind.LONG_LITERAL, Tree.Kind.INT_LITERAL).contains(value.getKind());
            case "float" -> Set.of(Tree.Kind.FLOAT_LITERAL, Tree.Kind.LONG_LITERAL, Tree.Kind.INT_LITERAL).contains(value.getKind());
            case "double" -> Set.of(Tree.Kind.DOUBLE_LITERAL, Tree.Kind.FLOAT_LITERAL, Tree.Kind.LONG_LITERAL, Tree.Kind.INT_LITERAL)
                    .contains(value.getKind());
            // Unqualified String may be shadowed by a dependency. Do not mask questionable assignments.
            case "var" -> Set.of(Tree.Kind.STRING_LITERAL, Tree.Kind.BOOLEAN_LITERAL, Tree.Kind.CHAR_LITERAL,
                    Tree.Kind.INT_LITERAL, Tree.Kind.LONG_LITERAL, Tree.Kind.FLOAT_LITERAL, Tree.Kind.DOUBLE_LITERAL)
                    .contains(value.getKind());
            default -> false;
        };
    }

    private static boolean absentElsewhere(String[] lines, int index, String name) {
        Pattern reference = Pattern.compile("(?<![\\p{javaJavaIdentifierPart}])" + Pattern.quote(name)
                + "(?![\\p{javaJavaIdentifierPart}])");
        for (int j = 0; j < lines.length; j++) {
            if (j != index && reference.matcher(lines[j]).find()) return false;
        }
        return true;
    }

    private static String flag(String line, String description) {
        String text = line.stripLeading();
        return line.substring(0, line.length() - text.length()) + "// TestThisPuppy: " + description + ": " + text;
    }

    /** A single javac ';' expected diagnostic at the end of one line; accept only if one insertion parses cleanly. */
    private static Proposal missingSemicolon(String original) {
        String normalized = original.replace("\r\n", "\n").replace('\r', '\n');
        try {
            var compiler = ToolProvider.getSystemJavaCompiler();
            if (compiler == null) return null;
            var diagnostics = new DiagnosticCollector<javax.tools.JavaFileObject>();
            var file = new SimpleJavaFileObject(URI.create("string:///MissingTokenPreview.java"), javax.tools.JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return normalized; }
            };
            try (var manager = compiler.getStandardFileManager(diagnostics, java.util.Locale.ROOT, java.nio.charset.StandardCharsets.UTF_8)) {
                var task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null, List.of(file));
                task.parse();
                var errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).toList();
                if (errors.size() != 1) return null;
                var error = errors.getFirst();
                if (!"compiler.err.expected".equals(error.getCode()) || !error.getMessage(java.util.Locale.ROOT).contains("';' expected")) return null;
                long position = error.getPosition();
                if (position <= 0 || position > normalized.length()) return null;
                int at = (int)position;
                int start = normalized.lastIndexOf('\n', at-1)+1;
                int end = normalized.indexOf('\n', at);
                if (end < 0) end = normalized.length();
                String trailing = normalized.substring(at,end);
                if (!trailing.matches("[ \\t]*") || normalized.substring(start,at).isBlank()) return null;
                // Do not repair punctuation before arbitrary trailing tokens or comments.
                char previous = normalized.charAt(at-1);
                if (Character.isWhitespace(previous) || previous == ';' || previous == '{' || previous == '}') return null;
                String revised = normalized.substring(0,at)+";"+normalized.substring(at);
                if (!parse(revised, (unit, positions) -> {})) return null;
                int line = 1 + (int)normalized.substring(0,start).chars().filter(c -> c=='\n').count();
                return new Proposal(line,"VerifiedMissingSemicolon",
                        "The configured Java parser identified exactly one required semicolon at this end-of-line position; inserting only it parses cleanly.",
                        normalized.substring(start,at)+";"+trailing);
            }
        } catch (Exception ignored) { return null; }
    }

    private static int indentation(String line) {
        int col = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == ' ') col++;
            else if (c == '\t') col += 4 - col % 4;
            else break;
        }
        return col;
    }

    private static boolean parse(String text, java.util.function.BiConsumer<CompilationUnitTree, SourcePositions> inspect) {
        try {
            var compiler = ToolProvider.getSystemJavaCompiler();
            if (compiler == null) return false;
            var diagnostics = new DiagnosticCollector<javax.tools.JavaFileObject>();
            var file = new SimpleJavaFileObject(URI.create("string:///RepairPreview.java"), javax.tools.JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return text; }
            };
            try (var manager = compiler.getStandardFileManager(diagnostics, null, java.nio.charset.StandardCharsets.UTF_8)) {
                JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics, List.of("-proc:none"), null, List.of(file));
                var units = task.parse(); // syntax only, no symbol processing or code execution
                if (diagnostics.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR))
                    return false;
                if (inspect != null) {
                    var positions = Trees.instance(task).getSourcePositions();
                    units.forEach(unit -> inspect.accept(unit, positions));
                }
                return true;
            }
        } catch (Exception e) { return false; }
    }
}

