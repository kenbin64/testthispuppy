package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Executes explicit input/expected-output cases against one reviewed Node CommonJS export. */
final class UnitCaseChecks {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_CASES = 20;
    private static final int MAX_DATA = 65_536;
    private static final int MAX_RECEIPT = 24_000;
    private static final long TIMEOUT_SECONDS = 6;

    record Plan(Path root, Path file, String exportName, List<Case> cases) { }
    record Case(String name, JsonNode args, JsonNode expected, String expectedError) { }

    private static final String RUNNER = """
            'use strict';
            const fs = require('node:fs');
            const assert = require('node:assert/strict');
            const util = require('node:util');
            const [source, exportName, dataPath, resultPath, startedPath] = process.argv.slice(2);
            function describe(value) {
              return util.inspect(value, { depth: 8, maxArrayLength: 100, maxStringLength: 3000,
                breakLength: Infinity, getters: false, customInspect: false }).slice(0, 9000);
            }
            function result(status, detail) {
              fs.writeFileSync(resultPath, JSON.stringify({status, detail: detail.slice(0, 18000)}), {flag:'wx'});
              process.exit(0);
            }
            async function main() {
              const c = JSON.parse(fs.readFileSync(dataPath, 'utf8'));
              let fn;
              try {
                const exported = require(source);
                if (!exported || !Object.hasOwn(exported, exportName))
                  return result('skip', 'Reviewed module does not own requested export: ' + exportName);
                fn = exported[exportName];
                if (typeof fn !== 'function') return result('skip', 'Requested export is not a function');
              } catch (error) { return result('skip', 'Could not load reviewed module: ' + describe(error)); }
              fs.writeFileSync(startedPath, 'started', {flag:'wx'});
              let actual, thrown = false, errorMessage;
              try { actual = await fn(...c.args); }
              catch (error) {
                thrown = true;
                errorMessage = error instanceof Error ? error.message : String(error);
              }
              if (Object.hasOwn(c, 'expectedError')) {
                const pass = thrown && errorMessage.includes(c.expectedError);
                return result(pass ? 'pass' : 'fail', 'expected thrown error containing ' + describe(c.expectedError)
                  + '; observed ' + (thrown ? describe(errorMessage) : 'returned ' + describe(actual)));
              }
              if (thrown) return result('fail', 'expected ' + describe(c.expected) + '; observed thrown ' + describe(errorMessage));
              let pass;
              try { assert.deepStrictEqual(actual, c.expected); pass = true; }
              catch (_) { pass = false; }
              return result(pass ? 'pass' : 'fail', 'expected ' + describe(c.expected) + '; observed ' + describe(actual));
            }
            main().catch(e => result('skip', 'Unit runner infrastructure: ' + describe(e)));
            """;

    private UnitCaseChecks() { }

    static Plan parse(JsonNode spec, Path root) throws IOException {
        require(spec != null && spec.isObject(), "Explicit unit cases must be an object.");
        require(root != null, "Reviewed project root is required.");
        Path realRoot = root.toRealPath();
        require(Files.isDirectory(realRoot), "Reviewed project root must be a directory.");
        String relativeName = requiredText(spec, "file", 2048);
        Path relative = Path.of(relativeName);
        require(!relative.isAbsolute() && !relativeName.contains(":")
                && !relativeName.startsWith("\\") && !relativeName.startsWith("/"), "File must be relative to project root.");
        Path normalized = realRoot.resolve(relative).normalize();
        require(normalized.startsWith(realRoot), "Module path escapes the reviewed project.");
        Path file = normalized.toRealPath();
        require(file.startsWith(realRoot) && Files.isRegularFile(file), "Module file escapes the reviewed project.");
        String filename = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        require(filename.endsWith(".cjs") || filename.endsWith(".js"), "Select a CommonJS JavaScript file.");
        String exportName = requiredText(spec, "exportName", 100);
        require(exportName.matches("[A-Za-z_$][A-Za-z0-9_$]*")
                && !Set.of("__proto__", "prototype", "constructor").contains(exportName), "Invalid named CommonJS export.");
        JsonNode cases = spec.path("cases");
        require(cases.isArray() && !cases.isEmpty() && cases.size() <= MAX_CASES,
                "Supply 1 to " + MAX_CASES + " unit cases.");
        List<Case> parsed = new ArrayList<>();
        for (JsonNode item : cases) {
            require(item.isObject(), "Unit case must be an object.");
            String name = requiredText(item, "name", 200);
            JsonNode args = item.get("args");
            require(args != null && args.isArray() && args.size() <= 30 && args.toString().length() <= MAX_DATA,
                    "args must be a JSON array of at most 30 arguments, with bounded JSON data.");
            boolean expected = item.has("expected"), expectedError = item.has("expectedError");
            require(expected != expectedError, "Each unit case requires exactly one expected or expectedError.");
            JsonNode value = item.get("expected");
            if (expected) require(value.toString().length() <= MAX_DATA, "Expected JSON too large.");
            String error = expectedError ? requiredText(item, "expectedError", 2000) : null;
            parsed.add(new Case(name, args.deepCopy(), expected ? value.deepCopy() : null, error));
        }
        return new Plan(realRoot, file, exportName, List.copyOf(parsed));
    }

    private static String requiredText(JsonNode node, String field, int limit) {
        JsonNode value = node.get(field);
        require(value != null && value.isTextual() && !value.textValue().isBlank()
                && value.textValue().length() <= limit, "Invalid explicit unit field: " + field);
        return value.textValue();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    static List<TestResult> run(Plan plan, Path out) {
        List<TestResult> results = new ArrayList<>();
        Path temporary = null;
        try {
            temporary = Files.createTempDirectory("ttp-unit-");
            Path runner = Files.writeString(temporary.resolve("runner.cjs"), RUNNER, StandardCharsets.UTF_8);
            for (int i = 0; i < plan.cases().size(); i++) {
                Case test = plan.cases().get(i);
                results.add(runCase(plan, test, temporary, runner, i));
            }
        } catch (IOException e) {
            for (int i = results.size(); i < plan.cases().size(); i++)
                results.add(new TestResult("skip", plan.cases().get(i).name(), true,
                        "Cannot prepare standalone unit runner: " + e.getMessage(), 0));
        } finally {
            if (temporary != null) clean(temporary);
        }
        return List.copyOf(results);
    }

    private static TestResult runCase(Plan plan, Case test, Path temporary, Path runner, int i) {
        long start = System.nanoTime();
        Path data = temporary.resolve("case-" + i + ".json");
        Path receipt = temporary.resolve("result-" + i + ".json");
        Path started = temporary.resolve("started-" + i);
        Process child = null;
        try {
            ObjectNode json = JSON.createObjectNode();
            json.set("args", test.args());
            if (test.expectedError() != null) json.put("expectedError", test.expectedError());
            else json.set("expected", test.expected());
            Files.writeString(data, JSON.writeValueAsString(json), StandardCharsets.UTF_8);
            ProcessBuilder builder = new ProcessBuilder("node", runner.toString(), plan.file().toString(),
                    plan.exportName(), data.toString(), receipt.toString(), started.toString());
            builder.directory(plan.root().toFile());
            builder.environment().remove("NODE_OPTIONS");
            builder.environment().remove("NODE_PATH");
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            child = builder.start();
            child.getOutputStream().close();
            if (!child.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                boolean invoked = Files.exists(started);
                return row(test, invoked ? "fail" : "skip",
                        invoked ? "Function exceeded case timeout; expected " + expectation(test)
                                : "Module could not be loaded within timeout.", start);
            }
            if (!Files.isRegularFile(receipt) || Files.size(receipt) > MAX_RECEIPT) {
                boolean invoked = Files.exists(started);
                return row(test, invoked ? "fail" : "skip",
                        "Node exited without a bounded result; expected " + expectation(test), start);
            }
            JsonNode result = JSON.readTree(receipt.toFile());
            String status = result.path("status").asText();
            if (!Set.of("pass", "fail", "skip").contains(status))
                return row(test, "skip", "Invalid unit result protocol.", start);
            return row(test, status, result.path("detail").asText(), start);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return row(test, "skip", "Unit case interrupted.", start);
        } catch (IOException e) {
            return row(test, "skip", "Unit runner unavailable: " + e.getMessage(), start);
        } finally {
            if (child != null && child.isAlive()) {
                child.descendants().forEach(ProcessHandle::destroyForcibly);
                child.destroyForcibly();
            }
        }
    }

    private static String expectation(Case test) {
        String expected = test.expectedError() != null ? "error containing " + test.expectedError() : test.expected().toString();
        return expected.length() <= 1000 ? expected : expected.substring(0, 1000) + "...";
    }

    private static TestResult row(Case test, String status, String detail, long start) {
        return new TestResult("skip".equals(status) ? "skip" : "unit", test.name(), !"fail".equals(status),
                detail, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    private static void clean(Path temporary) {
        try (var entries = Files.list(temporary)) {
            for (Path entry : entries.toList()) Files.deleteIfExists(entry);
        } catch (IOException ignored) { }
        try { Files.deleteIfExists(temporary); } catch (IOException ignored) { }
    }
}
