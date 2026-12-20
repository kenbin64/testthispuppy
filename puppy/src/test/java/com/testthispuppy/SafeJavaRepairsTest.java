package com.testthispuppy;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class SafeJavaRepairsTest {
    @Test void unusedImportAndTopLevelSemicolonAreExplicitAndLinePreserving() {
        String code = "import java.util.List;\nclass A {\n    int x() { return 1; }\n};\n";
        var fixes = SafeJavaRepairs.propose(code);
        assertEquals(2, fixes.size());
        assertEquals("VerifiedUnusedImport", fixes.get(0).rule());
        assertEquals("// TestThisPuppy: unused import: import java.util.List;", fixes.get(0).replacement());
        assertEquals("RedundantTopLevelSemicolon", fixes.get(1).rule());
        assertEquals("}", fixes.get(1).replacement());
    }
    @Test void alignsClosingBraceAndLeavesRealUsesAndStringsAlone() {
        String code = "import java.util.List;\nclass A {\n    List<String> list;\n    void f() {\n        String s = \"}\";\n      }\n}\n";
        var fixes = SafeJavaRepairs.propose(code);
        assertEquals(1, fixes.size());
        assertEquals("ClosingBraceIndent", fixes.get(0).rule());
        assertEquals("    }", fixes.get(0).replacement());
    }
    @Test void doesNotGuessImportsUsedInCommentsOrDeleteOrphanedFunctions() {
        String code = "import java.util.List;\nclass A {\n    /** See List. */\n    private void orphan() {}\n}\n";
        assertTrue(SafeJavaRepairs.propose(code).isEmpty());
        assertTrue(SafeJavaRepairs.propose("class Bad { void x() { return } }").isEmpty());
    }
    @Test void neverAlignsClosingBraceToContinuedHeader() {
        String code = "class A {\n    void f(int a,\n           int b) {\n        if (a > 0 &&\n                b > 0) {\n            System.out.println(a);\n        }\n    }\n}\n";
        assertTrue(SafeJavaRepairs.propose(code).isEmpty());
        String withResources = "class A {\n    void f() throws Exception {\n        try (var a = new java.io.StringReader(\"x\");\n             var b = new java.io.StringReader(\"y\")) {\n            a.read();\n        }\n    }\n}\n";
        assertTrue(SafeJavaRepairs.propose(withResources).isEmpty());
    }

    @Test void unusedStandaloneLocalsAreFlaggedAsCommentsAndNeverDeleted() {
        String code = """
                class A {
                    void f() {
                        int scratch = 10;
                        var spare = "unused";
                        boolean later;
                        System.out.println("hello");
                    }
                }
                """;
        var fixes = SafeJavaRepairs.propose(code);
        assertEquals(3, fixes.size());
        assertEquals(java.util.List.of(3, 4, 5), fixes.stream().map(SafeJavaRepairs.Proposal::line).toList());
        for (var fix : fixes) {
            assertEquals("VerifiedUnusedLocal", fix.rule());
            assertTrue(fix.replacement().startsWith("        // TestThisPuppy: unused local: "));
            assertTrue(fix.replacement().endsWith(code.lines().toList().get(fix.line() - 1).strip()));
        }
    }

    @Test void refusesSideEffectsMultipleDeclaratorsUncertainScopesAndReferences() {
        String code = """
                class A {
                    int effect() { return 1; }
                    void f(int parameter) {
                        int a = effect();
                        int consumed = 42;
                        int one = 1, two = 2;
                        var object = new Object();
                        int held = 7; // retain the user's own note
                        int textReferenced = 8;
                        int wild =
                            99;
                        System.out.println(consumed);
                        System.out.println("textReferenced");
                        for (int loop = 1; false;) {}
                        try (var resource = new java.io.StringReader("content")) {}
                    }
                }
                """;
        assertTrue(SafeJavaRepairs.propose(code).isEmpty(), () -> SafeJavaRepairs.propose(code).toString());
        assertTrue(SafeJavaRepairs.propose("class A {\n    void f() {\n        int untrusted = 1\n        int other = 2\n    }\n}\n").isEmpty());
    }
    @Test void onlySingleParserConfirmedEndOfLineSemicolonIsProposed() {
        String code="class A {\n    int f() {\n        return 42\n    }\n}\n";
        var fixes=SafeJavaRepairs.propose(code);
        assertEquals(1,fixes.size(),fixes.toString());
        assertEquals("VerifiedMissingSemicolon",fixes.getFirst().rule());
        assertEquals(3,fixes.getFirst().line());
        assertEquals("        return 42;",fixes.getFirst().replacement());
        assertTrue(SafeJavaRepairs.propose("class Bad { int f() { return 42 } }").isEmpty());
    }
}

