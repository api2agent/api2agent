package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.api2agent.rest.OutboundNetwork;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class StudioLiveFixture {
    @TempDir Path directory;

    @Test
    void liveUsesAnExplicitHttpsSandboxAndKeepsTemporarySecretsOutOfReports() throws Exception {
        var peer = NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(address -> address instanceof Inet4Address && address.isSiteLocalAddress()).findFirst().orElseThrow();
        var tls = tls(peer, directory);
        var previous = SSLContext.getDefault();
        var upstream = HttpsServer.create(new InetSocketAddress(peer, 0), 8);
        var requests = new AtomicInteger();
        var authenticated = new AtomicInteger();
        var marker = "fixture-" + UUID.randomUUID();
        upstream.setHttpsConfigurator(new HttpsConfigurator(tls));
        upstream.createContext("/products/p-1", exchange -> {
            try (exchange) {
                var sequence = requests.incrementAndGet();
                if (exchange.getRequestHeaders().getFirst("Authorization") == null
                        && marker.equals(exchange.getRequestHeaders().getFirst("X-Product-Key"))) {
                    authenticated.incrementAndGet();
                } else {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                var payload = JSON.createObjectNode().put("id", "p-1");
                if (sequence == 2) {
                    payload.put("echo", marker);
                }
                var bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        upstream.start();
        SSLContext.setDefault(tls);
        try {
            var destination = URI.create("https://" + peer.getHostAddress() + ":" + upstream.getAddress().getPort());
            try (var studio = StudioServer.start(0, Set.of(new OutboundNetwork.Route(destination, Set.of(peer))), Set.of());
                    var browser = new StudioHttpTest.Browser(studio)) {
                browser.login();
                var source = JSON.createObjectNode().put("filename", "sandbox.json").put("source", spec(destination));
                var state = browser.json("POST", "/import", source.toString());
                assertEquals(peer.getHostAddress(), state.at("/operations/0/provisionedPeers").get(destination.toString()).get(0).asText());
                var review = (ObjectNode) JSON.readTree(StudioHttpTest.review(destination.toString()));
                review.put("securityAlternative", 0).put("confirmedNoAuthentication", false).put("liveAllowed", true);
                review.putArray("peers").add(peer.getHostAddress());
                review.putArray("outputPointers").add("/id").add("/echo");
                browser.json("POST", "/review", review.toString());
                var config = browser.json("GET", "/configuration", null);
                var input = JSON.createObjectNode().put("operation", "getProduct").put("scheme", "productKey").put("value", marker);
                assertEquals(204, browser.request("POST", "/secret", input.toString(), true).statusCode());
                assertEquals(config, browser.json("GET", "/configuration", null));
                assertFalse(config.toString().contains(marker));
                assertFalse(config.toString().contains("memory:"));
                assertTrue(browser.json("POST", "/inspect", "{\"operation\":\"getProduct\",\"mode\":\"LIVE\"}").has("a2a"));
                assertEquals(400, browser.request("POST", "/verify", StudioHttpTest.verify("MCP", "LIVE", false), true).statusCode());
                assertEquals(0, requests.get());

                var result = browser.json("POST", "/verify", StudioHttpTest.verify("MCP", "LIVE", true));
                assertEquals("PASSED", result.path("status").asText(), result::toString);
                assertEquals("p-1", result.at("/body/body/id").asText());
                assertEquals("LIVE", result.path("mode").asText());
                assertEquals(config.path("digest"), result.path("digest"));

                var filtered = browser.json("POST", "/verify", StudioHttpTest.verify("A2A", "LIVE", true));
                assertEquals("RESPONSE_REDACTED", filtered.path("code").asText(), filtered::toString);
                assertFalse(filtered.has("body"));
                assertFalse(browser.json("GET", "/state", null).toString().contains(marker));
                assertEquals(2, requests.get());
                assertEquals(2, authenticated.get());
            }
        } finally {
            SSLContext.setDefault(previous);
            upstream.stop(0);
        }
    }

    static SSLContext tls(InetAddress peer, Path directory) throws Exception {
        var password = UUID.randomUUID().toString().toCharArray();
        try {
            var home = Path.of(System.getProperty("java.home"), "bin");
            var keytool = home.resolve(Files.exists(home.resolve("keytool.exe")) ? "keytool.exe" : "keytool");
            var store = Files.createTempDirectory(directory, "sandbox-tls-").resolve("keys.p12");
            var process = new ProcessBuilder(keytool.toString(), "-genkeypair", "-keyalg", "RSA", "-keysize", "2048",
                    "-dname", "CN=Studio Sandbox Fixture", "-ext", "SAN=ip:" + peer.getHostAddress(), "-validity", "2",
                    "-alias", "sandbox", "-storetype", "PKCS12", "-keystore", store.toString(),
                    "-storepass", new String(password), "-noprompt")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                fail("Failed to generate the isolated TLS fixture");
            }
            assertEquals(0, process.exitValue());
            var keys = KeyStore.getInstance("PKCS12");
            try (var input = Files.newInputStream(store)) {
                keys.load(input, password);
            }
            var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagers.init(keys, password);
            var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustManagers.init(keys);
            var context = SSLContext.getInstance("TLS");
            context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);
            return context;
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    static String spec(URI destination) {
        return """
                {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
                 "servers":[{"url":"%s"}],
                 "components":{"securitySchemes":{"productKey":{"type":"apiKey","in":"header","name":"X-Product-Key"}}},
                 "security":[{"productKey":[]}],
                 "paths":{"/products/{id}":{"get":{"operationId":"getProduct",
                  "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}}],
                  "responses":{"200":{"description":"Product","content":{"application/json":{"schema":{
                  "type":"object","required":["id"],"properties":{"id":{"type":"string"},"echo":{"type":"string"}}}}}}}}}}}
                """.formatted(destination);
    }
}
