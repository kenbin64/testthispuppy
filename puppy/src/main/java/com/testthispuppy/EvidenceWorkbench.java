package com.testthispuppy;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/** Local form for deterministic diagnostics; does not execute commands, use AI or send logs elsewhere. */
public final class EvidenceWorkbench {
    private static final int MAX_FORM_BYTES = 768 * 1024;
    private static final int MAX_LOG_CHARS = 128 * 1024;

    private EvidenceWorkbench() {}

    public static void main(String[] args) throws Exception {
        run(args);
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> options = new java.util.HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String key = args[i];
            String value;
            if ("--container-bind".equals(key)) {
                value = "true";
            } else if ("--db".equals(key) || "--port".equals(key)) {
                if (++i == args.length || args[i].startsWith("--")) {
                    throw new IllegalArgumentException(key + " requires a value.");
                }
                value = args[i];
            } else {
                throw new IllegalArgumentException("Unknown evidence option: " + key);
            }
            if (options.put(key.substring(2), value) != null) {
                throw new IllegalArgumentException("Duplicate evidence option: " + key);
            }
        }
        return options;
    }

    static void run(String[] args) throws Exception {
        Map<String, String> options = options(args);
        Path file = Path.of(options.getOrDefault("db",
                Path.of(System.getProperty("user.home"), ".testthispuppy", "evidence").toString()));
        int port = Integer.parseInt(options.getOrDefault("port", "7780"));
        String container = options.getOrDefault("container-bind", "false");
        if (!List.of("true", "false").contains(container)) {
            throw new IllegalArgumentException("--container-bind is a boolean switch.");
        }
        boolean containerBind = Boolean.parseBoolean(container);
        if (containerBind && !Files.isRegularFile(Path.of("/.dockerenv"))) {
            throw new IllegalArgumentException("--container-bind is available only inside Docker.");
        }
        HttpServer server = start(new EvidenceStore(file), port, containerBind);
        try {
            System.out.println("Open http://127.0.0.1:" + server.getAddress().getPort() + "/ for local diagnostics.");
            System.out.flush();
            new CountDownLatch(1).await();
        } finally {
            server.stop(0);
        }
    }

    static HttpServer start(EvidenceStore store, int port) throws IOException {
        return start(store, port, false);
    }

    private static HttpServer start(EvidenceStore store, int port, boolean containerBind) throws IOException {
        var bind = new InetSocketAddress(InetAddress.getByName(containerBind ? "0.0.0.0" : "127.0.0.1"), port);
        HttpServer server = HttpServer.create(bind, 0);
        String host = "127.0.0.1:" + server.getAddress().getPort();
        byte[] nonce = new byte[24];
        new SecureRandom().nextBytes(nonce);
        String token = HexFormat.of().formatHex(nonce);
        server.createContext("/", exchange -> handle(exchange, store, host, token));
        server.start();
        return server;
    }

    private static void handle(HttpExchange exchange, EvidenceStore store, String host, String token) throws IOException {
        try (exchange) {
            if (!host.equals(exchange.getRequestHeaders().getFirst("Host"))) {
                reply(exchange, 403, "Use the local workbench address.");
                return;
            }
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            try {
                if ("GET".equals(method) && "/".equals(path)) {
                    reply(exchange, 200, page(store, token, ""));
                } else if ("POST".equals(method) && "/analyze".equals(path)) {
                    Map<String, String> form = form(exchange, token);
                    if (form != null) analyze(exchange, store, token, form);
                } else if ("POST".equals(method) && "/import-report".equals(path)) {
                    Map<String, String> form = form(exchange, token);
                    if (form != null) {
                        store.importReport(form.getOrDefault("report", ""));
                        reply(exchange, 200, page(store, token, "<p role='status'>Report counters saved locally.</p>"));
                    }
                } else if ("POST".equals(method) && "/export".equals(path)) {
                    if (form(exchange, token) != null) {
                        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=testthispuppy-evidence.json");
                        reply(exchange, 200, store.exportRecent(), "application/json; charset=utf-8");
                    }
                } else {
                    reply(exchange, 404, "Not found.");
                }
            } catch (IllegalArgumentException e) {
                reply(exchange, 400, "Invalid form input.");
            } catch (java.sql.SQLException e) {
                reply(exchange, 500, "The local evidence database could not be accessed.");
            }
        }
    }

    private static Map<String, String> form(HttpExchange exchange, String token) throws IOException {
        String type = exchange.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].equalsIgnoreCase("application/x-www-form-urlencoded")) {
            reply(exchange, 415, "Expected a workbench form submission.");
            return null;
        }
        byte[] bytes = exchange.getRequestBody().readNBytes(MAX_FORM_BYTES + 1);
        if (bytes.length > MAX_FORM_BYTES) {
            reply(exchange, 413, "Form is too large.");
            return null;
        }
        Map<String, String> form = new java.util.HashMap<>();
        for (String field : new String(bytes, StandardCharsets.UTF_8).split("&", -1)) {
            String[] parts = field.split("=", 2);
            if (parts.length != 2 || form.put(parts[0], URLDecoder.decode(parts[1], StandardCharsets.UTF_8)) != null) {
                throw new IllegalArgumentException("Invalid form fields.");
            }
        }
        if (!token.equals(form.get("token"))) {
            reply(exchange, 403, "Open the local form before submitting.");
            return null;
        }
        return form;
    }

    private static void analyze(HttpExchange exchange, EvidenceStore store, String token, Map<String, String> form)
            throws IOException, java.sql.SQLException {
        String log = form.getOrDefault("log", "");
        if (log.isBlank() || log.length() > MAX_LOG_CHARS) {
            reply(exchange, 400, "Paste a nonempty log up to 128 Ki characters.");
            return;
        }
        List<String> extra = form.getOrDefault("redact", "").lines().filter(line -> line.length() >= 3).limit(25).toList();
        LogAnalyzer.Summary summary = LogAnalyzer.analyze(log, extra);
        if ("yes".equals(form.get("save"))) store.saveDiagnostic(summary);
        reply(exchange, 200, page(store, token, summaryHtml(summary)));
    }

    private static String summaryHtml(LogAnalyzer.Summary summary) {
        StringBuilder html = new StringBuilder("<section><h2>Current analysis</h2>");
        if (summary.clean()) html.append("<p>No recognized Java-style trace or ERROR line. This does not prove the log is clean.</p>");
        for (var finding : summary.findings()) {
            html.append("<p><strong>").append(escape(finding.rootCause())).append("</strong> (")
                    .append(finding.count()).append(")</p><pre>").append(escape(finding.where())).append("</pre>");
        }
        for (String line : summary.errorLines()) html.append("<pre>").append(escape(line)).append("</pre>");
        return html.append("</section>").toString();
    }

    private static String page(EvidenceStore store, String token, String current) throws java.sql.SQLException {
        StringBuilder history = new StringBuilder();
        for (var item : store.recent()) {
            history.append("<details><summary>").append(escape(item.title())).append(" · ")
                    .append(escape(item.date())).append("</summary><pre>")
                    .append(escape(item.json())).append("</pre></details>");
        }
        if (history.isEmpty()) history.append("<p>No saved evidence yet.</p>");
        return """
                <!doctype html><html lang="en"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>TestThisPuppy evidence workbench</title>
                <style>
                body{color:#172437;background:#f3f6fa;font:1rem system-ui,sans-serif;margin:0;padding:1rem}
                main{max-width:55rem;margin:auto}form,section,details{background:white;border:1px solid #b5bfd0;border-radius:8px;padding:1rem;margin:1rem 0}
                textarea{box-sizing:border-box;width:100%%;font:1rem monospace;color:#172437;background:white;border:1px solid #667895}
                label{display:block;margin:.5rem 0}button{margin-top:1rem;padding:.6rem 1rem;background:#125487;color:white;border:0;border-radius:5px}
                pre{white-space:pre-wrap;overflow-wrap:anywhere}.note{max-width:70ch}
                </style></head><body><main><h1>TestThisPuppy evidence workbench</h1>
                <p class="note">Analyzes Java-style stack traces and plain ERROR lines locally. No AI or external services are used.
                Remove personal data and secrets before pasting. Pattern-based redaction is not a guarantee. Nothing is saved unless selected.</p>
                <form action="/analyze" method="post" autocomplete="off">
                <input type="hidden" name="token" value="%1$s">
                <label for="log">Stack trace or log excerpt</label>
                <textarea id="log" name="log" rows="12" maxlength="131072" required></textarea>
                <label for="redact">Additional strings to hide (one per line, optional)</label>
                <textarea id="redact" name="redact" rows="2" maxlength="4096"></textarea>
                <label><input name="save" type="checkbox" value="yes"> Save only the redacted summary in the local evidence database</label>
                <button type="submit">Analyze</button></form>
                <form action="/import-report" method="post" autocomplete="off"><h2>Import a test report</h2>
                <input type="hidden" name="token" value="%1$s">
                <label for="report">Paste the report.json contents. Only validated counters are retained.</label>
                <textarea id="report" name="report" rows="6" maxlength="131072" required></textarea>
                <button type="submit">Save report counters</button></form>
                %2$s<h2>Saved evidence</h2>
                <form action="/export" method="post"><input type="hidden" name="token" value="%1$s">
                <button type="submit">Export recent saved evidence as JSON</button></form>
                %3$s</main></body></html>
                """.formatted(token, current, history);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static void reply(HttpExchange exchange, int code, String html) throws IOException {
        reply(exchange, code, html, "text/html; charset=utf-8");
    }

    private static void reply(HttpExchange exchange, int code, String html, String contentType) throws IOException {
        var headers = exchange.getResponseHeaders();
        headers.set("Content-Type", contentType);
        headers.set("Cache-Control", "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
        byte[] content = html.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(code, content.length);
        exchange.getResponseBody().write(content);
    }
}
