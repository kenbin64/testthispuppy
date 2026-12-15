package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** Read-only site checks in headless Chrome against a local site: page, headers, console, links, CSS and error pages. */
class SiteCheckTest {

    private static HttpServer site(String home, Map<String, String> responses, Map<String, String> headers) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = path.equals("/") ? home : responses.get(path);
            for (var h : headers.entrySet()) {
                exchange.getResponseHeaders().set(h.getKey(), h.getValue());
            }
            if (body == null) {
                send(exchange, 404, "text/html; charset=utf-8", "<h1>Not found</h1>");
                return;
            }
            String type = path.endsWith(".css") ? "text/css; charset=utf-8"
                    : path.endsWith(".js") ? "text/javascript; charset=utf-8" : "text/html; charset=utf-8";
            send(exchange, 200, type, body);
        });
        server.setExecutor(Executors.newFixedThreadPool(4, task -> {
            Thread thread = new Thread(task, "puppy-site-stub");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return server;
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws java.io.IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        exchange.close();
    }

    private static TestResult find(List<TestResult> results, String kind, String namePrefix) {
        return results.stream().filter(r -> r.kind().equals(kind) && r.name().startsWith(namePrefix)).findFirst()
                .orElseThrow(() -> new AssertionError("no " + kind + " result starting " + namePrefix + " in " + results));
    }

    @Test
    void readsThePageFollowsLinksChecksCssAndSecurityHeaders() throws Exception {
        String home = "<!doctype html><html><head><title>Puppy Site</title>"
                + "<link rel=\"stylesheet\" href=\"/site.css\"></head><body>"
                + "<a href=\"/ok\">ok</a><a href=\"/missing-link\">broken</a>"
                + "<a href=\"https://example.invalid/external\">external</a></body></html>";
        HttpServer server = site(home, Map.of(
                "/ok", "<p>fine</p>",
                "/site.css", "body { color: #333333; }",
                "/favicon.ico", "",
                "/puppy-no-such-page", "<h1>Sorry, nothing here</h1>"), Map.of(
                "Content-Security-Policy", "default-src 'self'",
                "X-Content-Type-Options", "nosniff",
                "Referrer-Policy", "no-referrer"));
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            List<TestResult> results = SiteCheck.check(url, 100);

            TestResult answer = find(results, "site", "the site answers:");
            assertTrue(answer.passed(), answer.detail());
            assertTrue(answer.detail().contains("status 200"), answer.detail());

            TestResult browser = find(results, "browser", "page loads in a browser:");
            assertTrue(browser.passed(), browser.detail());
            assertTrue(browser.detail().contains("Puppy Site"), browser.detail());

            TestResult console = find(results, "console", "no JavaScript errors");
            assertTrue(console.passed(), console.detail());

            TestResult links = find(results, "links", "same-site links answer");
            assertFalse(links.passed(), "the page has one broken same-site link");
            assertTrue(links.detail().contains("/missing-link (404)"), links.detail());
            assertFalse(links.detail().contains("example.invalid"), "external links are not checked");

            TestResult sheets = find(results, "css", "stylesheets load");
            assertTrue(sheets.passed(), sheets.detail());
            TestResult ownCss = find(results, "css", "the site's own CSS");
            assertTrue(ownCss.passed(), ownCss.detail());
            assertTrue(ownCss.detail().contains("0 issue(s)") || ownCss.detail().contains("none that make"), ownCss.detail());

            TestResult errorPage = find(results, "errors", "error page /puppy-no-such-page");
            assertTrue(errorPage.passed(), errorPage.detail());

            TestResult csp = find(results, "headers", "content-security-policy");
            assertTrue(csp.passed());
            assertEquals("present", csp.detail());
            assertTrue(find(results, "headers", "x-content-type-options").passed());
            assertTrue(find(results, "headers", "referrer-policy").passed());
            assertTrue(results.stream().noneMatch(r -> r.name().equals("strict-transport-security")),
                    "HSTS is only reported for an https site");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void consoleErrorsAndStackTracesFailWhileMissingHeadersRemainAdvice() throws Exception {
        String home = "<!doctype html><html><head><title>Broken</title>"
                + "<link rel=\"icon\" href=\"/favicon.ico\"></head><body>"
                + "<script>throw new Error('boom')</script></body></html>";
        HttpServer server = site(home, Map.of(
                "/favicon.ico", "",
                "/puppy-no-such-page", "<pre>java.lang.IllegalStateException: boom\n"
                        + "    at com.example.App.handle(App.java:42)</pre>"), Map.of());
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
            List<TestResult> results = SiteCheck.check(url, 100);

            assertTrue(find(results, "browser", "page loads in a browser:").passed());
            TestResult console = find(results, "console", "no JavaScript errors");
            assertFalse(console.passed(), "the script throws");
            assertTrue(console.detail().contains("error(s):"), console.detail());

            TestResult errorPage = find(results, "errors", "error page /puppy-no-such-page");
            assertFalse(errorPage.passed());
            assertTrue(errorPage.detail().contains("stack trace"), errorPage.detail());

            TestResult csp = find(results, "headers", "content-security-policy");
            assertTrue(csp.passed(), "a missing header is advice, never a failure");
            assertTrue(csp.detail().startsWith("missing (recommended:"), csp.detail());
            assertTrue(results.stream().noneMatch(r -> r.name().equals("strict-transport-security")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void anUnreachableSiteReturnsOneFailedAnswer() {
        List<TestResult> results = SiteCheck.check("http://127.0.0.1:1/", 10);
        assertEquals(1, results.size());
        assertEquals("site", results.get(0).kind());
        assertFalse(results.get(0).passed());
        assertTrue(results.get(0).detail().startsWith("no answer:"), results.get(0).detail());
    }

    @Test
    void originKeepsSchemeHostAndPort() {
        assertEquals("https://example.com", SiteCheck.origin("https://example.com/a/b?c=d"));
        assertEquals("http://127.0.0.1:8080", SiteCheck.origin("http://127.0.0.1:8080/x"));
    }
}
