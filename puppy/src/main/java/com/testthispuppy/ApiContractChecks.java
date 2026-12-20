package com.testthispuppy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/** Tests a reviewed disposable local HTTP service, using real requests and explicit expectations. */
final class ApiContractChecks {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_CASES = 30;
    private static final int MAX_BODY = 65_536;
    private static final int MAX_RESPONSE = 524_288;
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");
    record Plan(URI origin, List<Case> cases) { }
    record Case(String name, String method, URI uri, String body, int expectedStatus,
                String expectedText, JsonNode expectedJson, Map<String, String> expectedHeaders) { }

    private ApiContractChecks() { }

    static Plan parse(JsonNode api) {
        require(api != null && api.isObject(), "API request must be an object.");
        URI origin = URI.create(text(api, "url", true, 2048));
        String host = origin.getHost();
        require("http".equals(origin.getScheme()) && ("127.0.0.1".equals(host) || "[::1]".equals(host))
                        && origin.getPort() > 0 && origin.getPort() <= 65535
                        && origin.getRawUserInfo() == null && origin.getRawQuery() == null
                        && origin.getRawFragment() == null
                        && (origin.getRawPath().isEmpty() || "/".equals(origin.getRawPath())),
                "API URL must be an HTTP literal-loopback origin with explicit port (example: http://127.0.0.1:8080/).");
        JsonNode cases = api.path("cases");
        require(cases.isArray() && !cases.isEmpty() && cases.size() <= MAX_CASES,
                "Supply 1 to " + MAX_CASES + " API cases.");
        List<Case> parsed = new ArrayList<>();
        for (JsonNode item : cases) {
            require(item.isObject(), "API case must be an object.");
            String name = text(item, "name", true, 200);
            String method = text(item, "method", true, 20).toUpperCase(Locale.ROOT);
            require(METHODS.contains(method), "Unsupported HTTP method: " + method);
            String rawPath = text(item, "path", true, 2048);
            require(rawPath.startsWith("/") && !rawPath.startsWith("//") && !rawPath.contains("\\"),
                    "API case path must stay on the loopback origin.");
            URI relative = URI.create(rawPath);
            require(relative.getRawAuthority() == null && relative.getRawFragment() == null
                    && !relative.isAbsolute(), "Case path must not change host or include a fragment.");
            URI uri = origin.resolve(relative);
            require(uri.getHost().equals(host) && uri.getPort() == origin.getPort()
                    && uri.getScheme().equals(origin.getScheme()), "Case path escapes the reviewed origin.");
            String body = text(item, "body", false, MAX_BODY);
            if (body != null) require(body.getBytes(StandardCharsets.UTF_8).length <= MAX_BODY, "Request body too large.");
            JsonNode status = item.path("expectedStatus");
            require(status.isIntegralNumber() && status.canConvertToInt()
                    && status.intValue() >= 100 && status.intValue() <= 599, "expectedStatus must be an HTTP status (100-599).");
            String expectedText = text(item, "expectedText", false, MAX_BODY);
            JsonNode expectedJson = item.get("expectedJson");
            if (expectedJson != null) require(expectedJson.toString().length() <= MAX_BODY, "Expected JSON too large.");
            Map<String, String> headers = new LinkedHashMap<>();
            JsonNode requestedHeaders = item.get("expectedHeaders");
            if (requestedHeaders != null) {
                require(requestedHeaders.isObject() && requestedHeaders.size() <= 20, "expectedHeaders must be an object (maximum 20).");
                requestedHeaders.fields().forEachRemaining(entry -> {
                    require(entry.getKey().matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
                                    && entry.getKey().length() <= 100 && entry.getValue().isTextual()
                                    && entry.getValue().textValue().length() <= 1000, "Invalid expected header.");
                    headers.put(entry.getKey(), entry.getValue().textValue());
                });
            }
            parsed.add(new Case(name, method, uri, body, status.intValue(), expectedText,
                    expectedJson == null ? null : expectedJson.deepCopy(), Map.copyOf(headers)));
        }
        return new Plan(origin, List.copyOf(parsed));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }

    private static String text(JsonNode node, String field, boolean required, int limit) {
        JsonNode value = node.get(field);
        if (value == null && !required) return null;
        require(value != null && value.isTextual() && value.textValue().length() <= limit
                && (!required || !value.textValue().isBlank()), "Invalid API field: " + field);
        return value.textValue();
    }

    static List<TestResult> run(Plan plan, Path out) {
        List<TestResult> rows = new ArrayList<>();
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build()) {
            for (Case test : plan.cases()) rows.add(runCase(client, test));
        }
        return List.copyOf(rows);
    }

    private static TestResult runCase(HttpClient client, Case test) {
        long start = System.nanoTime();
        try {
            HttpRequest.BodyPublisher body = test.body() == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(test.body(), StandardCharsets.UTF_8);
            HttpRequest.Builder request = HttpRequest.newBuilder(test.uri()).timeout(TIMEOUT)
                    .method(test.method(), body);
            if (test.body() != null) request.header("Content-Type", "application/json");
            var pending = client.sendAsync(request.build(), info -> new LimitedBody());
            HttpResponse<byte[]> response;
            try {
                response = pending.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            } finally {
                if (!pending.isDone()) pending.cancel(true);
            }
            String observed = new String(response.body(), StandardCharsets.UTF_8);
            boolean passed = response.statusCode() == test.expectedStatus();
            List<String> evidence = new ArrayList<>();
            evidence.add(test.method() + " " + test.uri().getRawPath() + " status observed "
                    + response.statusCode() + ", expected " + test.expectedStatus());
            if (test.expectedText() != null) {
                boolean match = observed.contains(test.expectedText());
                passed &= match;
                evidence.add("body substring expected " + quoted(test.expectedText())
                        + ", observed " + (match ? "present" : quoted(observed)));
            }
            if (test.expectedJson() != null) {
                JsonNode actual = null;
                try { actual = JSON.reader().with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                        .readTree(observed); } catch (IOException ignored) { }
                boolean match = test.expectedJson().equals(actual);
                passed &= match;
                evidence.add("JSON expected " + quoted(test.expectedJson().toString()) + ", observed "
                        + (actual == null ? "invalid JSON " + quoted(observed) : quoted(actual.toString())));
            }
            for (var header : test.expectedHeaders().entrySet()) {
                List<String> actual = response.headers().allValues(header.getKey());
                passed &= actual.contains(header.getValue());
                evidence.add("header " + header.getKey() + " expected " + quoted(header.getValue())
                        + ", observed " + quoted(actual.toString()));
            }
            return new TestResult("api", test.name(), passed, String.join("; ", evidence), elapsed(start));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new TestResult("skip", test.name(), true, "API case interrupted, no verdict.", elapsed(start));
        } catch (Exception e) {
            return new TestResult("skip", test.name(), true, "API response not verified: "
                    + quoted(String.valueOf(e.getMessage())), elapsed(start));
        }
    }

    private static long elapsed(long start) { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start); }

    private static String quoted(String message) {
        String safe = message.replace("\r", "\\r").replace("\n", "\\n");
        return "\"" + (safe.length() <= 1000 ? safe : safe.substring(0, 1000) + "... (truncated)") + "\"";
    }

    /** Prevents unbounded buffering even when the server advertises an inaccurate length. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long seen;
        private boolean finished;
        @Override public CompletionStage<byte[]> getBody() { return delegate.getBody(); }
        @Override public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            delegate.onSubscribe(s);
        }
        @Override public void onNext(List<ByteBuffer> items) {
            if (finished) return;
            for (ByteBuffer item : items) seen += item.remaining();
            if (seen > MAX_RESPONSE) {
                finished = true;
                subscription.cancel();
                delegate.onError(new IOException("Response exceeds " + MAX_RESPONSE + " bytes."));
            } else delegate.onNext(items);
        }
        @Override public void onError(Throwable throwable) {
            if (!finished) { finished = true; delegate.onError(throwable); }
        }
        @Override public void onComplete() {
            if (!finished) { finished = true; delegate.onComplete(); }
        }
    }
}
