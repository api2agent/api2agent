package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.security.ScopedCredentials;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipOutputStream;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StudioBrowserFixture {
    @Test
    void servesTheBundledStudioToAnIndependentBrowser() throws Exception {
        var directory = Path.of(System.getProperty("studio.browser.directory"));
        if (Boolean.getBoolean("studio.browser.live")) {
            live(directory);
            return;
        }
        try (var studio = StudioServer.start(0, Set.of(), Set.of())) {
            waitForBrowser(directory, details(studio));
        }
    }

    private static void live(Path directory) throws Exception {
        var peer = NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(address -> address instanceof Inet4Address && address.isSiteLocalAddress()).findFirst().orElseThrow();
        var tls = StudioLiveFixture.tls(peer, directory);
        var previous = SSLContext.getDefault();
        var upstream = HttpsServer.create(new InetSocketAddress(peer, 0), 8);
        var destination = URI.create("https://" + peer.getHostAddress() + ":" + upstream.getAddress().getPort());
        var file = destination.resolve("/openapi.json");
        var oauthFile = destination.resolve("/oauth.json");
        var token = destination.resolve("/token");
        var marker = "studio-fixture-" + UUID.randomUUID();
        var access = "studio-token-" + UUID.randomUUID();
        var business = new AtomicInteger();
        var tokens = new AtomicInteger();
        var imports = new AtomicInteger();
        var exports = new AtomicInteger();
        var refusedExports = new AtomicInteger();
        var localStarts = new AtomicInteger();
        var authorization = "Basic " + Base64.getEncoder().encodeToString(("studio:" + marker).getBytes(StandardCharsets.UTF_8));
        var oauth = (ObjectNode) StudioJson.JSON.readTree(StudioLiveFixture.spec(destination));
        ((ObjectNode) oauth.at("/paths/~1products~1{id}/get/parameters/0/schema")).put("default", "p-1");
        var regular = oauth.toString();
        ((ObjectNode) oauth.at("/components/securitySchemes")).putObject("productKey").put("type", "oauth2")
                .putObject("flows").putObject("clientCredentials").put("tokenUrl", token.toASCIIString())
                .putObject("scopes").put("products.read", "Read products");
        oauth.putArray("security").addObject().putArray("productKey").add("products.read");
        upstream.setHttpsConfigurator(new HttpsConfigurator(tls));
        upstream.createContext(file.getPath(), exchange -> source(exchange, regular, imports));
        upstream.createContext(oauthFile.getPath(), exchange -> source(exchange, oauth.toString(), imports));
        upstream.createContext(token.getPath(), exchange -> {
            if (!"POST".equals(exchange.getRequestMethod()) || !authorization.equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                reply(exchange, 403, "{}");
                return;
            }
            tokens.incrementAndGet();
            reply(exchange, 200, StudioJson.JSON.createObjectNode().put("access_token", access).put("token_type", "Bearer")
                    .put("expires_in", 60).put("scope", "products.read").toString());
        });
        upstream.createContext("/products/", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod()) || !marker.equals(exchange.getRequestHeaders().getFirst("X-Product-Key"))
                    && !("Bearer " + access).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                reply(exchange, 403, "{}");
                return;
            }
            business.incrementAndGet();
            boolean found = "/products/p-1".equals(exchange.getRequestURI().getRawPath());
            reply(exchange, found ? 200 : 404, found ? "{\"id\":\"p-1\"}" : "{}");
        });
        upstream.start();
        SSLContext.setDefault(tls);
        try {
            var connections = new StudioConnections(Set.of(new OutboundNetwork.Route(destination, Set.of(peer))),
                    Set.of(new OutboundNetwork.Route(token, Set.of(peer))), Map.of(token, new ScopedCredentials.OAuthClient(destination, token, "studio")),
                    Set.of(new OutboundNetwork.Route(file, Set.of(peer)), new OutboundNetwork.Route(oauthFile, Set.of(peer))), Set.of(), Set.of());
            try (var studio = StudioServer.start(0, connections, false, (review, deployment) -> {
                if ("example.test/api2agent:invalid-fixture-image".equals(deployment.path("runtimeImage").asText())) {
                    refusedExports.incrementAndGet();
                    throw new StudioDeployment.Rejected(StudioDeployment.Problem.IMAGE_DIGEST_REQUIRED);
                }
                assertEquals("file:product_key", deployment.at("/operations/getProduct/credentials/productKey").asText());
                assertEquals("/products/p-1", review.at("/reviews/getProduct/resourcePath").asText());
                assertFalse(review.toString().contains(marker));
                exports.incrementAndGet();
                var bytes = new ByteArrayOutputStream();
                try (var zip = new ZipOutputStream(bytes)) {
                    zip.finish();
                }
                return bytes.toByteArray();
            }, localLauncher(localStarts), "example.test/api2agent@sha256:" + "a".repeat(64))) {
                var details = details(studio);
                details.putObject("sandbox").put("source", file.toASCIIString()).put("oauthSource", oauthFile.toASCIIString()).put("credential", marker);
                waitForBrowser(directory, details);
            }
            assertTrue(imports.get() == 2 && business.get() == 4 && tokens.get() == 1, "Expected two imports, four Live reads and one token check");
            assertEquals(1, exports.get());
            assertEquals(1, refusedExports.get());
            assertEquals(1, localStarts.get());
        } finally {
            SSLContext.setDefault(previous);
            upstream.stop(0);
        }
    }

    private static StudioLocalLauncher localLauncher(AtomicInteger starts) {
        return new StudioLocalLauncher() {
            @Override
            public StudioLocalAgent start(JsonNode review) throws Exception {
                starts.incrementAndGet();
                var digest = review.path("artifactSha256").asText();
                var artifact = new CatalogArtifact(StudioJson.JSON.writeValueAsString(review.path("artifact")), digest);
                var executor = new RestExecutor(artifact, digest, Map.of(), RestExecutor.Limits.defaults(),
                        new ReviewedResourceScope(Set.of()), credential -> { throw new IOException("Unexpected credential request."); },
                        SSLContext.getDefault(), event -> {});
                return StudioLocalAgent.start(executor, Set.of("A2A"));
            }

            @Override
            public boolean canArchive() {
                return false;
            }

            @Override
            public PackageFormat archive(JsonNode review, OutputStream output) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private static void source(HttpExchange exchange, String specification, AtomicInteger imports) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod()) || exchange.getRequestHeaders().getFirst("Authorization") != null) {
            reply(exchange, 403, "{}");
            return;
        }
        imports.incrementAndGet();
        reply(exchange, 200, specification);
    }

    private static void reply(HttpExchange exchange, int status, String response) throws IOException {
        try (exchange) {
            var body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static ObjectNode details(StudioServer studio) {
        return StudioJson.JSON.createObjectNode().put("origin", studio.origin().toString()).put("launch", studio.launchUri().toString());
    }

    private static void waitForBrowser(Path directory, ObjectNode details) throws Exception {
        Files.writeString(directory.resolve("studio.json"), details.toString());
        long start = System.nanoTime();
        while (Files.notExists(directory.resolve("stop")) && System.nanoTime() - start < Duration.ofMinutes(5).toNanos()) {
            Thread.sleep(100);
        }
        assertTrue(Files.exists(directory.resolve("stop")), "Browser verification timed out");
    }
}
