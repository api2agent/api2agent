package io.api2agent.studio;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.ReviewedResourceScope;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class StudioProtocolRuntimeTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path directory;

    @Test
    void localListenerAdvertisesItsAddressAndAuthenticatesIndependentClients() throws Exception {
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        var calls = new AtomicInteger();
        upstream.createContext("/products", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
            }
        });
        upstream.start();
        try (var agent = StudioLocalAgent.start(executor(upstream.getAddress().getPort()), Set.of("A2A"))) {
            var connection = agent.connection();
            assertTrue(connection.path("a2a").asText().startsWith("https://127.0.0.1:"));
            assertEquals(0, calls.get());
            var anonymous = connection.deepCopy();
            anonymous.remove("a2aToken");
            assertThrows(java.io.IOException.class, () -> StudioLocalAgent.callA2a(anonymous, "getProduct", args("empty")));
            assertThrows(java.io.IOException.class, () -> StudioLocalAgent.callA2a(
                    connection.deepCopy().put("a2aToken", "invalid"), "getProduct", args("empty")));
            assertThrows(java.io.IOException.class, () -> StudioLocalAgent.callA2a(connection, "unreviewed", args("empty")));
            assertThrows(java.io.IOException.class, () -> StudioLocalAgent.callA2a(connection, "getProduct", args("wrong")));
            assertEquals(0, calls.get());
            assertEquals(204, StudioLocalAgent.callA2a(connection, "getProduct", args("empty")).path("status").asInt());
            assertEquals(1, calls.get());
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void reportsReviewedReadsAndPreservesNormalizedDenialsAcrossProtocols() throws Exception {
        var requests = new AtomicInteger();
        var upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 4);
        upstream.createContext("/products", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(exchange.getRequestURI().getPath().endsWith("/rejected") ? 403 : 204, -1);
            }
        });
        upstream.start();
        try (var runtime = new StudioProtocolRuntime(executor(upstream.getAddress().getPort()), Set.of("MCP", "A2A"))) {
            var inspection = runtime.inspect("getProduct");
            assertEquals("getProduct", inspection.at("/mcp/name").asText());
            assertEquals(inspection.at("/mcp/inputSchema"), inspection.at("/a2aCatalog/operations/0/inputSchema"));
            assertEquals("https://studio-verification.example/a2a", inspection.at("/a2a/supportedInterfaces/0/url").asText());
            assertEquals(0, requests.get());

            for (var protocol : Set.of("MCP", "A2A")) {
                var ungranted = runtime.verify(protocol, "getProduct", args("ungranted"));
                assertEquals("FAILED", ungranted.path("status").asText());
                assertEquals("ACCESS_DENIED", ungranted.path("code").asText());
                assertFalse(ungranted.has("body"));
            }
            assertEquals(0, requests.get());

            for (var protocol : Set.of("MCP", "A2A")) {
                var succeeded = runtime.verify(protocol, "getProduct", args("empty"));
                assertEquals("PASSED", succeeded.path("status").asText());
                assertEquals(JSON.readTree("{\"status\":204}"), succeeded.path("body"));
                var rejected = runtime.verify(protocol, "getProduct", args("rejected"));
                assertEquals("FAILED", rejected.path("status").asText());
                assertEquals("UPSTREAM_AUTH_FAILED", rejected.path("code").asText());
                assertEquals(403, rejected.path("upstreamStatus").asInt());
                assertFalse(rejected.has("body"));
            }
            assertEquals(4, requests.get());
        } finally {
            upstream.stop(0);
        }
    }

    private RestExecutor executor(int port) throws Exception {
        var source = Files.writeString(directory.resolve("openapi.json"), """
                {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
                 "paths":{"/products/{id}":{"get":{"operationId":"getProduct",
                    "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}}],
                    "responses":{"204":{"description":"No content"}}}}}}
                """);
        var review = Files.writeString(directory.resolve("review.json"), """
                {"version":1,"metadataReviewed":true,"operations":{"getProduct":{
                "serverUrl":"https://127.0.0.1:%d","confirmedNoAuthentication":true}}}
                """.formatted(port));
        var converter = new LocalOpenApiConverter();
        var artifact = converter.export(converter.inspect(source), review);
        var subject = StudioProtocolRuntime.CALLER;
        var binding = new RestExecutor.Binding(true, true, Set.of(subject), Set.of(subject), "service",
                Map.of(), Set.of(), true);
        var grants = new ReviewedResourceScope(Set.of(
                new ReviewedResourceScope.Grant(subject, "getProduct", "service", "/products/empty"),
                new ReviewedResourceScope.Grant(subject, "getProduct", "service", "/products/rejected")));
        return new RestExecutor(artifact, artifact.sha256(), Map.of("getProduct", binding),
                new RestExecutor.Limits(Duration.ofSeconds(2), Duration.ofSeconds(3), 1024, 1024, 2, 60),
                grants, credential -> {
                    throw new AssertionError("Anonymous fixture unexpectedly resolved a credential.");
                }, SSLContext.getDefault(), event -> {});
    }

    private static ObjectNode args(String id) {
        var arguments = JSON.createObjectNode();
        arguments.putObject("parameters").putObject("path").put("id", id);
        return arguments;
    }
}
