package com.testthispuppy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Assumptions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class WebDebugSessionTest {
    @TempDir Path temp;
    private static void requireNode() throws Exception {
        Process node;
        try { node = new ProcessBuilder("node", "--version").start(); }
        catch (Exception e) { Assumptions.assumeTrue(false, "Node is not installed"); return; }
        Assumptions.assumeTrue(node.waitFor(5,TimeUnit.SECONDS) && node.exitValue()==0);
    }
    private static ObjectNode await(WebDebugSession debug, String status) throws Exception {
        long limit=System.nanoTime()+Duration.ofSeconds(15).toNanos();
        ObjectNode current;
        do {
            current=debug.state();
            if (status.equals(current.path("status").asText())) return current;
            if ("error".equals(current.path("status").asText())) fail(current.toPrettyString());
            Thread.sleep(50);
        } while(System.nanoTime()<limit);
        return fail("Expected "+status+" but got "+current.toPrettyString());
    }
    @Test void realPauseScopeAndResume() throws Exception {
        requireNode();
        Path script=Files.writeString(temp.resolve("cart.cjs"), """
                function total() {
                  const count = 4;
                  const price = 7;
                  const subtotal = count * price;
                  console.log(subtotal);
                }
                total();
                """);
        try(WebDebugSession debug=new WebDebugSession()) {
            debug.start(temp,script,4,"script");
            ObjectNode paused=await(debug,"paused");
            assertEquals(script.toRealPath().toString(),paused.path("source").asText());
            assertEquals(4,paused.path("line").asInt());
            assertTrue(paused.path("variables").toString().contains("\"name\":\"count\",\"value\":\"4\""),paused.toPrettyString());
            assertTrue(paused.path("variables").toString().contains("\"name\":\"price\",\"value\":\"7\""),paused.toPrettyString());
            debug.control("stepOver");
            long until=System.nanoTime()+Duration.ofSeconds(10).toNanos();
            while(debug.state().path("line").asInt()==4&&System.nanoTime()<until) Thread.sleep(50);
            assertEquals(5,await(debug,"paused").path("line").asInt());
            debug.control("resume");
            assertTrue(await(debug,"finished").path("output").asText().contains("28"));
        }
    }
    @Test void realTestRunnerPauseWithShallowObjectAndNoAccessorInvocation() throws Exception {
        requireNode();
        Path script=Files.writeString(temp.resolve("cart.cjs"), """
                exports.checkout = function checkout(line) {
                  let subtotalCents = 0;
                  subtotalCents += line.priceCents;
                  return subtotalCents;
                };
                """);
        Files.writeString(temp.resolve("cart.test.cjs"), """
                const {test} = require("node:test");
                const assert = require("node:assert/strict");
                const {checkout} = require("./cart.cjs");
                test("cart", () => {
                  const line = {priceCents:500, quantity:2,
                    get danger(){throw new Error("getter called");}};
                  assert.equal(checkout(line),500);
                });
                """);
        try(WebDebugSession debug=new WebDebugSession()) {
            debug.start(temp,script,3,"test");
            ObjectNode paused=await(debug,"paused");
            assertTrue(paused.path("variables").toString().contains("\"name\":\"line.priceCents\",\"value\":\"500\""),paused.toPrettyString());
            assertTrue(paused.path("variables").toString().contains("\"name\":\"line.quantity\",\"value\":\"2\""),paused.toPrettyString());
            assertTrue(paused.path("variables").toString().contains("\"name\":\"subtotalCents\",\"value\":\"0\""),paused.toPrettyString());
            assertFalse(paused.path("variables").toString().contains("danger"));
            debug.control("resume");
            ObjectNode finished=await(debug,"finished");
            assertTrue(finished.path("output").asText().contains("pass 1"),finished.toPrettyString());
            assertFalse(finished.path("output").asText().contains("getter called"));
        }
    }

    @Test void stopPausedProcess() throws Exception {
        requireNode();
        Path script=Files.writeString(temp.resolve("loop.cjs"),"function run() { const n=1;\n console.log(n);\n }\nrun();\n");
        try(WebDebugSession debug=new WebDebugSession()) {
            debug.start(temp,script,2,"script");
            await(debug,"paused");
            assertEquals("stopped",debug.control("stop").path("status").asText());
        }
    }
}

