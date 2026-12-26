package com.testthispuppy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.lang.reflect.Field;
import java.net.URI;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** The local runner's configuration checks, secrets, and AES-GCM envelope round trip. */
class HostedRunnerTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TOKEN = "t".repeat(40);
    private static final String KEY = Base64.getEncoder().encodeToString(fixedKey(1));

    private static byte[] fixedKey(int fill) {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) (fill + i);
        }
        return key;
    }

    private static URI baseUri(HostedRunner runner) throws Exception {
        Field field = HostedRunner.class.getDeclaredField("baseUri");
        field.setAccessible(true);
        return (URI) field.get(runner);
    }

    private static void rejects(String messagePart, Executable construction) {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, construction);
        assertTrue(error.getMessage().contains(messagePart), error.getMessage());
    }

    @Test
    void repeatedRelayJobCannotReusePriorSuccessfulReport(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        String id = "b4a63854-c6c4-4546-ae78-90e9d106b072";
        var first = HostedRunner.newAttemptDirectory(root, id);
        var second = HostedRunner.newAttemptDirectory(root, id);
        assertNotEquals(first, second);
        java.nio.file.Files.writeString(first.resolve("report.json"),
                "{\"passed\":1,\"failed\":0,\"skipped\":0,\"review\":0,\"results\":[{\"status\":\"pass\"}]}");
        var accepted = HostedRunner.readFreshReport(first);
        assertEquals(0, HostedRunner.reportExitCode(0, accepted));
        assertEquals(64, accepted.sha256().length());
        assertEquals(3, HostedRunner.reportExitCode(0, HostedRunner.readFreshReport(second)));
        assertEquals(1, HostedRunner.reportExitCode(1, HostedRunner.readFreshReport(second)));
    }

    @Test
    void missingMalformedContradictoryAndSkippedEvidenceNeverMakesGreen(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var file = dir.resolve("report.json");
        for (String text : java.util.List.of("{broken", "{}", "{\"passed\":2,\"failed\":0,\"skipped\":0,\"review\":0,\"results\":[{}]}")) {
            java.nio.file.Files.writeString(file, text);
            assertEquals(3, HostedRunner.reportExitCode(0, HostedRunner.readFreshReport(dir)));
        }
        java.nio.file.Files.writeString(file, "{\"passed\":1,\"failed\":0,\"skipped\":1,\"review\":0,\"results\":[{\"status\":\"pass\"},{\"status\":\"skip\"}]}");
        assertEquals(3, HostedRunner.reportExitCode(0, HostedRunner.readFreshReport(dir)));
        java.nio.file.Files.writeString(file, "{\"passed\":2,\"failed\":0,\"skipped\":0,\"review\":0,\"results\":[{\"status\":\"pass\"},{\"status\":\"fail\"}]}");
        assertEquals(3, HostedRunner.reportExitCode(0, HostedRunner.readFreshReport(dir)));
        java.nio.file.Files.writeString(file, "{\"passed\":1,\"failed\":1,\"skipped\":0,\"review\":0,\"results\":[{\"status\":\"pass\"},{\"status\":\"fail\"}]}");
        assertEquals(1, HostedRunner.reportExitCode(0, HostedRunner.readFreshReport(dir)));
    }

    @Test
    void newSecretIsAUniqueBase64KeyOfExactly32Bytes() {
        String one = HostedRunner.newSecret();
        String two = HostedRunner.newSecret();
        assertNotEquals(one, two);
        assertEquals(32, Base64.getDecoder().decode(one).length);
        assertEquals(32, Base64.getDecoder().decode(two).length);
    }

    @Test
    void acceptsHttpsAndLocalHttpAndNormalizesToTheOrigin() throws Exception {
        assertEquals(URI.create("https://relay.example.com/"),
                baseUri(new HostedRunner("https://relay.example.com", TOKEN, KEY)));
        assertEquals(URI.create("https://relay.example.com/"),
                baseUri(new HostedRunner("https://relay.example.com/", TOKEN, KEY)));
        assertEquals(URI.create("http://localhost:8080/"),
                baseUri(new HostedRunner("http://localhost:8080", TOKEN, KEY)));
        assertEquals(URI.create("http://127.0.0.1:9000/"),
                baseUri(new HostedRunner("http://127.0.0.1:9000", TOKEN, KEY)));
        assertEquals(URI.create("https://relay.example.com/"),
                baseUri(new HostedRunner("https://relay.example.com", TOKEN, "  " + KEY + "  ")),
                "surrounding whitespace on the key is ignored");
    }

    @Test
    void refusesInsecureOrShapedUrlsAndBadTokensOrKeys() {
        rejects("TESTTHISPUPPY_HOSTED_URL is required", () -> new HostedRunner(null, TOKEN, KEY));
        rejects("TESTTHISPUPPY_HOSTED_URL is required", () -> new HostedRunner("  ", TOKEN, KEY));
        rejects("Use an https:// hosted URL", () -> new HostedRunner("http://example.com", TOKEN, KEY));
        rejects("Use an https:// hosted URL", () -> new HostedRunner("ftp://example.com", TOKEN, KEY));
        rejects("without a path or query", () -> new HostedRunner("https://relay.example.com/api", TOKEN, KEY));
        rejects("without a path or query", () -> new HostedRunner("https://relay.example.com/?x=1", TOKEN, KEY));
        rejects("without a path or query", () -> new HostedRunner("https://relay.example.com/#frag", TOKEN, KEY));

        rejects("at least 32 characters", () -> new HostedRunner("https://relay.example.com", "short", KEY));
        rejects("at least 32 characters", () -> new HostedRunner("https://relay.example.com", null, KEY));
        rejects("must be base64", () -> new HostedRunner("https://relay.example.com", TOKEN, "not base64!"));
        rejects("must decode to exactly 32 bytes", () -> new HostedRunner("https://relay.example.com", TOKEN, null));
        rejects("must decode to exactly 32 bytes", () -> new HostedRunner("https://relay.example.com", TOKEN,
                Base64.getEncoder().encodeToString(new byte[31])));
        rejects("must decode to exactly 32 bytes", () -> new HostedRunner("https://relay.example.com", TOKEN,
                Base64.getEncoder().encodeToString(new byte[33])));
    }

    @Test
    void encryptsAndDecryptsJsonWithAFreshTwelveByteIvEachTime() throws Exception {
        HostedRunner runner = new HostedRunner("https://relay.example.com", TOKEN, KEY);
        ObjectNode request = JSON.createObjectNode().put("kind", "snippet").put("code", "console.log(1 + 2)");
        HostedRelay.Envelope first = runner.encrypt(request);
        HostedRelay.Envelope second = runner.encrypt(request);
        assertEquals(12, Base64.getDecoder().decode(first.iv()).length);
        assertNotEquals(first.iv(), second.iv(), "a new IV is generated for every envelope");
        assertNotEquals(first.data(), second.data());
        assertTrue(Base64.getDecoder().decode(first.data()).length > 16, "GCM adds a 16-byte tag");

        JsonNode envelope = JSON.valueToTree(first);
        assertEquals(request, runner.decrypt(envelope));
        assertEquals(request, runner.decrypt(JSON.valueToTree(second)));
    }

    @Test
    void tamperingWrongKeysAndBadIvsAreRefused() throws Exception {
        HostedRunner runner = new HostedRunner("https://relay.example.com", TOKEN, KEY);
        ObjectNode request = JSON.createObjectNode().put("kind", "site").put("url", "https://example.com");
        HostedRelay.Envelope envelope = runner.encrypt(request);

        byte[] data = Base64.getDecoder().decode(envelope.data());
        data[data.length - 1] ^= 1;
        ObjectNode tampered = JSON.createObjectNode().put("iv", envelope.iv())
                .put("data", Base64.getEncoder().encodeToString(data));
        assertThrows(Exception.class, () -> runner.decrypt(tampered), "a modified ciphertext fails authentication");

        HostedRunner otherKey = new HostedRunner("https://relay.example.com", TOKEN,
                Base64.getEncoder().encodeToString(fixedKey(50)));
        assertThrows(Exception.class, () -> otherKey.decrypt(JSON.valueToTree(envelope)),
                "only the matching job key decrypts the envelope");

        ObjectNode shortIv = JSON.createObjectNode()
                .put("iv", Base64.getEncoder().encodeToString(new byte[11]))
                .put("data", envelope.data());
        IllegalArgumentException badIv = assertThrows(IllegalArgumentException.class, () -> runner.decrypt(shortIv));
        assertTrue(badIv.getMessage().contains("invalid IV"), badIv.getMessage());
    }
}
