package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The race and SQL injection checks against a real throwaway PostgreSQL in Docker, with no database mocks.
 * A small local HTTP handler plays the app and writes through real JDBC, so the checks read real tables and rows.
 */
class InternalDatabaseChecksTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static InternalDatabase database;

    @FunctionalInterface
    private interface Handler {
        void handle(HttpExchange exchange) throws Exception;
    }

    @BeforeAll
    static void startDatabase() throws Exception {
        database = InternalDatabase.start(null);
    }

    @AfterAll
    static void stopDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void resetCustomerTable() throws Exception {
        try (Connection c = DriverManager.getConnection(database.url(), database.user(), database.password());
             Statement s = c.createStatement()) {
            s.execute("DROP TABLE IF EXISTS customer");
            s.execute("CREATE TABLE customer (id SERIAL PRIMARY KEY, name VARCHAR(200) NOT NULL)");
            s.execute("INSERT INTO customer (name) SELECT 'seed' FROM generate_series(1, 10)");
        }
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(database.url(), database.user(), database.password());
    }

    private static HttpServer serve(Handler handler) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                handler.handle(exchange);
            } catch (Exception e) {
                exchange.sendResponseHeaders(500, -1);
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Executors.newFixedThreadPool(8, task -> {
            Thread thread = new Thread(task, "puppy-internal-stub");
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
        return server;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String base(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static int count(String table) throws Exception {
        try (Connection c = connect(); Statement s = c.createStatement();
             var r = s.executeQuery("SELECT count(*) FROM " + Sql.name(table))) {
            r.next();
            return r.getInt(1);
        }
    }

    private static List<TestResult> injection(Connection connection, HttpServer server) throws Exception {
        List<TableInfo> tables = TableOrder.parentsFirst(SchemaReader.read(connection, "public"));
        return new InjectionTester(connection, tables)
                .testApi(base(server), "/api/customers/", "/api/customers", "{\"name\":\"{payload}\"}");
    }

    @Test
    void raceRequestsThatAllSaveGrowTheRealTableByExactlyThatMany() throws Exception {
        List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = serve(exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(body);
            synchronized (InternalDatabaseChecksTest.class) {
                try (Connection c = connect(); PreparedStatement insert = c.prepareStatement("INSERT INTO customer (name) VALUES (?)")) {
                    insert.setString(1, JSON.readTree(body).path("name").asText());
                    insert.executeUpdate();
                }
            }
            respond(exchange, 201, "{}");
        });
        try (Connection connection = connect()) {
            TestResult result = RaceTester.run(connection, base(server), "POST", "/api/customers",
                    "{\"name\":\"person {n}\"}", "customer", 5);
            assertTrue(result.passed(), result.detail());
            assertTrue(result.detail().contains("5 of 5 succeeded; customer grew by 5 (exact)"), result.detail());
            assertEquals(15, count("customer"), "the real throwaway table grew by five rows");
            assertEquals(5, bodies.size());
            for (int n = 1; n <= 5; n++) {
                assertTrue(bodies.contains("{\"name\":\"person " + n + "\"}"), "{n} is replaced for each request");
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void raceFailuresAndRowsThatDoNotGrowAreReported() throws Exception {
        java.util.concurrent.atomic.AtomicInteger requests = new java.util.concurrent.atomic.AtomicInteger();
        HttpServer failing = serve(exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (requests.incrementAndGet() == 3) {
                respond(exchange, 500, "{}");
                return;
            }
            synchronized (InternalDatabaseChecksTest.class) {
                try (Connection c = connect(); PreparedStatement insert = c.prepareStatement("INSERT INTO customer (name) VALUES (?)")) {
                    insert.setString(1, JSON.readTree(body).path("name").asText());
                    insert.executeUpdate();
                }
            }
            respond(exchange, 201, "{}");
        });
        try (Connection connection = connect()) {
            TestResult result = RaceTester.run(connection, base(failing), "POST", "/api/customers",
                    "{\"name\":\"person {n}\"}", "customer", 5);
            assertFalse(result.passed());
            assertTrue(result.detail().contains("4 of 5 succeeded; customer grew by 4 (expected 5)"), result.detail());
        } finally {
            failing.stop(0);
        }

        resetCustomerTable();
        HttpServer acceptingOnly = serve(exchange -> respond(exchange, 201, "{}"));
        try (Connection connection = connect()) {
            TestResult result = RaceTester.run(connection, base(acceptingOnly), "POST", "/api/customers",
                    "{\"name\":\"person {n}\"}", "customer", 4);
            assertFalse(result.passed());
            assertTrue(result.detail().contains("4 of 4 succeeded; customer grew by 0 (expected 4)"), result.detail());
        } finally {
            acceptingOnly.stop(0);
        }

        try (Connection connection = connect()) {
            TestResult result = RaceTester.run(connection, "http://127.0.0.1:1", "POST", "/api/customers",
                    "{\"name\":\"person {n}\"}", "customer", 3);
            assertFalse(result.passed(), "an unreachable server is a failed result, not a crash");
            assertTrue(result.detail().startsWith("0 of 3 succeeded;"), result.detail());
        }
    }

    @Test
    void injectionPassesWhenEveryAttackIsRefusedOrStoredLiterallyInTheRealDatabase() throws Exception {
        List<String> rawPaths = Collections.synchronizedList(new ArrayList<>());
        List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        HttpServer server = serve(exchange -> {
            if (exchange.getRequestMethod().equals("GET")) {
                rawPaths.add(exchange.getRequestURI().getRawPath());
                respond(exchange, 200, "[]");
            } else {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                bodies.add(body);
                try (Connection c = connect(); PreparedStatement insert = c.prepareStatement("INSERT INTO customer (name) VALUES (?)")) {
                    insert.setString(1, JSON.readTree(body).path("name").asText());
                    insert.executeUpdate();
                }
                respond(exchange, 201, "{}");
            }
        });
        try (Connection connection = connect()) {
            List<TestResult> results = injection(connection, server);
            assertEquals(6, results.size(), "three payloads in the path and three in the body");
            for (TestResult result : results) {
                assertTrue(result.passed(), result.name() + ": " + result.detail());
            }
            assertEquals(3, rawPaths.size());
            assertTrue(rawPaths.get(0).startsWith("/api/customers/%27%20OR%20%271%27%3D%271"), rawPaths.get(0));
            assertTrue(rawPaths.get(1).contains("x%27%29%3B%20DROP%20TABLE%20customer%3B"), rawPaths.get(1));
            assertEquals(3, bodies.size());
            assertTrue(bodies.get(0).contains("\"name\":\"' OR '1'='1\""), bodies.get(0));
            assertEquals(13, count("customer"), "all three literal attack strings were stored as plain rows");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void injectionReportsADroppedTableDeletedRowsACrashAndTextThatWasNotSaved() throws Exception {
        HttpServer dropping = serve(exchange -> {
            if (exchange.getRequestMethod().equals("GET")) {
                try (Connection c = connect(); Statement s = c.createStatement()) {
                    s.execute("DROP TABLE customer");
                }
                respond(exchange, 200, "[]");
            } else {
                respond(exchange, 201, "{}");
            }
        });
        try (Connection connection = connect()) {
            List<TestResult> results = injection(connection, dropping);
            assertFalse(results.get(0).passed());
            assertTrue(results.get(0).detail().contains("a TABLE WAS DROPPED"), results.get(0).detail());
        } finally {
            dropping.stop(0);
        }

        resetCustomerTable();
        HttpServer deleting = serve(exchange -> {
            try (Connection c = connect(); Statement s = c.createStatement()) {
                s.execute("DELETE FROM customer WHERE id = (SELECT min(id) FROM customer)");
            }
            respond(exchange, 200, "[]");
        });
        try (Connection connection = connect()) {
            List<TestResult> results = injection(connection, deleting);
            assertFalse(results.get(0).passed());
            assertTrue(results.get(0).detail().contains("rows were DELETED from customer (10 to 9)"), results.get(0).detail());
        } finally {
            deleting.stop(0);
        }

        resetCustomerTable();
        HttpServer crashing = serve(exchange -> respond(exchange, 500, "{}"));
        try (Connection connection = connect()) {
            List<TestResult> results = injection(connection, crashing);
            assertEquals(6, results.size());
            assertTrue(results.stream().noneMatch(TestResult::passed));
            assertTrue(results.get(0).detail().contains("the app crashed (server error)"), results.get(0).detail());
        } finally {
            crashing.stop(0);
        }

        resetCustomerTable();
        HttpServer saysSaved = serve(exchange -> {
            if (exchange.getRequestMethod().equals("GET")) {
                respond(exchange, 200, "[]");
            } else {
                respond(exchange, 201, "{}");
            }
        });
        try (Connection connection = connect()) {
            List<TestResult> results = injection(connection, saysSaved);
            List<TestResult> posts = results.stream().filter(r -> r.name().startsWith("api body:")).toList();
            assertEquals(3, posts.size());
            for (TestResult post : posts) {
                assertFalse(post.passed(), post.name());
                assertTrue(post.detail().contains("the attack text is not stored as plain text"), post.detail());
            }
            for (TestResult get : results.stream().filter(r -> r.name().startsWith("api path:")).toList()) {
                assertTrue(get.passed(), get.detail());
            }
        } finally {
            saysSaved.stop(0);
        }
    }
    @Test
    void seedsATableWhoseColumnsAllHaveDefaults() throws Exception {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE default_only (id SERIAL PRIMARY KEY)");
            try {
                var table = SchemaReader.read(connection, "public").stream()
                        .filter(t -> t.name().equals("default_only")).findFirst().orElseThrow();
                var seeded = DatabaseSeeder.seed(connection, List.of(table), 2, new DummyValues());
                assertEquals(2, seeded.get("default_only").size());
                assertEquals(2, count("default_only"));
                assertFalse(seeded.get("default_only").get(0).get("id").equals(seeded.get("default_only").get(1).get("id")));
            } finally {
                statement.execute("DROP TABLE default_only");
            }
        }
    }
    @Test
    void zeroRequestRaceCannotPassByDoingNothing() throws Exception {
        try (Connection connection = connect()) {
            var result = RaceTester.run(connection, "http://127.0.0.1:1", "POST", "/never",
                    "{}", "customer", 0);
            assertFalse(result.passed());
            assertTrue(result.detail().contains("At least one request"));
        }
    }

    @Test
    void failedSchemaInitializationDoesNotLeaveADatabaseContainer(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        var client = org.testcontainers.DockerClientFactory.instance().client();
        var label = org.testcontainers.DockerClientFactory.TESTCONTAINERS_SESSION_ID_LABEL;
        var session = org.testcontainers.DockerClientFactory.SESSION_ID;
        java.util.function.Supplier<java.util.Set<String>> active = () -> client.listContainersCmd().withShowAll(true)
                .withLabelFilter(java.util.Map.of(label, session)).exec().stream()
                .filter(c -> c.getImage().contains("postgres:16"))
                .map(com.github.dockerjava.api.model.Container::getId)
                .collect(java.util.stream.Collectors.toSet());
        var before = active.get();
        java.nio.file.Path schema = folder.resolve("invalid.sql");
        java.nio.file.Files.writeString(schema, "CREATE TABLE invalid syntax");
        org.junit.jupiter.api.Assertions.assertThrows(java.sql.SQLException.class, () -> InternalDatabase.start(schema));
        assertEquals(before, active.get(), "Failed initialization must remove its own disposable database.");
    }
}
