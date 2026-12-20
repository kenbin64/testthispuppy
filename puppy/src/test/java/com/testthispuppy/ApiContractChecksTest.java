package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ApiContractChecksTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @TempDir Path out;

    @Test void realStatusJsonTextAndHeadersWithGreenAndRedCases() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/cart", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] payload = ("{\"total\":" + (body.contains("3") ? "15" : "10") + "}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.getResponseHeaders().set("X-Contract", "sample");
            ex.sendResponseHeaders(201, payload.length);
            try (var response = ex.getResponseBody()) { response.write(payload); }
        });
        server.createContext("/redirect", ex -> {
            ex.getResponseHeaders().set("Location", "http://example.invalid/");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });
        server.start();
        try {
            ObjectNode plan = (ObjectNode) JSON.readTree("""
                    {"url":"http://127.0.0.1:0/","cases":[
                      {"name":"green","method":"POST","path":"/cart","body":"3",
                       "expectedStatus":201,"expectedJson":{"total":15},"expectedText":"total",
                       "expectedHeaders":{"X-Contract":"sample"}},
                      {"name":"red","method":"GET","path":"/cart","expectedStatus":200,
                       "expectedJson":{"total":99},"expectedText":"missing","expectedHeaders":{"X-Contract":"bad"}},
                      {"name":"no external redirect","method":"GET","path":"/redirect","expectedStatus":302}
                    ]}
                    """);
            plan.put("url", "http://127.0.0.1:" + server.getAddress().getPort() + "/");
            var results = ApiContractChecks.run(ApiContractChecks.parse(plan), out);
            assertEquals(3, results.size());
            assertTrue(results.get(0).passed(), results.get(0).detail());
            assertFalse(results.get(1).passed(), results.get(1).detail());
            assertTrue(results.get(1).detail().contains("expected 200"));
            assertTrue(results.get(1).detail().contains("observed 201"));
            assertTrue(results.get(1).detail().contains("total"));
            assertTrue(results.get(2).passed(), results.get(2).detail());
        } finally { server.stop(0); }
    }

    @Test void rejectsRemoteOriginsAndEscapingPaths() throws Exception {
        ObjectNode plan = (ObjectNode) JSON.readTree("""
                {"url":"http://127.0.0.1:8765/","cases":[
                  {"name":"case","method":"GET","path":"/cart","expectedStatus":200}
                ]}
                """);
        plan.put("url", "http://example.com:80/");
        assertThrows(IllegalArgumentException.class, () -> ApiContractChecks.parse(plan));
        plan.put("url", "http://127.0.0.1:8765/");
        ((ObjectNode) plan.path("cases").get(0)).put("path", "//example.com/");
        assertThrows(IllegalArgumentException.class, () -> ApiContractChecks.parse(plan));
        ((ObjectNode) plan.path("cases").get(0)).put("path", "/cart");
        ((ObjectNode) plan.path("cases").get(0)).remove("expectedStatus");
        assertThrows(IllegalArgumentException.class, () -> ApiContractChecks.parse(plan));
    }

    @Test void oversizedBodyIsSkippedNotAPass() throws Exception {
        HttpServer listener = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        listener.createContext("/huge", ex -> {
            byte[] bytes = new byte[600_000];
            ex.sendResponseHeaders(200, bytes.length);
            try (var response = ex.getResponseBody()) { response.write(bytes); }
        });
        listener.start();
        try {
            ObjectNode plan = (ObjectNode) JSON.readTree("""
                    {"url":"http://127.0.0.1:0/","cases":[
                      {"name":"bounded","method":"GET","path":"/huge","expectedStatus":200,
                       "expectedText":"a"}
                    ]}
                    """);
            plan.put("url", "http://127.0.0.1:" + listener.getAddress().getPort() + "/");
            var result = ApiContractChecks.run(ApiContractChecks.parse(plan), out).getFirst();
            assertEquals("skip", result.kind(), result.detail());
            assertTrue(result.detail().contains("Response exceeds"), result.detail());
        } finally { listener.stop(0); }
    }

    @Test void unavailableServiceIsSkippedNotAPass() throws Exception {
        HttpServer listener = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = listener.getAddress().getPort();
        listener.start();
        listener.stop(0);
        ObjectNode plan = (ObjectNode) JSON.readTree("""
                {"url":"http://127.0.0.1:0/","cases":[
                  {"name":"offline","method":"GET","path":"/cart","expectedStatus":200}
                ]}
                """);
        plan.put("url", "http://127.0.0.1:" + port + "/");
        var result = ApiContractChecks.run(ApiContractChecks.parse(plan), out).getFirst();
        assertEquals("skip", result.kind(), result.detail());
    }
}
