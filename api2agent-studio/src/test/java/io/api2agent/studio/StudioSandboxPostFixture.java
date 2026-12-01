package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.api2agent.a2a.A2aEndpoint;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class StudioSandboxPostFixture {
    @TempDir Path directory;

    @Test
    void requiresCredentialsAndFreshConfirmationForEachExactPost() throws Exception {
        var peer = NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(address -> address instanceof Inet4Address && address.isSiteLocalAddress()).findFirst().orElseThrow();
        var tls = StudioLiveFixture.tls(peer, directory);
        var previous = SSLContext.getDefault();
        var upstream = HttpsServer.create(new InetSocketAddress(peer, 0), 8);
        var token = "fixture-" + UUID.randomUUID();
        var calls = Collections.synchronizedList(new ArrayList<String>());
        var denied = new AtomicInteger();
        upstream.setHttpsConfigurator(new HttpsConfigurator(tls));
        upstream.createContext("/fixture", exchange -> {
            try (exchange) {
                if (!"POST".equals(exchange.getRequestMethod()) || !"/fixture".equals(exchange.getRequestURI().toASCIIString())
                        || !("Bearer " + token).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                    denied.incrementAndGet();
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                var input = new String(exchange.getRequestBody().readNBytes(65_537), StandardCharsets.UTF_8);
                calls.add(input);
                var echo = JSON.createObjectNode().put("fixture_private", input).put("fixture_reflection", token);
                var bytes = JSON.writeValueAsBytes(JSON.createObjectNode().put("ok", true).set("echo", echo));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        SSLContext.setDefault(tls);
        try {
            var address = "https://" + peer.getHostAddress() + ":" + upstream.getAddress().getPort();
            var connections = StudioSandboxPostTest.connections(directory, address, peer.getHostAddress());
            var browserDirectory = System.getProperty("studio.post.browser.directory");
            if (browserDirectory != null) {
                try (var studio = StudioServer.start(0, connections)) {
                    verifyBrowser(studio, Path.of(browserDirectory), address, token);
                }
                assertEquals(List.of("{\"data\":\"browser-sandbox\"}", "null"), calls);
                assertEquals(0, denied.get());
                calls.clear();
            }
            try (var studio = StudioServer.start(0, connections); var browser = new StudioHttpTest.Browser(studio)) {
                browser.login();
                var source = StudioSandboxPostTest.source(address);
                source.put("source", source.path("source").asText() + """
                          /health:
                            get:
                              operationId: readHealth
                              security: []
                              responses:
                                '204': {description: Healthy}
                        """);
                browser.json("POST", "/import", source.toString());
                browser.json("POST", "/wizard", StudioSandboxPostTest.wizard(address, "sandbox"));
                var attempt = verification("MCP");
                var exactBody = "{\"data\":\"sandbox-request\",\"number\":9007199254740993}";
                attempt.put("bodyJson", exactBody);
                assertRejected(browser, attempt);
                var read = StudioSandboxPostTest.review(address, peer.getHostAddress()).put("operation", "readHealth")
                        .put("resourcePath", "/health").put("sandboxPost", false).put("confirmedNoAuthentication", true);
                read.remove("securityAlternative");
                read.putArray("outputPointers");
                browser.json("POST", "/review", read.toString());
                assertTrue(browser.json("GET", "/configuration", null).path("reviews").has("readHealth"));
                browser.json("POST", "/review", StudioSandboxPostTest.review(address, peer.getHostAddress()).toString());
                assertRejected(browser, attempt);
                assertTrue(calls.isEmpty());

                var secret = JSON.createObjectNode().put("operation", "submitFixture").put("scheme", "serviceToken").put("value", token);
                assertEquals(204, browser.request("POST", "/secret", secret.toString(), true).statusCode());
                var details = browser.json("POST", "/inspect", "{\"operation\":\"submitFixture\",\"mode\":\"LIVE\"}");
                assertTrue(details.has("mcp"));
                assertEquals(A2aEndpoint.STUDIO_POST_EXTENSION, details.at("/a2aCatalog/extension").asText());
                assertEquals(A2aEndpoint.STUDIO_POST_EXTENSION, details.at("/a2a/capabilities/extensions/0/uri").asText());
                assertRejected(browser, attempt.deepCopy().put("confirmedPost", false));
                assertRejected(browser, attempt.deepCopy().put("confirmedLive", false));
                assertRejected(browser, attempt.deepCopy().put("protocol", "BOTH"));
                assertRejected(browser, attempt.deepCopy().put("bodyJson", "{\"duplicate\":1,\"duplicate\":2}"));
                assertTrue(calls.isEmpty());

                assertPassed(browser, attempt);
                assertRejected(browser, attempt);
                assertEquals(1, calls.size());
                var imprecise = verification("A2A").put("bodyJson", "9007199254740993");
                var overflow = browser.json("POST", "/verify", imprecise.toString());
                assertEquals("INVALID_ARGUMENTS", overflow.path("code").asText(), overflow::toString);
                assertEquals(1, calls.size());
                var jsonNull = verification("A2A");
                jsonNull.withObject("arguments").putNull("body");
                assertPassed(browser, jsonNull);
                assertPassed(browser, verification("MCP"));
                assertEquals(List.of(exactBody, "null", ""), calls);
                assertEquals(0, denied.get());
                var state = browser.json("GET", "/state", null).toString();
                assertFalse(state.contains(token));
                assertFalse(state.contains("sandbox-request"));
                assertEquals(400, browser.request("GET", "/configuration", null, false).statusCode());
                var readReview = JSON.createObjectNode().put("confirmedRead", true);
                readReview.putArray("operations").add(read);
                browser.json("POST", "/reviews", readReview.toString());
                var configuration = browser.json("GET", "/configuration", null);
                assertTrue(configuration.path("reviews").has("readHealth"));
                assertFalse(configuration.path("reviews").has("submitFixture"));
            }
        } finally {
            SSLContext.setDefault(previous);
            upstream.stop(0);
        }
    }

    private static void verifyBrowser(StudioServer studio, Path directory, String address, String token) throws Exception {
        var details = JSON.createObjectNode().put("origin", studio.origin().toString()).put("launch", studio.launchUri().toString())
                .put("address", address).put("credential", token).put("source", StudioSandboxPostTest.source(address).path("source").asText());
        Files.writeString(directory.resolve("studio.json"), details.toString());
        var completed = directory.resolve("stop");
        long start = System.nanoTime();
        while (Files.notExists(completed) && System.nanoTime() - start < Duration.ofMinutes(5).toNanos()) {
            Thread.sleep(100);
        }
        assertTrue(Files.exists(completed), "Sandbox POST browser verification timed out");
    }

    private static ObjectNode verification(String protocol) {
        var input = JSON.createObjectNode().put("operation", "submitFixture").put("mode", "LIVE").put("protocol", protocol)
                .put("confirmedPost", true).put("confirmedLive", true).put("confirmationId", UUID.randomUUID().toString());
        input.putObject("arguments");
        return input;
    }

    private static void assertRejected(StudioHttpTest.Browser browser, ObjectNode input) throws Exception {
        assertEquals(400, browser.request("POST", "/verify", input.toString(), true).statusCode());
    }

    private static void assertPassed(StudioHttpTest.Browser browser, ObjectNode input) throws Exception {
        var result = browser.json("POST", "/verify", input.toString());
        assertEquals("PASSED", result.path("status").asText(), result::toString);
        assertEquals(JSON.readTree("{\"ok\":true}"), result.at("/body/body"));
    }
}
