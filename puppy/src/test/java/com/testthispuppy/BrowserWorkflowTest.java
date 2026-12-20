package com.testthispuppy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BrowserWorkflowTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Test
    void rejectsRemoteOrNoAssertionPlans() {
        var config = JSON.createObjectNode().put("url", "https://example.com").put("steps", "action | target | value\nopen | / |\nexpect-text | | hello");
        assertThrows(IllegalArgumentException.class, () -> BrowserWorkflow.parse(config));
        config.put("url", "http://127.0.0.1:1234").put("steps", "action | target | value\nopen | / |\nclick | #save |");
        assertThrows(IllegalArgumentException.class, () -> BrowserWorkflow.parse(config));
        config.put("steps", "action | target | value\nopen | //example.com |\nexpect-text | | hello");
        assertThrows(IllegalArgumentException.class, () -> BrowserWorkflow.parse(config));
    }

    @Test
    void realSeleniumFormsAndExplicitAssertionsProduceGreenAndRed(@TempDir Path folder) throws Exception {
        String html = """
                <!doctype html><html><body>
                <input id="name"><select id="instrument"><option value="piano">Piano</option><option value="guitar">Guitar</option></select>
                <input id="confirm" type="checkbox"><button id="save" type="button"
                onclick="document.getElementById('result').textContent=document.getElementById('name').value+' '+document.getElementById('instrument').value">Save</button>
                <output id="result"></output></body></html>
                """;
        Files.writeString(folder.resolve("index.html"), html);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            byte[] data = html.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            ex.sendResponseHeaders(200, data.length);
            try (var out = ex.getResponseBody()) { out.write(data); }
        });
        server.start();
        try {
            var request = JSON.createObjectNode().put("kind", "project").put("target", folder.toString()).put("trust", true);
            request.putArray("checks").add("browser");
            String steps = "action | target | value\nopen | / |\ntype | id=name | Ken\nselect | id=instrument | guitar\n"
                    + "check | id=confirm |\nclick | id=save |\nexpect-text | id=result | Ken guitar\n"
                    + "expect-checked | id=confirm | true";
            var browser = request.putObject("browser").put("url", "http://127.0.0.1:" + server.getAddress().getPort()).put("steps", steps);
            var green = HeadlessRun.execute(request, folder.resolve("green"));
            assertEquals("passed_selected_checks", green.path("outcome").asText(), green.toString());
            assertTrue(green.path("behaviorTestsExecuted").asBoolean());
            assertEquals(7, green.path("passed").asInt());
            var mapRequest=request.deepCopy();
            mapRequest.putArray("checks").add("browser-map");
            ((com.fasterxml.jackson.databind.node.ObjectNode)mapRequest.path("browser")).remove("steps");
            var mapped=HeadlessRun.execute(mapRequest,folder.resolve("map"));
            assertEquals("incomplete",mapped.path("outcome").asText());
            assertFalse(mapped.path("behaviorTestsExecuted").asBoolean());
            var map=JSON.readTree(Path.of(mapped.path("reports").path("browser-map.json").asText()).toFile());
            assertTrue(map.path("controls").size()>=4);
            assertTrue(map.path("controls").toString().contains("id=instrument"));
            assertTrue(map.path("controls").toString().contains("id=save"));
            browser.put("steps", steps.replace("Ken guitar", "Wrong expected value"));
            var red = HeadlessRun.execute(request, folder.resolve("red"));
            assertEquals("failed", red.path("outcome").asText(), red.toString());
            assertEquals(1, red.path("failed").asInt());
            assertEquals(1, red.path("skipped").asInt());
            assertTrue(red.path("behaviorTestsExecuted").asBoolean());
            assertTrue(Files.exists(Path.of(red.path("reportDirectory").asText(), "attempt-1", "browser", "browser-failure-line-7.png")));
        } finally { server.stop(0); }
    }
}
