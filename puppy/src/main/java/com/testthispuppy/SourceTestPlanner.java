package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Drafts Python unit cases from AST structure without importing the source or inventing expected results. */
final class SourceTestPlanner {
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
    private static final long LIMIT = 1024 * 1024;

    private SourceTestPlanner() {
    }

    static List<TestResult> run(Path source, Path reportDir) throws IOException, InterruptedException {
        source = source.toAbsolutePath().normalize();
        reportDir = reportDir.toAbsolutePath().normalize();
        if (!pythonFile(source)) return result(false, "Select one local UTF-8 or Python-encoded .py source file (up to 1 MiB).");
        Files.createDirectories(reportDir);
        Path draft = Files.createTempFile(reportDir, "source-case-", ".json");
        try {
            // The target directory is not admitted to sys.path, and the target itself is only read by tokenize/AST.
            var process = ModuleProcess.run(reportDir, reportDir, "source-plan",
                    List.of(ModuleProcess.WINDOWS ? "python" : "python3", "-I", "-S", "-c", PLAN, source.toString(), draft.toString()));
            if (!process.ok()) return List.of(process.result("test-plan", "Read Python AST without executing the source"));
            JsonNode data = JSON.readTree(draft.toFile());
            if (data == null || !data.path("cases").isArray()) return result(false, "The parser did not produce a valid draft.");
            Files.move(draft, reportDir.resolve("source-test-draft.json"), StandardCopyOption.REPLACE_EXISTING);
            Files.writeString(reportDir.resolve("source-test-plan.md"), markdown(data));
            int size = data.path("cases").size();
            return result(size > 0, size + " candidate case(s) in source-test-draft.json. None approved or executed.");
        } finally {
            Files.deleteIfExists(draft);
        }
    }

    static List<TestResult> generate(Path approvedJson, Path reportDir) throws IOException {
        if (!Files.isRegularFile(approvedJson, LinkOption.NOFOLLOW_LINKS) || Files.size(approvedJson) > LIMIT) {
            return result(false, "Choose a local approved-case JSON file up to 1 MiB.");
        }
        JsonNode spec = JSON.readTree(approvedJson.toFile());
        if (spec == null || !spec.path("cases").isArray() || !spec.path("source").isTextual()) {
            return result(false, "Expected a source path and cases array.");
        }
        Path source = Path.of(spec.path("source").asText()).toAbsolutePath().normalize();
        if (!pythonFile(source)) return result(false, "The specified source is not a supported local .py file.");
        ArrayNode cases = JSON.createArrayNode();
        Set<String> ids = new HashSet<>();
        for (JsonNode c : spec.path("cases")) {
            if (!c.path("approved").isBoolean() || !c.path("approved").asBoolean()) continue;
            String id = c.path("id").asText();
            String function = c.path("function").asText();
            JsonNode expected = c.path("expected");
            if (!identifier(id) || !identifier(function) || !ids.add(id) || !c.path("args").isArray()
                    || !c.path("kwargs").isObject() || !expected.isObject() || expected.size() != 1
                    || (!expected.has("returns") && !(expected.path("raises").isTextual()
                            && identifier(expected.path("raises").asText())))) {
                return result(false, "Approved cases need a unique identifier, function, args array, kwargs object, "
                        + "and exactly one expected returns value or raises class name.");
            }
            cases.add(c);
        }
        if (cases.isEmpty()) return result(false, "No explicitly approved expected outcomes; no executable test file was written.");
        var safe = JSON.createObjectNode().put("source", source.toString());
        safe.set("cases", cases);
        String payload = Base64.getEncoder().encodeToString(JSON.writeValueAsBytes(safe));
        Files.createDirectories(reportDir);
        Files.writeString(reportDir.resolve("test_generated_puppy.py"), RUNNER.replace("PAYLOAD_PLACEHOLDER", payload));
        return result(true, "Generated " + cases.size() + " unittest case(s) from supplied expectations. Nothing executed. "
                + "Review test_generated_puppy.py and run it only against trusted source.");
    }

    private static boolean pythonFile(Path path) throws IOException {
        return path.getFileName() != null && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".py")
                && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= LIMIT;
    }

    private static boolean identifier(String name) {
        return name.matches("[A-Za-z_][A-Za-z_0-9]{0,119}");
    }

    private static List<TestResult> result(boolean ok, String description) {
        return List.of(new TestResult("test-plan", "Python unit cases", ok, description, 0));
    }

    private static String markdown(JsonNode data) {
        var s = new StringBuilder("# Python test drafts\n\n");
        s.append("The source was parsed, not imported. Cases exercise public top-level synchronous functions. ")
                .append("Happy path, invalid-input and exception suggestions are hypotheses, not asserted behavior. ")
                .append("Review the inputs and specify outcomes from requirements, not current application output.\n\n")
                .append("In source-test-draft.json, edit the args/kwargs as needed, set approved to true per reviewed case, ")
                .append("and replace expected: null with either {\"returns\": VALUE} or {\"raises\": \"ExceptionClass\"}. ")
                .append("A valid expected Python None is written as {\"returns\": null}. Leave unresolved cases unapproved.\n\n");
        for (JsonNode c : data.path("cases")) {
            s.append("- ").append(safeText(c.path("id").asText())).append(" (").append(safeText(c.path("kind").asText()))
                    .append("): ").append(safeText(c.path("reason").asText())).append(" Expected outcome: needs approval.\n");
        }
        for (JsonNode n : data.path("notices")) s.append("\n- Scope: ").append(safeText(n.asText()));
        return s.append('\n').toString();
    }

    private static String safeText(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("[", "&#91;").replace("]", "&#93;").replace("\n", " ").replace("\r", " ");
    }

    private static final String PLAN = """
            import ast, json, pathlib, sys, tokenize
            filename, output = sys.argv[1:]
            with tokenize.open(filename) as source:
                tree = ast.parse(source.read(), filename)
            baseline = {'int': 2, 'float': 2.0, 'str': 'sample', 'bool': True,
                        'list': [1], 'dict': {'key': 1}, 'set': None, 'tuple': None}
            edges = {'int': [0, -1], 'float': [0.0, -1.0], 'str': ['', ' '], 'bool': [False],
                     'list': [[]], 'dict': [{}]}
            wrong = {'int': 'not-an-integer', 'float': 'not-a-number', 'str': 42, 'bool': 'not-a-boolean',
                     'list': 42, 'dict': 42}
            def annotation(arg):
                node = arg.annotation
                if isinstance(node, ast.Subscript):
                    node = node.value
                text = node.id if isinstance(node, ast.Name) else node.value if isinstance(node, ast.Constant) else ''
                if isinstance(text, str):
                    return text.split('[', 1)[0].lower()
                return ''
            def nameable(text):
                return text.isascii() and text.isidentifier() and len(text) <= 80
            def comparator(node):
                if not isinstance(node, ast.Compare) or len(node.ops) != 1 or not isinstance(node.left, ast.Name):
                    return None
                try:
                    value = ast.literal_eval(node.comparators[0])
                except (ValueError, TypeError, SyntaxError):
                    return None
                if type(value) is int and abs(value) <= 10 ** 9:
                    return node.left.id, value, node.ops[0]
                return None
            def exception_name(node):
                value = node.exc.func if isinstance(node.exc, ast.Call) else node.exc
                return value.id if isinstance(value, ast.Name) and nameable(value.id) else None
            def ref_argument(op, value):
                if isinstance(op, ast.Lt): return value - 1
                if isinstance(op, ast.Gt): return value + 1
                if isinstance(op, ast.NotEq): return value + 1
                if isinstance(op, (ast.Eq, ast.LtE, ast.GtE)): return value
                return None
            doc = {'version': 1, 'source': filename, 'cases': [], 'notices': []}
            for fn in tree.body:
                if not isinstance(fn, (ast.FunctionDef, ast.AsyncFunctionDef)) or fn.name.startswith('_'):
                    continue
                if (not isinstance(fn, ast.FunctionDef) or fn.decorator_list or not nameable(fn.name)
                        or any(isinstance(n, (ast.Yield, ast.YieldFrom)) for n in ast.walk(fn))):
                    doc['notices'].append(f'{fn.name}: async, decorated, generator or non-ASCII function needs a custom draft.')
                    continue
                pos = list(fn.args.posonlyargs) + list(fn.args.args)
                pos = pos[:len(pos) - len(fn.args.defaults)]
                kw = [a for a, default in zip(fn.args.kwonlyargs, fn.args.kw_defaults) if default is None]
                annotations = {a.arg: annotation(a) for a in pos + kw}
                if any(t not in baseline or baseline[t] is None for t in annotations.values()):
                    doc['notices'].append(f'{fn.name}: some required parameters have no supported JSON-shaped annotation; specify fixtures manually.')
                    continue
                base_args = [baseline[annotations[a.arg]] for a in pos]
                base_kwargs = {a.arg: baseline[annotations[a.arg]] for a in kw}
                positions = {a.arg: i for i, a in enumerate(pos)}
                seen = set()
                def add(kind, reason, argument=None, value=None):
                    if len(doc['cases']) >= 100:
                        return
                    args, kwargs = list(base_args), dict(base_kwargs)
                    if argument in positions:
                        args[positions[argument]] = value
                    elif argument in kwargs:
                        kwargs[argument] = value
                    key = json.dumps([kind, args, kwargs], sort_keys=True)
                    if key in seen:
                        return
                    seen.add(key)
                    i = len(doc['cases']) + 1
                    doc['cases'].append({'id': f'{fn.name}_{kind}_{i}', 'function': fn.name, 'line': fn.lineno,
                                         'kind': kind, 'reason': reason, 'args': args, 'kwargs': kwargs,
                                         'approved': False, 'expected': None})
                add('happy', 'Nominal-looking values from the required parameter annotations; review the business constraints.')
                for arg, typ in annotations.items():
                    for value in edges.get(typ, []):
                        add('edge', f'{arg}: a representative boundary-like value for {typ}.', arg, value)
                    if typ in wrong:
                        add('invalid', f'{arg}: an intentional type mismatch; do not assume the function rejects it.', arg, wrong[typ])
                for stmt in fn.body:
                    if not isinstance(stmt, ast.If):
                        continue
                    check = comparator(stmt.test)
                    if check is None:
                        continue
                    arg, value, op = check
                    if annotations.get(arg) != 'int':
                        continue
                    for n in (value - 1, value, value + 1):
                        add('edge', f'{arg}: adjacent to integer comparison on source line {stmt.lineno}.', arg, n)
                    raises = next((n for n in stmt.body if isinstance(n, ast.Raise)), None)
                    candidate = ref_argument(op, value)
                    if raises is not None and exception_name(raises) and candidate is not None:
                        add('exception', f'{arg}: a value meeting the comparison near a {exception_name(raises)} raise site; verify the contract and reachability.', arg, candidate)
            if len(doc['cases']) >= 100:
                doc['notices'].append('Draft limit: 100 cases. Further candidates were not generated.')
            pathlib.Path(output).write_text(json.dumps(doc, indent=2, ensure_ascii=True) + '\\n', encoding='utf-8')
            """;

    private static final String RUNNER = """
            # Generated from explicitly approved TestThisPuppy expectations. Runs only when you execute this file.
            import base64
            import builtins
            import importlib.util
            import json
            import pathlib
            import sys
            import unittest

            CONTRACT = json.loads(base64.b64decode("PAYLOAD_PLACEHOLDER"))
            class PuppyCases(unittest.TestCase):
                @classmethod
                def setUpClass(cls):
                    source = pathlib.Path(CONTRACT["source"])
                    spec = importlib.util.spec_from_file_location("_puppy_target_under_test", source)
                    if spec is None or spec.loader is None:
                        raise RuntimeError("Cannot load selected source module.")
                    module = importlib.util.module_from_spec(spec)
                    sys.modules[spec.name] = module
                    sys.path.insert(0, str(source.parent))
                    try:
                        spec.loader.exec_module(module)
                    finally:
                        sys.path.pop(0)
                    cls.target = module

            def make_case(item):
                def case(self):
                    function = getattr(self.target, item["function"])
                    expected = item["expected"]
                    if "returns" in expected:
                        self.assertEqual(function(*item["args"], **item["kwargs"]), expected["returns"])
                    else:
                        name = expected["raises"]
                        exception = getattr(self.target, name, getattr(builtins, name, None))
                        if not isinstance(exception, type) or not issubclass(exception, Exception):
                            self.fail("Expected exception name is not an Exception class: " + name)
                        with self.assertRaises(exception):
                            function(*item["args"], **item["kwargs"])
                return case

            for item in CONTRACT["cases"]:
                setattr(PuppyCases, "test_" + item["id"], make_case(item))

            if __name__ == "__main__":
                unittest.main()
            """;
}
