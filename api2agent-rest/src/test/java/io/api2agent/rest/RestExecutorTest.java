package io.api2agent.rest;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import io.api2agent.openapi.LocalOpenApiConverter;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class RestExecutorTest {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final String SPEC = """
            {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
             "components":{"securitySchemes":{"key":{"type":"apiKey","in":"header","name":"X-Product-Key"}}},
             "paths":{"/products/{id}":{"get":{"operationId":"getProduct","security":[{"key":[]}],
               "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}},
                 {"name":"tag","in":"query","style":"form","explode":true,
                  "schema":{"type":"array","items":{"type":"string"}}}],
               "responses":{"200":{"description":"Product","content":{"application/json":{"schema":
                 {"type":"object","required":["id"],"properties":{"id":{"type":"string"},"name":{"type":"string"}}}}}},
                 "204":{"description":"No content"}}}}}}
            """;

    @TempDir Path directory;

    @Test
    void enforcesPolicyBeforeLookupAndProjectsTheApprovedRead() throws Exception {
        var requests = new AtomicInteger();
        var lookups = new AtomicInteger();
        var rawTarget = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            rawTarget.set(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            byte[] body = "{\"id\":\"p-1\",\"name\":\"Sample product\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (exchange) {
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var artifact = artifact(directory, "https://127.0.0.1:" + server.getAddress().getPort(), SPEC, false);
            var executor = executor(artifact, binding(true, true, true), lookups, event -> {});
            var profile = JSON.readTree("{\"query\":{\"tag\":[\"blue sky\",\"café\"]}}");
            var invocation = executor.reviewedReadArguments("reader", "getProduct", "/products/p%201", profile);
            assertEquals("p 1", invocation.at("/parameters/path/id").asText());
            assertEquals(profile.path("query"), invocation.at("/parameters/query"));
            assertNull(executor.reviewedReadArguments("outsider", "getProduct", "/products/p%201", profile));
            assertEquals(0, requests.get());
            var allowed = executor.execute("reader", "getProduct",
                    JSON.readTree("{\"parameters\":{\"path\":{\"id\":\"p 1\"},\"query\":{\"tag\":[\"blue sky\",\"café\"]}}}"));
            assertEquals(JSON.readTree("{\"id\":\"p-1\"}"), allowed.body());
            var advertised = executor.outputSchema("reader", "getProduct", 200);
            assertTrue(advertised.at("/properties/id").isObject());
            assertTrue(advertised.at("/properties/name").isMissingNode());
            assertNull(executor.outputSchema("outsider", "getProduct", 200));
            assertEquals("GET /products/p%201?tag=blue%20sky&tag=caf%C3%A9", rawTarget.get());
            assertEquals(RestExecutor.Code.ACCESS_DENIED, executor.execute("outsider", "getProduct",
                    JSON.readTree("{\"parameters\":{\"path\":{\"id\":\"p-1\"}}}")).code());
            assertEquals(RestExecutor.Code.INVALID_ARGUMENTS, executor.execute("reader", "getProduct",
                    JSON.readTree("{\"parameters\":{\"path\":{\"id\":1}}}")).code());
            assertEquals(1, lookups.get());
            assertEquals(1, requests.get());
        } finally {
            server.stop(0);
        }
    }

    static io.api2agent.openapi.CatalogArtifact artifact(
            Path directory, String server, String source, boolean anonymous) throws Exception {
        var path = Files.writeString(directory.resolve("products.json"), source);
        var converter = new LocalOpenApiConverter();
        var configuration = """
                {"version":1,"metadataReviewed":true,"operations":{"getProduct":
                  {"serverUrl":"%s","securityAlternative":0,"confirmedNoAuthentication":%b}}}
                """.formatted(server, anonymous);
        return converter.export(converter.inspect(path), Files.writeString(directory.resolve("review.json"), configuration));
    }

    static RestExecutor.Binding binding(boolean enabled, boolean read, boolean fixtureHttp) {
        return new RestExecutor.Binding(enabled, read, Set.of("reader", "outsider"), Set.of("reader"),
                "fixture-identity", Map.of("key", "fixture:product"), Set.of("/id"), fixtureHttp);
    }

    static RestExecutor executor(io.api2agent.openapi.CatalogArtifact artifact, RestExecutor.Binding binding,
                                 AtomicInteger lookups, RestExecutor.Audit audit) throws Exception {
        return new RestExecutor(artifact, artifact.sha256(), Map.of("getProduct", binding),
                new RestExecutor.Limits(Duration.ofSeconds(2), Duration.ofSeconds(3), 1024, 1024, 2, 60),
                (principal, operation, identity, arguments, requestPath) -> requestPath.startsWith("/products/"),
                credential -> {
                    lookups.incrementAndGet();
                    return "fixture-value";
                },
                SSLContext.getDefault(), audit);
    }
}
