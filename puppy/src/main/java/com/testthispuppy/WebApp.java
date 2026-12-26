package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * TestThisPuppy in the browser (Ken, 2026-11-19): a small web server on this computer, with a page that runs the
 * quick check. Nothing is uploaded anywhere; the server only answers this computer unless phone mode is on.
 *
 *   web                 http://127.0.0.1:7777, this computer only
 *   web --phone         also answers phones and tablets on the same Wi-Fi, after a 6-digit PIN shown here
 *   web --port 8080     another port
 *
 * Safety, because a check can run code:
 *   - every request except the page itself needs a secret token. This computer gets it in the address it opens
 *     (after the #, which a browser never sends to other sites); a phone gets it by typing the PIN.
 *   - the Host header must be this computer's own address, so a web page elsewhere cannot reach the server by
 *     pointing a domain name at 127.0.0.1.
 *   - five wrong PINs and phone sign-in is locked until the server restarts.
 *   - one check at a time; report files are served by name from a fixed list only.
 */
public final class WebApp {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path RUNS = Path.of(System.getProperty("ttp.web.runs",
            Path.of(System.getProperty("user.home"), ".testthispuppy", "web-runs").toString()));
    // In the order the page shows them: the full report first.
    private static final List<String> REPORT_FILES = List.of("report.html", "code-fixes.md", "css-fixes.md", "source-quality.md", "browser-map.json", "report.json");
    private static final Set<String> LEVELS = Set.of("quick", "standard", "thorough");
    private static final int MAX_PIN_TRIES = 5;

    private final String token = randomHex(16);
    private final String pin;
    private final Set<String> allowedHosts;
    private final AtomicInteger wrongPins = new AtomicInteger();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    private volatile Run current;
    private final LocalEditSessions editor = new LocalEditSessions();
    private final WebDebugSession debugger = new WebDebugSession();
    private final java.util.concurrent.atomic.AtomicBoolean pickerOpen = new java.util.concurrent.atomic.AtomicBoolean();

    /** One check: its id, its folder, its live log, and how it ended. */
    static final class Run {
        final String id;
        final Path folder;
        final String label;
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final List<ObjectNode> events = Collections.synchronizedList(new ArrayList<>());
        final List<ObjectNode> rows = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, WebRunChecks.Finding> fixes = new ConcurrentHashMap<>();
        final WebRunChecks.Request request;
        ObjectNode configuration;
        JsonNode baseline;
        volatile boolean done;
        volatile int exitCode = -1;

        Run(String id, Path folder, String label, WebRunChecks.Request request) {
            this.id = id;
            this.folder = folder;
            this.label = label;
            this.request = request;
        }
    }

    private WebApp(boolean phone, Set<String> allowedHosts) {
        this.pin = phone ? String.format("%06d", new SecureRandom().nextInt(1_000_000)) : null;
        this.allowedHosts = allowedHosts;
    }

    /** Starts the server and keeps it running until the window is closed or Ctrl+C. */
    public static void run(String[] args) throws Exception {
        Map<String, String> options = QuickCheck.options(withFirst(args));
        boolean phone = options.containsKey("phone");
        int port = Integer.parseInt(options.getOrDefault("port", "7777"));
        String lan = phone ? lanAddress() : null;
        Set<String> hosts = new java.util.HashSet<>(Set.of("127.0.0.1:" + port, "localhost:" + port));
        if (lan != null) {
            hosts.add(lan + ":" + port);
        }
        WebApp app = new WebApp(phone, hosts); 
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { app.debugger.close(); } catch (Exception ignored) {}
        }, "testthispuppy-debug-cleanup"));
        Files.createDirectories(RUNS);
        HttpServer server = HttpServer.create(new InetSocketAddress(phone ? "0.0.0.0" : "127.0.0.1", port), 0);
        server.createContext("/", app::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        String local = "http://127.0.0.1:" + port + "/#" + app.token;
        System.out.println();
        System.out.println("  TestThisPuppy is running. Open: " + local);
        if (phone) {
            System.out.println("  Phone or tablet on the same Wi-Fi: http://" + (lan == null ? "<this computer's address>" : lan) + ":" + port
                    + "   PIN: " + app.pin);
        }
        System.out.println("  Close this window (or Ctrl+C) to stop it.");
        if (!options.containsKey("no-open")) {        // --no-open: for automated tests
            openBrowser(local);
        }
        Thread.currentThread().join();
    }

    private static String[] withFirst(String[] args) {
        String[] all = new String[args.length + 1];
        all[0] = "web";
        System.arraycopy(args, 0, all, 1, args.length);
        return all;
    }

    // ── Requests ────────────────────────────────────────────────────────────────────────────────

    private void handle(HttpExchange ex) throws IOException {
        try {
            String host = ex.getRequestHeaders().getFirst("Host");
            if (host == null || !allowedHosts.contains(host.toLowerCase(java.util.Locale.ROOT))) {
                send(ex, 403, "text/plain", "Not this address.");
                return;
            }
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            if (path.equals("/") && method.equals("GET")) {
                sendPage(ex);
            } else if (method.equals("GET") && Set.of("/puppy-happy-sheet.png", "/puppy-sad-sheet.png", "/puppy-inspect-props.svg", "/puppy-repair-props.svg", "/puppy-inspect-sheet.png", "/puppy-repair-sheet.png").contains(path)) {
                sendSprite(ex, path);
            } else if (path.equals("/api/login") && method.equals("POST")) {
                login(ex);
            } else if (!authorised(ex)) {
                send(ex, 401, "application/json", "{\"error\":\"sign in first\"}");
            } else if (path.equals("/api/info") && method.equals("GET")) {
                sendJson(ex, 200, JSON.createObjectNode().put("busy", current != null && !current.done).put("phone", pin != null));
            } else if (path.equals("/api/ai-directive") && method.equals("GET")) {
                sendJson(ex, 200, JSON.createObjectNode().put("directive", aiDirective()));
            } else if (path.equals("/api/run") && method.equals("POST")) {
                startRun(ex);
            } else if (path.equals("/api/runs") && method.equals("GET")) {
                listRuns(ex);
            } else if (path.equals("/api/example") && method.equals("GET")) {
                var sample = ExampleProject.sampleRoot();
                if (sample.isEmpty()) {
                    sendJson(ex, 404, JSON.createObjectNode().put("error", "The bundled sample is not installed with this checkout."));
                } else {
                    Path root = sample.get();
                    sendJson(ex, 200, JSON.createObjectNode().put("buggy", root.resolve("buggy-app").toString())
                            .put("passing", root.resolve("passing-app").toString()));
                }
            } else if (path.equals("/api/pick") && method.equals("POST")) {
                pickSource(ex);
            } else if (path.equals("/api/dirs") && method.equals("GET")) {
                listDirs(ex);
            } else if (path.equals("/api/debug/start") && method.equals("POST")) {
                startDebug(ex);
            } else if (path.equals("/api/debug/state") && method.equals("GET")) {
                if (localDebugAccess(ex)) sendJson(ex, 200, debugger.state());
            } else if (path.equals("/api/debug/control") && method.equals("POST")) {
                controlDebug(ex);
            } else if (path.equals("/api/editor/open") && method.equals("POST")) {
                localEditor(ex, false);
            } else if (path.equals("/api/editor/save") && method.equals("POST")) {
                localEditor(ex, true);
            } else if (path.startsWith("/api/run/") && path.endsWith("/edit-source") && method.equals("POST")) {
                String id = path.substring("/api/run/".length(), path.length() - "/edit-source".length());
                editRunSource(ex, id);
            } else if (path.startsWith("/api/run/") && path.endsWith("/open-source") && method.equals("POST")) {
                String id = path.substring("/api/run/".length(), path.length() - "/open-source".length());
                openRunSource(ex, id);
            } else if (path.startsWith("/api/run/") && method.equals("POST")
                    && (path.endsWith("/fix-preview") || path.endsWith("/fix-all"))) {
                boolean preview = path.endsWith("/fix-preview");
                String suffix = preview ? "/fix-preview" : "/fix-all";
                String id = path.substring("/api/run/".length(), path.length() - suffix.length());
                fixBatch(ex, id, preview);
            } else if (path.startsWith("/api/run/") && path.endsWith("/fix") && method.equals("POST")) {
                String id = path.substring("/api/run/".length(), path.length() - "/fix".length());
                fixRun(ex, id);
            } else if (path.startsWith("/api/run/") && method.equals("GET")) {
                runDetail(ex, path.substring("/api/run/".length()));
            } else {
                send(ex, 404, "text/plain", "Not found.");
            }
        } catch (Exception e) {
            send(ex, 500, "application/json", JSON.createObjectNode().put("error", String.valueOf(e.getMessage())).toString());
        } finally {
            ex.close();
        }
    }

    /** The token comes in a header from the page, or in ?t= on report links (a link cannot carry a header). */
    private boolean authorised(HttpExchange ex) {
        String header = ex.getRequestHeaders().getFirst("X-Puppy-Token");
        String query = queryParam(ex, "t");
        return token.equals(header) || token.equals(query);
    }

    private void login(HttpExchange ex) throws IOException {
        if (pin == null || wrongPins.get() >= MAX_PIN_TRIES) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", pin == null ? "phone mode is off" : "too many wrong PINs: restart TestThisPuppy"));
            return;
        }
        String given = JSON.readTree(readBody(ex)).path("pin").asText("");
        if (!pin.equals(given)) {
            int tries = wrongPins.incrementAndGet();
            sendJson(ex, 401, JSON.createObjectNode().put("error", "wrong PIN (" + (MAX_PIN_TRIES - tries) + " tries left)"));
            return;
        }
        sendJson(ex, 200, JSON.createObjectNode().put("token", token));
    }

    // ── Running a check ─────────────────────────────────────────────────────────────────────────

    private synchronized void startRun(HttpExchange ex) throws IOException {
        if (debugActive()) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Finish or stop the active debugger before running checks."));
            return;
        }
        if (current != null && !current.done) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "a check is already running"));
            return;
        }
        JsonNode req;
        try {
            req = JSON.readTree(readBody(ex));
            if (req == null || !req.isObject()) throw new IllegalArgumentException("expected an object");
        } catch (IOException | IllegalArgumentException error) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "provide a valid JSON run request"));
            return;
        }
        Run run;
        try {
            run = prepareRun(req, RUNS);
        } catch (IllegalArgumentException bad) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", bad.getMessage()));
            return;
        }
        runs.put(run.id, run);
        current = run;
        worker.submit(() -> execute(run));
        sendJson(ex, 200, JSON.createObjectNode().put("id", run.id));
    }

    /** Shared preflight and run creation for the GUI and the noninteractive entry point. */
    static Run prepareRun(JsonNode req, Path runRoot) throws IOException {
        String id = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + randomHex(4);
        Path folder = runRoot.resolve(id);
        WebRunChecks.Request selection;
        Path snippet = null;
        if ("snippet".equals(req.path("kind").asText())) {
            String text = req.path("code").asText("");
            if (text.replace("\uFEFF", "").isBlank()) throw new IllegalArgumentException("No code to test.");
            if (text.length() > 512 * 1024) throw new IllegalArgumentException("paste up to 512 Ki characters of code");
            String ext = switch (req.path("language").asText("java")) {
                case "java" -> ".java";
                case "javascript" -> ".js";
                case "css" -> ".css";
                case "html" -> ".html";
                case "typescript" -> ".ts";
                case "python" -> ".py";
                case "csharp", "dotnet" -> ".cs";
                case "sql", "postgresql" -> ".sql";
                case "json" -> ".json";
                case "xml" -> ".xml";
                default -> throw new IllegalArgumentException("select a recognized source language");
            };
            snippet = folder.resolve("snippet" + ext);
        }
        selection = WebRunChecks.request(req, snippet);
        WebRunChecks.requireCode(selection, req.path("code").asText(""));
        if ("project".equals(selection.kind()) && !selection.trust()
                && selection.checks().stream().anyMatch(Set.of("unit", "mutation", "module", "browser", "browser-map", "api", "capsule")::contains))
            throw new IllegalArgumentException("Project tests or toolchain checks are selected. Review the folder and check Trust, or explicitly uncheck execution checks to run source-only analysis.");
        JsonNode baseline = null;
        if (selection.checks().contains("regression")) {
            Path saved = runRoot.resolve(selection.baselineId()).resolve("workflow.json");
            if (!Files.isRegularFile(saved, java.nio.file.LinkOption.NOFOLLOW_LINKS) || Files.size(saved) > 16L * 1024 * 1024)
                throw new IllegalArgumentException("Baseline not found. First run the chosen checks and use that completed passing run ID.");
            baseline = JSON.readTree(saved.toFile());
            if (baseline instanceof ObjectNode object) object.put("evidenceArtifactsVerified", RegressionComparison.verifiedArtifacts(object, saved.getParent()));
            if (baseline == null || !baseline.path("done").asBoolean() || !baseline.path("id").asText().equals(selection.baselineId()))
                throw new IllegalArgumentException("Baseline is incomplete or invalid.");
        }
        Files.createDirectories(runRoot);
        Files.createDirectory(folder);
        if (snippet != null) Files.writeString(snippet, req.path("code").asText(), StandardCharsets.UTF_8);
        Run run = new Run(id, folder, label(req), selection);
        run.configuration = RegressionProfile.configuration(selection, run.label, req);
        run.baseline = baseline;
        Files.writeString(folder.resolve("label.txt"), run.label);
        return run;
    }

    /**
     * The quick check's arguments, built from the form. Every value is checked here; the arguments go to the
     * check as a list, never through a command line, so nothing typed can become an extra option or command.
     */
    static List<String> argsFor(JsonNode req, Path folder) throws IOException {
        String kind = req.path("kind").asText();
        List<String> args = new ArrayList<>();
        switch (kind) {
            case "snippet" -> {
                String code = req.path("code").asText("");
                if (code.isBlank()) {
                    throw new IllegalArgumentException("paste some code first");
                }
                String language = req.path("language").asText("java");
                String ext = switch (language) {
                    case "java" -> ".java";
                    case "javascript" -> ".js";
                    case "css" -> ".css";
                    default -> throw new IllegalArgumentException("language must be java, javascript or css");
                };
                Path file = folder.resolve("snippet" + ext);
                Files.writeString(file, code, StandardCharsets.UTF_8);
                args.add("code:" + file);
            }
            case "project" -> {
                Path dir = Path.of(req.path("target").asText("")).toAbsolutePath().normalize();
                if (!Files.isDirectory(dir)) {
                    throw new IllegalArgumentException("that folder does not exist: " + dir);
                }
                args.add(dir.toString());
            }
            case "repository" -> {
                String url = req.path("target").asText("").trim();
                if (!url.matches("(?i)^(https://|git@)[\\w.@:/~-]+$")) {
                    throw new IllegalArgumentException("a Git address starts with https:// or git@");
                }
                args.add("repo:" + url);
                if (req.path("trust").asBoolean(false)) {
                    args.add("--trust");
                }
            }
            case "site" -> {
                String url = req.path("target").asText("").trim();
                if (!url.matches("(?i)^https?://\\S+$")) {
                    throw new IllegalArgumentException("a site address starts with http:// or https://");
                }
                args.add("site:" + url);
                if (req.path("plan").asBoolean(false)) {
                    String copy = req.path("copy").asText("http://localhost:8080").trim();
                    if (!copy.matches("(?i)^https?://\\S+$")) {
                        throw new IllegalArgumentException("the copy's address starts with http:// or https://");
                    }
                    args.add("--plan");
                    args.add("--copy");
                    args.add(copy);
                }
            }
            default -> throw new IllegalArgumentException("choose what to test");
        }
        String level = req.path("level").asText("standard");
        if (!LEVELS.contains(level)) {
            throw new IllegalArgumentException("level must be quick, standard or thorough");
        }
        args.add("--level");
        args.add(level);
        if (req.path("noTests").asBoolean(false)) {
            args.add("--no-tests");
        }
        if (req.path("noMutation").asBoolean(false)) {
            args.add("--no-mutation");
        }
        args.add("--out");
        args.add(folder.toString());
        return args;
    }

    private static String label(JsonNode req) {
        String kind = req.path("kind").asText();
        return switch (kind) {
            case "snippet" -> "Pasted " + req.path("language").asText("java") + " code";
            case "project" -> "Folder " + req.path("target").asText();
            case "file" -> "File " + req.path("target").asText();
            case "repository" -> "Repository " + req.path("target").asText();
            default -> "Site " + req.path("target").asText();
        };
    }

    static void execute(Run run) {
        var combined = new ArrayList<TestResult>();
        try {
            for (int attempt = 1; attempt <= run.request.repeat(); attempt++) {
                var attemptRows = new ArrayList<TestResult>();
                for (String check : run.request.checks()) {
                    if ("expected".equals(check) || "regression".equals(check)) continue;
                    String name = checkLabel(check);
                    event(run, "start", name, check, attempt, "Running selected check.");
                    run.log.add("Run " + attempt + ": " + name);
                    Path out = run.folder.resolve("attempt-" + attempt).resolve(check);
                    WebRunChecks.Batch result;
                    try {
                        result = WebRunChecks.run(run.request, check, out);
                    } catch (Exception e) {
                        result = new WebRunChecks.Batch(List.of(new TestResult(check, name, false,
                                "Check could not finish: " + String.valueOf(e.getMessage()), 0)), List.of());
                    }
                    if (result.results().isEmpty()) result = new WebRunChecks.Batch(
                            List.of(new TestResult("skip", name, true, "Selected check produced no verdict evidence.", 0)),
                            result.findings());
                    long failed = result.results().stream().filter(item -> !item.passed()).count();
                    var locations = failed == 0 ? List.<WebFailureLocations.Location>of()
                            : WebFailureLocations.inspect(run.request.source(), check, out);
                    boolean unambiguous = failed == 1 && locations.size() == 1;
                    for (var item : result.results()) {
                        appendVerdict(run, item, check, attempt, !item.passed() && unambiguous ? locations.getFirst() : null);
                        attemptRows.add(item);
                    }
                    for (var finding : result.findings()) appendFinding(run, finding, check, attempt);
                    if (!unambiguous) {
                        for (var location : locations) appendLocation(run, location, check, attempt);
                    }
                    for (String nameOfReport : List.of("source-quality.md", "code-fixes.md", "browser-map.json")) {
                        Path detail = out.resolve(nameOfReport);
                        if (Files.isRegularFile(detail)) Files.copy(detail, run.folder.resolve(nameOfReport),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                }
                combined.addAll(attemptRows);
                if (run.request.checks().contains("expected")) {
                    event(run, "start", "Expected result", "expected", attempt, "Checking recorded outcomes.");
                    TestResult assertion = WebExpectedResult.check(attemptRows, run.request.expected());
                    appendVerdict(run, assertion, "expected", attempt, null);
                    combined.add(assertion);
                }
            }
            if (run.request.checks().contains("regression")) {
                event(run,"start","Regression comparison","regression",1,"Comparing against verified prior settings and results.");
                ObjectNode current = snapshot(run);
                current.put("evidenceArtifactsVerified", RegressionComparison.verifiedArtifacts(current, run.folder));
                current.put("done",true).put("exitCode",combined.stream().allMatch(TestResult::passed) ? 0 : 1);
                TestResult comparison = RegressionComparison.compare(run.baseline,current);
                appendVerdict(run,comparison,"regression",1,null);
                combined.add(comparison);
            }
            List<ObjectNode> evidence;
            synchronized (run.rows) { evidence = run.rows.stream().map(ObjectNode::deepCopy).toList(); }
            Reporter.write(combined, run.folder.resolve("report.json"), evidence);
            Reporter.writeHtml(combined, run.folder.resolve("report.html"), evidence);
            run.exitCode = combined.stream().anyMatch(r -> !r.passed()) ? 1 : 0;
        } catch (Exception e) {
            run.log.add("TestThisPuppy stopped with an error: " + e);
            run.exitCode = 2;
        } finally {
            run.done = true;
            try {
                Files.writeString(run.folder.resolve("workflow.json"), JSON.writeValueAsString(snapshot(run)), StandardCharsets.UTF_8);
            } catch (IOException ignored) { /* reports are still available */ }
        }
    }

    private static String status(TestResult item) {
        return !item.passed() ? "fail" : item.kind().equals("review") ? "review" : item.kind().equals("skip")
                || java.util.Set.of(ExecutionEvidence.VerificationStatus.UNVERIFIED, ExecutionEvidence.VerificationStatus.INCOMPLETE).contains(item.executionEvidence().verificationStatus())
                ? "skip" : "pass";
    }

    private static String checkLabel(String check) {
        return switch (check) {
            case "code" -> "Source check";
            case "sast" -> "Java static application security testing";
            case "quality" -> "Source quality and formatting";
            case "libraries" -> "Dependency advisories";
            case "unit" -> "Unit tests";
            case "mutation" -> "Mutation test";
            case "module" -> "Language module";
            case "browser" -> "Selenium browser workflow";
            case "browser-map" -> "Selenium DOM form/control map";
            case "api" -> "HTTP API contract tests";
            case "capsule" -> "Isolated integration and mock service tests";
            case "regression" -> "Regression test";
            default -> check;
        };
    }

    private static void event(Run run, String phase, String name, String check, int attempt, String detail) {
        synchronized (run.events) {
            run.events.add(JSON.createObjectNode().put("index", run.events.size()).put("phase", phase)
                    .put("name", name).put("check", check).put("attempt", attempt).put("detail", detail));
        }
    }

    private static void appendVerdict(Run run, TestResult item, String check, int attempt,
                                      WebFailureLocations.Location location) {
        String outcome = status(item);
        synchronized (run.rows) {
            run.rows.add(withLocation(JSON.createObjectNode().put("index", run.rows.size()).put("kind", item.kind())
                    .put("check", check).put("name", item.name()).put("status", outcome).put("detail", item.detail())
                    .put("millis", item.millis()).put("attempt", attempt).put("canFix", false)
                    .set("executionEvidence", item.executionEvidence().json()), location));
        }
        event(run, outcome, item.name(), check, attempt, item.detail());
    }

    private static ObjectNode withLocation(ObjectNode row, WebFailureLocations.Location location) {
        if (location != null) {
            row.put("source", location.source()).put("line", location.line()).put("locationKind", location.locationKind());
            if (location.column() > 0) row.put("column", location.column());
        }
        return row;
    }

    private static void appendLocation(Run run, WebFailureLocations.Location location, String check, int attempt) {
        synchronized (run.rows) {
            run.rows.add(withLocation(JSON.createObjectNode().put("index", run.rows.size()).put("kind", "finding")
                    .put("check", check).put("name", location.label()).put("status", "fail").put("detail", location.detail())
                    .put("millis", 0).put("attempt", attempt).put("canFix", false), location));
        }
    }

    private static void appendFinding(Run run, WebRunChecks.Finding item, String check, int attempt) {
        synchronized (run.rows) {
            int index = run.rows.size();
            ObjectNode row = JSON.createObjectNode().put("index", index).put("kind", "finding").put("check", check)
                    .put("name", item.name()).put("status", item.error() ? "fail" : item.edit() != null ? "repair" : "review")
                    .put("detail", item.error() || item.edit() != null ? item.detail() : "Ambiguous - check code. " + item.detail())
                    .put("millis", 0).put("attempt", attempt).put("canFix", item.edit() != null);
            if (!item.source().isBlank()) row.put("source", item.source());
            if (item.line() > 0) {
                row.put("line", item.line());
                if (!item.source().isBlank()) row.put("locationKind", "source-diagnostic");
            }
            run.rows.add(row);
            if (item.edit() != null) run.fixes.put(index, item);
        }
    }

    static ObjectNode snapshot(Run run) {
        ObjectNode out = JSON.createObjectNode().put("id", run.id).put("label", run.label)
                .put("done", run.done).put("exitCode", run.exitCode).put("expected", run.request.expected())
                .put("repeat", run.request.repeat());
        if (run.configuration != null) out.set("configuration",run.configuration);
        if (!run.request.baselineId().isEmpty()) out.put("baselineId",run.request.baselineId());
        ArrayNode rows = out.putArray("rows");
        synchronized (run.rows) {
            run.rows.forEach(row -> rows.add(row.deepCopy()));
        }
        ArrayNode events = out.putArray("events");
        synchronized (run.events) {
            run.events.forEach(event -> events.add(event.deepCopy()));
        }
        int passed = 0, failed = 0, skipped = 0, review = 0;
        for (JsonNode row : rows) {
            if ("finding".equals(row.path("kind").asText())) continue;
            switch (row.path("status").asText()) {
                case "pass" -> passed++;
                case "fail" -> failed++;
                case "skip" -> skipped++;
                case "review" -> review++;
            }
        }
        out.put("passed", passed).put("failed", failed).put("skipped", skipped).put("review", review);
        return HeadlessRun.verdict(out, run.request.kind(), run.done, run.exitCode);
    }

    private synchronized void fixRun(HttpExchange ex, String id) throws IOException {
        if (debugActive()) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Stop the debugger before changing source."));
            return;
        }
        Run run = runs.get(id);
        if (run == null || !run.done || current != null && !current.done) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "the reviewed run is unavailable or a check is still in progress"));
            return;
        }
        if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", "safe edits are available only from this computer"));
            return;
        }
        JsonNode body;
        try {
            body = JSON.readTree(readBody(ex));
            if (body == null || !body.path("index").isIntegralNumber() || !body.path("index").canConvertToInt()) {
                throw new IllegalArgumentException("choose a valid issue index");
            }
        } catch (IOException | IllegalArgumentException invalid) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "choose a valid issue index"));
            return;
        }
        var selected = run.fixes.get(body.path("index").intValue());
        if (selected == null || !Set.of("snippet", "file", "project").contains(run.request.kind())) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "no reviewed safe edit for that issue"));
            return;
        }
        try {
            var target = verifiedTarget(run, selected);
            SourceQuality.applyLine(target, selected.edit(), selected.line());
        } catch (IOException changed) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "source changed or cannot be edited safely; review and run the checks again"));
            return;
        }
        invalidateEdits(run, selected.edit().path());
        ObjectNode answer = JSON.createObjectNode().put("message", "Applied only the verified line repair. Run the same checks again to verify.");
        if ("snippet".equals(run.request.kind())) answer.put("code", Files.readString(run.request.source()));
        sendJson(ex, 200, answer);
    }

    private void openRunSource(HttpExchange ex, String id) throws IOException {
        reportSource(ex, id, false);
    }

    private void editRunSource(HttpExchange ex, String id) throws IOException {
        reportSource(ex, id, true);
    }

    private void reportSource(HttpExchange ex, String id, boolean internal) throws IOException {
        if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", "Open source is available only from this computer."));
            return;
        }
        Run run = runs.get(id);
        if (run == null || !Set.of("project", "file").contains(run.request.kind())) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Open source requires a current local project or file report."));
            return;
        }
        int index;
        try {
            JsonNode body = JSON.readTree(readBody(ex));
            JsonNode selected = body == null ? null : body.path("index");
            if (selected == null || !selected.isIntegralNumber() || !selected.canConvertToInt() || selected.intValue() < 0) {
                throw new IOException("Invalid issue index.");
            }
            index = selected.intValue();
        } catch (IOException invalid) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "Choose a valid issue index."));
            return;
        }
        ObjectNode row;
        synchronized (run.rows) {
            row = index < run.rows.size() ? run.rows.get(index).deepCopy() : null;
        }
        if (row == null || row.path("index").asInt(-1) != index || row.path("source").asText().isBlank()
                || row.path("line").asInt() < 1) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "No verified source location is available for this issue."));
            return;
        }
        try {
            String path = row.path("source").asText();
            int line = row.path("line").asInt();
            int column = row.path("column").asInt(0);
            if (internal) {
                sendJson(ex, 200, JSON.valueToTree(editor.open(Path.of(path), run.request.source(), line, column)));
            } else {
                String message = WebSourceEditor.open(run.request.source(), path, line, column);
                sendJson(ex, 200, JSON.createObjectNode().put("message", message));
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", String.valueOf(unavailable.getMessage())));
        }
    }

    private boolean debugActive() {
        return Set.of("starting", "running", "paused").contains(debugger.state().path("status").asText(""));
    }

    private boolean localDebugAccess(HttpExchange ex) throws IOException {
        if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()
                || !token.equals(ex.getRequestHeaders().getFirst("X-Puppy-Token"))) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", "Runtime debugging is available only from the signed-in local app."));
            return false;
        }
        return true;
    }

    private synchronized void startDebug(HttpExchange ex) throws IOException {
        if (!localDebugAccess(ex)) return;
        if (debugActive() || current != null && !current.done) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Finish or stop the current run first."));
            return;
        }
        try {
            JsonNode req = JSON.readTree(readBody(ex));
            if (req == null || !req.path("trust").isBoolean() || !req.path("trust").asBoolean()
                    || !req.path("line").isIntegralNumber() || !req.path("line").canConvertToInt()
                    || req.path("line").asInt() < 1 || !Set.of("script", "test").contains(req.path("mode").asText("")))
                throw new IllegalArgumentException("Choose a breakpoint, a Node run mode, and explicitly trust the selected local code.");
            var selected = editor.target(req.path("id").asText(""));
            sendJson(ex, 200, debugger.start(selected.root(), selected.path(), req.path("line").asInt(), req.path("mode").asText()));
        } catch (IOException | IllegalArgumentException e) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", String.valueOf(e.getMessage())));
        }
    }

    private synchronized void controlDebug(HttpExchange ex) throws IOException {
        if (!localDebugAccess(ex)) return;
        try {
            JsonNode req = JSON.readTree(readBody(ex));
            String action = req == null ? "" : req.path("action").asText("");
            if (!Set.of("resume", "stepOver", "stepInto", "stop").contains(action))
                throw new IllegalArgumentException("Choose a debugger action.");
            sendJson(ex, 200, debugger.control(action));
        } catch (IOException | IllegalArgumentException e) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", String.valueOf(e.getMessage())));
        }
    }

    private synchronized void localEditor(HttpExchange ex, boolean save) throws IOException {
        if (save && debugActive()) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Stop the debugger before saving source."));
            return;
        }
        if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", "The source editor is available only from this computer."));
            return;
        }
        if (save && current != null && !current.done) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Wait for the active test run before saving."));
            return;
        }
        JsonNode body;
        try {
            body = JSON.readTree(readBody(ex));
            if (body == null || !body.isObject()) throw new IOException("Invalid editor request.");
            if (save && (!body.path("id").isTextual() || !body.path("version").isTextual() || !body.path("content").isTextual())
                    || !save && (!body.path("path").isTextual() || body.path("path").asText().isBlank()
                    || body.hasNonNull("root") && !body.path("root").isTextual())) {
                throw new IOException("Invalid editor request.");
            }
        } catch (IOException invalid) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "Provide a file path, or the editor session, version, and content to save."));
            return;
        }
        try {
            LocalEditSessions.View result;
            if (save) {
                result = editor.save(body.path("id").asText(), body.path("version").asText(), body.path("content").asText());
            } else {
                String root = body.path("root").asText("");
                Path scope = root.isBlank() ? null : Path.of(root);
                if (scope != null && (!scope.isAbsolute() || !Files.isDirectory(scope))) {
                    throw new IOException("Choose an existing absolute project folder.");
                }
                result = editor.open(Path.of(body.path("path").asText()), scope, 1, 1);
            }
            sendJson(ex, 200, JSON.valueToTree(result));
        } catch (IOException | IllegalArgumentException unavailable) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", String.valueOf(unavailable.getMessage())));
        }
    }

    private record FixItem(WebRunChecks.Finding candidate, ObjectNode result) {}

    private synchronized void fixBatch(HttpExchange ex, String id, boolean preview) throws IOException {
        if (!preview && debugActive()) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "Stop the debugger before changing source."));
            return;
        }
        if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", "safe edits are available only from this computer"));
            return;
        }
        Run run = runs.get(id);
        if (run == null || !run.done || current != null && !current.done) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "the reviewed run is unavailable or a check is still in progress"));
            return;
        }
        Set<Integer> indices = new java.util.LinkedHashSet<>();
        try {
            JsonNode body = JSON.readTree(readBody(ex));
            JsonNode selection = body == null ? null : body.path("indices");
            if (selection == null || !selection.isArray() || selection.isEmpty() || selection.size() > 1000) {
                throw new IOException("Invalid selection.");
            }
            for (JsonNode index : selection) {
                if (!index.isIntegralNumber() || !index.canConvertToInt() || index.intValue() < 0) {
                    throw new IOException("Invalid issue index.");
                }
                indices.add(index.intValue());
            }
        } catch (IOException invalid) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "choose 1 to 1000 valid issue indices"));
            return;
        }

        ObjectNode answer = JSON.createObjectNode();
        ArrayNode items = answer.putArray("items");
        var groups = new java.util.LinkedHashMap<Path, List<FixItem>>();
        int skipped = 0;
        int applied = 0;
        for (int index : indices) {
            ObjectNode item = items.addObject().put("index", index);
            var candidate = run.fixes.get(index);
            if (candidate == null) {
                item.put("status", "skipped").put("message", "No current safe edit for this issue; rerun the checks.");
                skipped++;
                continue;
            }
            item.put("name", candidate.name()).put("detail", candidate.detail())
                    .put("source", candidate.source()).put("line", candidate.line());
            groups.computeIfAbsent(candidate.edit().path(), key -> new ArrayList<>()).add(new FixItem(candidate, item));
        }
        for (var group : groups.entrySet()) {
            var changes = group.getValue();
            var edit = changes.getFirst().candidate().edit();
            Set<Integer> lines = new java.util.LinkedHashSet<>();
            try {
                Path root = verifiedTarget(run, changes.getFirst().candidate());
                for (var item : changes) {
                    var candidate = item.candidate();
                    if (!candidate.edit().equals(edit) || !candidate.reviewedPath().equals(changes.getFirst().candidate().reviewedPath())
                            || !edit.lines().contains(candidate.line())) {
                        throw new IOException("Inconsistent saved source snapshot.");
                    }
                    lines.add(candidate.line());
                }
                if (preview) {
                    var previews = SourceQuality.previewLines(root, edit, lines);
                    for (var item : changes) {
                        var diff = previews.get(item.candidate().line());
                        item.result().put("status", "ready").put("message", "Verified line repair.")
                                .put("before", fixFragment(diff.before())).put("after", fixFragment(diff.after()));
                    }
                } else {
                    String code = SourceQuality.applyLines(root, edit, lines);
                    if ("snippet".equals(run.request.kind())) answer.put("code", code);
                    invalidateEdits(run, group.getKey());
                    applied += lines.size();
                    Set<Integer> counted = new java.util.HashSet<>();
                    for (var item : changes) {
                        boolean first = counted.add(item.candidate().line());
                        item.result().put("status", "applied").put("message",
                                first ? "Applied the verified line repair." : "Already included in the same line change.");
                        if (!first) item.result().put("duplicate", true);
                    }
                }
            } catch (IOException unsafe) {
                for (var item : changes) item.result().put("status", "skipped")
                        .put("message", "Source changed or cannot be edited safely; rerun the checks.");
                skipped += changes.size();
            }
        }
        if (!preview) answer.put("applied", applied).put("skipped", skipped)
                .put("message", "Applied " + applied + " safe line changes; skipped " + skipped + " requested issues.");
        sendJson(ex, 200, answer);
    }

    private static String fixFragment(String line) {
        return line.length() <= 512 ? line : line.substring(0, 240) + " […] " + line.substring(line.length() - 240);
    }

    private static Path verifiedTarget(Run run, WebRunChecks.Finding selected) throws IOException {
        boolean folderScope = run.request.kind().equals("project");
        Path target = selected.edit().path();
        Path authorized = run.request.source();
        Path root = folderScope ? authorized : authorized.getParent();
        if ((folderScope ? !target.startsWith(root) : !target.equals(authorized)) || selected.line() < 1
                || !target.toRealPath().equals(selected.reviewedPath())) {
            throw new IOException("Source no longer identifies the authorized input.");
        }
        for (Path p = target; p != null && p.startsWith(root); p = p.getParent()) {
            if (Files.isSymbolicLink(p)) throw new IOException("Source location is a symbolic link.");
        }
        return root;
    }

    private static void invalidateEdits(Run run, Path target) {
        Set<Integer> affected = new java.util.HashSet<>();
        run.fixes.forEach((index, candidate) -> {
            if (candidate.edit().path().equals(target)) affected.add(index);
        });
        affected.forEach(run.fixes::remove);
        synchronized (run.rows) { run.rows.stream().filter(row -> affected.contains(row.path("index").asInt()))
                .forEach(row -> row.put("canFix", false)); }
    }

    /** Splits what is printed into lines for the page, and still shows it in this window. */
    static final class LineTee extends OutputStream {
        private final List<String> lines;
        private final PrintStream echo;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        LineTee(List<String> lines, PrintStream echo) {
            this.lines = lines;
            this.echo = echo;
        }

        @Override
        public synchronized void write(int b) {
            echo.write(b);
            if (b == '\n') {
                lines.add(buffer.toString(StandardCharsets.UTF_8).replace("\r", ""));
                buffer.reset();
            } else {
                buffer.write(b);
            }
        }

        @Override
        public synchronized void flush() {
            echo.flush();
            if (buffer.size() > 0) {
                lines.add(buffer.toString(StandardCharsets.UTF_8));
                buffer.reset();
            }
        }
    }

    // ── Results ─────────────────────────────────────────────────────────────────────────────────

    private void runDetail(HttpExchange ex, String rest) throws IOException {
        String[] parts = rest.split("/", 2);
        String id = parts[0];
        if (!id.matches("\\d{8}-\\d{6}(?:-[0-9a-f]{8})?")) {
            send(ex, 404, "text/plain", "No such run.");
            return;
        }
        Path folder = RUNS.resolve(id);
        if (parts.length == 2) {                       // a report file, by name from the fixed list only
            String name = parts[1];
            Path file = folder.resolve(name);
            if (!REPORT_FILES.contains(name) || !Files.exists(file)) {
                send(ex, 404, "text/plain", "No such report.");
                return;
            }
            String type = name.endsWith(".html") ? "text/html" : name.endsWith(".json") ? "application/json" : "text/plain";
            send(ex, 200, type + "; charset=utf-8", Files.readString(file));
            return;
        }
        Run run = runs.get(id);
        int from;
        try { from = Math.max(0, Integer.parseInt(queryParamOr(ex, "from", "0"))); }
        catch (NumberFormatException bad) { from = 0; }
        Path history = folder.resolve("workflow.json");
        if (run == null && !Files.isDirectory(folder)) { send(ex, 404, "text/plain", "No such run."); return; }
        ObjectNode out = run != null ? snapshot(run) : Files.isRegularFile(history)
                ? (ObjectNode) JSON.readTree(history.toFile()) : JSON.createObjectNode().put("id", id);
        if (run == null && out.path("rows").isArray()) {
            out.path("rows").forEach(row -> ((ObjectNode) row).put("canFix", false));
        }
        if (run != null) {
            List<String> copy;
            synchronized (run.log) {
                copy = new ArrayList<>(run.log.subList(Math.min(from, run.log.size()), run.log.size()));
            }
            ArrayNode lines = out.putArray("lines");
            copy.forEach(lines::add);
            out.put("next", Math.min(from, run.log.size()) + copy.size());
        } else {
            out.put("done", true).put("next", from).putArray("lines");
        }
        addSummary(out, folder);
        sendJson(ex, 200, out);
    }

    /** Totals and failures from report.json, plus which report files exist. */
    private static void addSummary(ObjectNode out, Path folder) throws IOException {
        Path json = folder.resolve("report.json");
        if (Files.exists(json) && (!out.has("done") || out.path("done").asBoolean())) {
            JsonNode report = JSON.readTree(json.toFile());
            out.put("passed", report.path("passed").asInt()).put("failed", report.path("failed").asInt())
                    .put("skipped", report.path("skipped").asInt()).put("review",report.path("review").asInt());
            ArrayNode failures = out.putArray("failures");
            ArrayNode lookAt = out.putArray("lookAt");     // passed, but found issues below the fail line: still worth a look
            int issues = 0;
            for (JsonNode r : report.path("results")) {
                String name = r.path("name").asText();
                if ("review".equals(r.path("status").asText())) {
                    lookAt.addObject().put("name",name).put("detail",r.path("detail").asText());
                } else if (!r.path("passed").asBoolean()) {
                    var failure = failures.addObject().put("name", name).put("detail", r.path("detail").asText());
                    for (String key : List.of("source", "line", "column", "locationKind")) {
                        if (r.has(key)) failure.set(key, r.get(key));
                    }
                } else {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+) issue").matcher(name);
                    if (m.find() && Integer.parseInt(m.group(1)) > 0) {
                        issues += Integer.parseInt(m.group(1));
                        lookAt.addObject().put("name", name).put("detail", "below the fail line; see the fix list");
                    }
                }
            }
            out.put("issues", issues);
        }
        ArrayNode files = out.putArray("files");
        for (String name : REPORT_FILES) {
            if (Files.exists(folder.resolve(name))) {
                files.add(name);
            }
        }
    }

    private void listRuns(HttpExchange ex) throws IOException {
        ArrayNode list = JSON.createArrayNode();
        try (Stream<Path> dirs = Files.list(RUNS)) {
            for (Path d : dirs.filter(Files::isDirectory).sorted(Comparator.reverseOrder()).limit(20).toList()) {
                ObjectNode item = list.addObject().put("id", d.getFileName().toString());
                Path label = d.resolve("label.txt");
                item.put("label", Files.exists(label) ? Files.readString(label) : "");
                addSummary(item, d);
                Path workflow = d.resolve("workflow.json");
                if (Files.isRegularFile(workflow) && Files.size(workflow) <= 16L*1024*1024) {
                    JsonNode recorded = JSON.readTree(workflow.toFile());
                    item.put("baselineEligible",recorded.path("done").asBoolean() && recorded.path("configuration").isObject()
                            && recorded.path("passed").asInt()>0 && recorded.path("failed").asInt()==0
                            && recorded.path("skipped").asInt()==0 && recorded.path("review").asInt()==0);
                }
            }
        }
        sendJson(ex, 200, list);
    }

    /** The folders inside a folder, so a phone can pick a project folder on this computer. */
    private void pickSource(HttpExchange ex) throws IOException {
        if (!ex.getRemoteAddress().getAddress().isLoopbackAddress()
                || !token.equals(ex.getRequestHeaders().getFirst("X-Puppy-Token"))) {
            sendJson(ex, 403, JSON.createObjectNode().put("error", "Open the app on this computer to use the native picker."));
            return;
        }
        JsonNode req = JSON.readTree(readBody(ex));
        String kind = req == null ? "" : req.path("kind").asText("");
        if (!Set.of("file", "project").contains(kind)) {
            sendJson(ex, 400, JSON.createObjectNode().put("error", "Choose a file or folder."));
            return;
        }
        if (!pickerOpen.compareAndSet(false, true)) {
            sendJson(ex, 409, JSON.createObjectNode().put("error", "A file or folder picker is already open."));
            return;
        }
        try {
            var selected = NativeSourcePicker.choose(kind, req.path("initial").asText(""));
            ObjectNode reply = JSON.createObjectNode().put("cancelled", selected.isEmpty());
            selected.ifPresent(path -> reply.put("path", path.toString()));
            sendJson(ex, 200, reply);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            sendJson(ex, 500, JSON.createObjectNode().put("error", "The desktop picker could not open or complete. You can enter the path manually."));
        } finally {
            pickerOpen.set(false);
        }
    }

    private void listDirs(HttpExchange ex) throws IOException {
        String given = queryParamOr(ex, "path", System.getProperty("user.home"));
        Path dir = Path.of(given).toAbsolutePath().normalize();
        ObjectNode out = JSON.createObjectNode().put("path", dir.toString());
        out.put("parent", dir.getParent() == null ? "" : dir.getParent().toString());
        ArrayNode dirs = out.putArray("dirs"), files = out.putArray("files");
        if (Files.isDirectory(dir)) {
            try (Stream<Path> stream = Files.list(dir)) {
                var choices = stream.filter(p -> !p.getFileName().toString().startsWith("."))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString(), String.CASE_INSENSITIVE_ORDER))
                        .limit(600).toList();
                for (Path item : choices) {
                    if (Files.isDirectory(item, java.nio.file.LinkOption.NOFOLLOW_LINKS) && dirs.size() < 300) {
                        dirs.add(item.getFileName().toString());
                    } else if (Files.isRegularFile(item, java.nio.file.LinkOption.NOFOLLOW_LINKS) && files.size() < 300) {
                        files.addObject().put("name", item.getFileName().toString()).put("path", item.toString());
                    }
                }
            } catch (IOException noAccess) {
                out.put("error", "cannot open that folder");
            }
        }
        sendJson(ex, 200, out);
    }

    private void sendSprite(HttpExchange ex, String path) throws IOException {
        try (InputStream in = WebApp.class.getResourceAsStream("/web" + path)) {
            if (in == null) { send(ex, 404, "text/plain", "No such sprite."); return; }
            byte[] bytes = in.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", path.endsWith(".svg") ? "image/svg+xml" : "image/png");
            ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=3600");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
        }
    }

    // ── Small helpers ───────────────────────────────────────────────────────────────────────────

    static String aiDirective() throws IOException {
        try (InputStream in = WebApp.class.getResourceAsStream("/web/ai-directive.md")) {
            if (in == null) throw new IOException("AI directive is missing from the build.");
            String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            var install = ExampleProject.sampleRoot().map(Path::getParent).map(Path::getParent)
                    .filter(root -> Files.isRegularFile(root.resolve("ai.cmd")));
            return install.map(root -> text.replace("<TESTTHISPUPPY_INSTALL>", root.toString().replace('\\', '/')))
                    .orElse(text);
        }
    }

    private void sendPage(HttpExchange ex) throws IOException {
        try (InputStream in = WebApp.class.getResourceAsStream("/web/index.html")) {
            if (in == null) {
                send(ex, 500, "text/plain", "The page is missing from the build.");
                return;
            }
            ex.getResponseHeaders().set("Content-Security-Policy", "default-src 'self' 'unsafe-inline'; frame-ancestors 'none'");
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            send(ex, 200, "text/html; charset=utf-8", new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static void sendJson(HttpExchange ex, int status, JsonNode body) throws IOException {
        send(ex, status, "application/json", JSON.writeValueAsString(body));
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String readBody(HttpExchange ex) throws IOException {
        byte[] body = ex.getRequestBody().readNBytes(2_000_001);
        if (body.length > 2_000_000) {
            throw new IOException("request too large");
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    private static String queryParam(HttpExchange ex, String name) {
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) {
            return null;
        }
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static String queryParamOr(HttpExchange ex, String name, String fallback) {
        String v = queryParam(ex, name);
        return v == null ? fallback : v;
    }

    private static String randomHex(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return HexFormat.of().formatHex(b);
    }

    /** This computer's address on the home network (the first private IPv4 address found). */
    private static String lanAddress() throws IOException {
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) {
                continue;
            }
            for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                    return a.getHostAddress();
                }
            }
        }
        return null;
    }

    private static void openBrowser(String url) {
        try {
            String os = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT);
            if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            } else if (os.contains("mac")) {
                new ProcessBuilder("open", url).start();
            } else {
                new ProcessBuilder("xdg-open", url).start();
            }
        } catch (IOException ignored) {
            // the address is printed above; opening it by hand works the same
        }
    }
}
