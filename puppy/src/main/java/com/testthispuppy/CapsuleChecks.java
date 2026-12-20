package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Adapter for the bundled, loopback-only Docker contract runner. No live endpoint mode. */
final class CapsuleChecks {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int LIMIT = 262144;
    private static final int REPORT_LIMIT = 1024 * 1024;
    private static final Pattern IMAGE = Pattern.compile(
            "(?:[a-z0-9][a-z0-9._-]*/)*[a-z0-9][a-z0-9._-]*:[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}");
    private static final Pattern ROUTE = Pattern.compile("/(?!/)[!-~]{0,2047}");
    private static final Set<String> METHODS = Set.of("GET","POST","PUT","PATCH","DELETE","HEAD","OPTIONS");
    private static final Set<String> REPORT_KINDS = Set.of("setup", "isolation", "database", "http", "mock", "cleanup");
    private static final String RESERVED_ROUTE = "/__ttp_internal_mock_counts";

    private CapsuleChecks() {}

    record Plan(String mode, String image, boolean postgres, Path root, Path schema, String contract,
                int caseCount, int mockHitCount) {}

    /** The caller must require review/trust before invoking run; parsing never launches a process. */
    static Plan parse(JsonNode capsule, Path projectRoot) {
        fields(capsule, Set.of("mode", "image", "postgres", "schema", "contract"), "capsule");
        String mode = text(capsule, "mode", 12);
        require(Set.of("demo", "image").contains(mode), "Capsule mode must be demo or image.");
        String image = "";
        if (mode.equals("image")) {
            image = text(capsule, "image", 255);
            require(IMAGE.matcher(image).matches(), "Use a tagged local image name such as local-app:tag; no registry URLs, options, or digests.");
        } else require(!capsule.has("image"), "Demo mode does not take an app image.");
        require(!capsule.has("postgres") || capsule.path("postgres").isBoolean(), "postgres must be a boolean.");
        boolean postgres = capsule.path("postgres").asBoolean(false);
        Path root = null, schema = null;
        if (capsule.has("schema")) {
            require(postgres && projectRoot != null, "A schema requires PostgreSQL and a reviewed local project.");
            String relative = text(capsule, "schema", 512);
            require(!relative.contains("\\") && !relative.contains(":") && relative.toLowerCase(Locale.ROOT).endsWith(".sql"),
                    "Schema must be a relative .sql path under the reviewed project, with / separators.");
            try {
                Path path = Path.of(relative);
                require(!path.isAbsolute(), "The schema path must be relative.");
                for (Path part : path) require(!Set.of(".", "..").contains(part.toString()), "Schema path traversal is not allowed.");
                root = projectRoot.toRealPath();
                schema = schemaInside(root, path);
                require(Files.size(schema) <= LIMIT, "The capsule schema is too large.");
            } catch (IOException | java.nio.file.InvalidPathException e) {
                throw new IllegalArgumentException("The reviewed project schema could not be accessed.");
            }
        }
        JsonNode contract = capsule.path("contract");
        fields(contract, Set.of("mocks", "cases", "mockHits"), "contract");
        String contractText = contract.toString();
        require(contractText.getBytes(StandardCharsets.UTF_8).length <= LIMIT, "Capsule contract is too large.");
        var mocks = array(contract, "mocks", 0);
        var cases = array(contract, "cases", 1);
        var hits = array(contract, "mockHits", 0);
        var routes = new HashSet<String>();
        for (JsonNode mock : mocks) {
            fields(mock, Set.of("method","path","status","body","json"), "mock");
            require(routes.add(request(mock)), "Duplicate mock route.");
            if (mock.has("status")) status(mock.path("status"));
        }
        for (JsonNode item : cases) {
            fields(item, Set.of("name","method","path","headers","body","json","expect"), "case");
            text(item, "name", 140);
            request(item);
            if (item.has("headers")) {
                JsonNode headers = item.path("headers");
                require(headers.isObject() && headers.size() <= 4, "Invalid request headers.");
                for (var header : headers.properties()) {
                    require(Set.of("accept","content-type").contains(header.getKey().toLowerCase(Locale.ROOT))
                                    && header.getValue().isTextual() && header.getValue().asText().matches("[ -~]{1,512}"),
                            "Only bounded Accept and Content-Type request headers are allowed.");
                }
            }
            JsonNode expect = item.path("expect");
            fields(expect, Set.of("status","json","bodyContains","headerContains"), "expect");
            status(expect.path("status"));
            require(!expect.has("bodyContains") || expect.path("bodyContains").isTextual(), "bodyContains must be text.");
            if (expect.has("headerContains")) {
                var headers = expect.path("headerContains");
                require(headers.isObject() && headers.size() <= 50, "Invalid expected response headers.");
                for (var header : headers.properties()) require(header.getValue().isTextual(), "Expected header values must be text.");
            }
        }
        for (JsonNode hit : hits) {
            fields(hit, Set.of("method","path","count"), "mock hit");
            require(routes.contains(request(hit)), "A mock-hit assertion must name a configured mock route.");
            require(hit.path("count").isIntegralNumber() && hit.path("count").canConvertToInt()
                    && hit.path("count").intValue() >= 0, "A mock-hit count must be a nonnegative integer.");
        }
        return new Plan(mode,image,postgres,root,schema,contractText,cases.size(),hits.size());
    }

    private static Path schemaInside(Path root, Path relative) throws IOException {
        Path candidate = root.resolve(relative).normalize();
        require(candidate.startsWith(root) && Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS),
                "Schema must be a regular file in the reviewed project.");
        Path real = candidate.toRealPath();
        require(real.startsWith(root), "Schema resolving outside the reviewed project is not allowed.");
        return real;
    }

    private static List<JsonNode> array(JsonNode node, String name, int min) {
        var array = node.path(name);
        if (array.isMissingNode() && min == 0) return List.of();
        require(array.isArray() && array.size() >= min && array.size() <= 100,
                name + " must contain " + min + " to 100 entries.");
        var result = new ArrayList<JsonNode>();
        array.forEach(result::add);
        return result;
    }

    private static void fields(JsonNode node, Set<String> allowed, String name) {
        require(node != null && node.isObject(), name + " must be an object.");
        require(node.properties().stream().allMatch(entry -> allowed.contains(entry.getKey())),
                "Unsupported field in " + name + ".");
    }

    private static String text(JsonNode node, String field, int limit) {
        var value = node.path(field);
        require(value.isTextual() && !value.textValue().isBlank() && value.textValue().length() <= limit,
                "Invalid or missing " + field + ".");
        return value.textValue();
    }

    private static String request(JsonNode node) {
        String method = text(node, "method", 8), route = text(node, "path", 2048);
        require(METHODS.contains(method) && ROUTE.matcher(route).matches() && !route.contains("\\")
                        && !route.contains("#") && !route.split("\\?", 2)[0].equals(RESERVED_ROUTE),
                "Only supported HTTP methods and local /paths are allowed. The capsule count endpoint is reserved.");
        require(!node.has("body") || (node.path("body").isTextual() && !node.has("json")), "Use a text body or JSON, not both.");
        return method + " " + route;
    }

    private static void status(JsonNode status) {
        require(status.isIntegralNumber() && status.canConvertToInt() && status.intValue() >= 200 && status.intValue() <= 599,
                "An explicit HTTP status from 200 through 599 is required.");
    }

    static List<TestResult> run(Plan plan, Path out) throws IOException, InterruptedException {
        Path script = installedScript();
        if (script == null) return List.of(skip("The bundled capsule runner was not found in this local installation."));
        Files.createDirectories(out);
        Path folder = Files.createTempDirectory(out.toAbsolutePath().normalize(), "capsule-");
        try {
            return launch(plan, script, folder);
        } finally {
            // Keep verdict evidence, not raw contract bodies or database fixture input.
            try { Files.deleteIfExists(folder.resolve("contract.json")); }
            finally { Files.deleteIfExists(folder.resolve("schema.sql")); }
        }
    }

    private static List<TestResult> launch(Plan plan, Path script, Path folder) throws IOException, InterruptedException {
        Path contract = Files.writeString(folder.resolve("contract.json"), plan.contract(), StandardCharsets.UTF_8);
        Path log = folder.resolve("capsule.log");
        String python = ModuleProcess.WINDOWS ? "python" : "python3";
        var argv = new ArrayList<>(List.of(python, "-I", "-B", script.toString(), "--spec", contract.toString(),
                "--out", folder.toString()));
        if (plan.mode().equals("demo")) argv.add("--demo");
        else argv.addAll(List.of("--app-image", plan.image(), "--trust-image"));
        if (plan.postgres()) argv.add("--postgres");
        if (plan.schema() != null) {
            try {
                Path reviewed = schemaInside(plan.root(), plan.root().relativize(plan.schema()));
                try (var stream = Files.newInputStream(reviewed, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] bytes = stream.readNBytes(LIMIT + 1);
                    if (bytes.length > LIMIT) return List.of(fail("Reviewed database schema exceeds the capsule limit."));
                    Path copied = Files.write(folder.resolve("schema.sql"), bytes);
                    argv.addAll(List.of("--schema", copied.toString()));
                }
            } catch (IOException | IllegalArgumentException e) {
                return List.of(fail("The reviewed local database schema is no longer accessible."));
            }
        }
        Process process;
        try {
            process = new ProcessBuilder(argv).directory(script.getParent().toFile())
                    .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        } catch (IOException missing) {
            return List.of(skip("Local Python could not launch. Install it on this computer to run Docker capsule checks."));
        }
        boolean finished = process.waitFor(16, TimeUnit.MINUTES);
        if (!finished) {
            process.destroy();
            return List.of(fail("The capsule runner exceeded its cleanup deadline; inspect its local log before retrying."));
        }
        Path report = folder.resolve("report.json");
        if (!Files.isRegularFile(report) && missingPython(process.exitValue(), log))
            return List.of(skip("Local Python was not available. No capsule assertion ran."));
        if (!Files.isRegularFile(report, LinkOption.NOFOLLOW_LINKS) || Files.size(report) > REPORT_LIMIT)
            return List.of(fail("The runner did not produce a bounded report. See the local capsule log."));
        try {
            return reportRows(JSON.readTree(report.toFile()), plan, process.exitValue());
        } catch (com.fasterxml.jackson.core.JsonProcessingException malformed) {
            return List.of(fail("The runner produced an unreadable report. No assertions were certified."));
        }
    }

    private static boolean missingPython(int exit, Path log) throws IOException {
        if (exit == 9009 || exit == 127) return true;
        if (exit == 0) return false;
        try (var stream = Files.newInputStream(log)) {
            String message = new String(stream.readNBytes(4096), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            return message.contains("python was not found") || message.contains("python is not recognized");
        }
    }

    static List<TestResult> reportRows(JsonNode report, Plan plan, int exit) {
        if (report == null || !report.path("results").isArray() || report.path("results").isEmpty()
                || report.path("results").size() > 207) return List.of(fail("The capsule report does not contain bounded assertion evidence."));
        var rows = new ArrayList<TestResult>();
        int cases=0, hits=0, isolation=0, database=0, cleanup=0;
        boolean unavailable=false;
        for (var item : report.path("results")) {
            String kind = item.path("kind").asText("");
            String name = item.path("name").asText("");
            String detail = item.path("detail").asText("");
            boolean pass = item.path("passed").asBoolean();
            if (!REPORT_KINDS.contains(kind) || name.isBlank() || !item.path("passed").isBoolean()
                    || !item.path("status").asText().equals(pass ? "pass" : "fail"))
                return List.of(fail("The capsule report contains invalid verdict evidence."));
            if (kind.equals("http")) cases++;
            if (kind.equals("mock")) hits++;
            if (kind.equals("isolation")) isolation++;
            if (kind.equals("database")) database++;
            if (kind.equals("cleanup")) cleanup++;
            if (kind.equals("setup") && !pass && toolingUnavailable(detail)) {
                unavailable = true;
                rows.add(skip("Local Docker Linux containers or pre-cached images are unavailable. Nothing was downloaded."));
            } else rows.add(new TestResult(kind,name,pass,detail,Math.max(0,item.path("millis").asLong())));
        }
        if (!unavailable && rows.stream().allMatch(TestResult::passed)
                && (exit != 0 || cases != plan.caseCount() || hits != plan.mockHitCount()
                || isolation != 1 || database != (plan.postgres() ? 1 : 0) || cleanup != 1)) {
            rows.add(fail("The capsule did not verify isolation, all selected assertions and cleanup."));
        }
        return List.copyOf(rows);
    }

    private static boolean toolingUnavailable(String detail) {
        String lower = detail.toLowerCase(Locale.ROOT);
        return lower.contains("no such image") || lower.contains("error during connect")
                || lower.contains("permission denied while trying to connect to the docker api")
                || lower.contains("cannot connect to the docker daemon") || lower.contains("failed to connect to the docker api")
                || lower.contains("use docker linux containers") || lower.contains("use a local docker")
                || (lower.contains("no such file or directory") && lower.contains("docker"))
                || lower.contains("[winerror 2]");
    }

    static Path installedScript() {
        // Resolve relative to the installed Java engine, never relative to the reviewed project's cwd.
        Path at;
        try { at = Path.of(CapsuleChecks.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize(); }
        catch (Exception unavailable) { return null; }
        for (int i=0; at!=null && i<10; i++, at=at.getParent()) {
            Path script = at.resolve("sandbox/capsule.py");
            if (Files.isRegularFile(at.resolve("puppy/pom.xml"), LinkOption.NOFOLLOW_LINKS)
                    && Files.isRegularFile(script, LinkOption.NOFOLLOW_LINKS)) return script;
        }
        return null;
    }

    private static TestResult skip(String detail) { return new TestResult("skip","Isolated API capsule",true,detail,0); }
    private static TestResult fail(String detail) { return new TestResult("setup","Isolated API capsule",false,detail,0); }
    private static void require(boolean test,String message) { if (!test) throw new IllegalArgumentException(message); }
}
