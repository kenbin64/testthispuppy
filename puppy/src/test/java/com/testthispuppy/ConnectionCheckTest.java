package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** The connection check: resolve, reach, ping and route, and when each step is allowed to run. */
class ConnectionCheckTest {

    private static PuppyConfig config(String url) {
        Properties p = new Properties();
        p.setProperty("db.mode", "external");
        p.setProperty("db.url", url);
        p.setProperty("db.user", "u");
        p.setProperty("db.password", "p");
        p.setProperty("app.baseUrl", "http://127.0.0.1:1");
        return PuppyConfig.of(p, Path.of("."));
    }

    @Test
    void resolvesTheHostThenReportsARefusedPortAndStopsBeforeLogin() {
        List<TestResult> results = ConnectionCheck.check(config("jdbc:postgresql://127.0.0.1:1/nothing"));
        assertEquals(2, results.size(), "no ping or route when the port cannot be reached");
        assertEquals("resolve the database host", results.get(0).name());
        assertTrue(results.get(0).passed(), results.get(0).detail());
        assertTrue(results.get(0).detail().contains("127.0.0.1 is 127.0.0.1"));
        assertEquals("reach the database port", results.get(1).name());
        assertFalse(results.get(1).passed(), "nothing listens on this port");
        assertFalse(ConnectionCheck.reachable(results));
    }

    @Test
    void reachableNeedsResolveReachAndPingButNotTheRouteTrace() {
        TestResult resolve = new TestResult("network", "resolve the database host", true, "", 0);
        TestResult reach = new TestResult("network", "reach the database port", true, "", 0);
        TestResult ping = new TestResult("network", "ping the database", true, "", 0);
        TestResult trace = new TestResult("network", "trace the route to the database", false, "", 0);
        assertTrue(ConnectionCheck.reachable(List.of(resolve, reach, ping, trace)), "a route trace never fails the run");
        assertFalse(ConnectionCheck.reachable(List.of(resolve, reach, trace)), "the database login is required");
        assertFalse(ConnectionCheck.reachable(List.of(resolve, reach, new TestResult("network", "ping the database", false, "", 0))));
        assertFalse(ConnectionCheck.reachable(List.of(resolve, new TestResult("network", "reach the database port", false, "", 0), ping)));
    }

    @Test
    void anAcceptedPortIsFollowedByARealLoginAttemptAndARouteTrace() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
            var closer = Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "puppy-fake-db-port");
                thread.setDaemon(true);
                return thread;
            });
            try {
                closer.submit(() -> {
                    while (!listener.isClosed()) {
                        try (Socket ignored = listener.accept()) {
                            // Accept and close: the port is open, but no PostgreSQL is listening behind it.
                        } catch (Exception closed) {
                            break;
                        }
                    }
                });
                int port = listener.getLocalPort();
                List<TestResult> results = ConnectionCheck.check(config(
                        "jdbc:postgresql://127.0.0.1:" + port + "/nothing?connectTimeout=2&socketTimeout=2"));
                assertEquals("reach the database port", results.get(1).name());
                assertTrue(results.get(1).passed(), results.get(1).detail());
                assertTrue(results.stream().anyMatch(r -> r.name().equals("ping the database") && !r.passed()),
                        "an open port is not a database login");
                assertTrue(results.stream().anyMatch(r -> r.name().startsWith("trace the route") && r.passed()),
                        "the route is information and still runs");
            } finally {
                listener.close();
                closer.shutdownNow();
            }
        }
    }
}
