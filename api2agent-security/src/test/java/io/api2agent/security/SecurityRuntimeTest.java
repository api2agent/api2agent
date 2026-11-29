package io.api2agent.security;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.RestExecutor;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class SecurityRuntimeTest {
    @TempDir Path directory;

    @Test
    void mountedCredentialIsUsedForTheReviewedReadAndExcludedFromExportAndAudit() throws Exception {
        var secret = "fixture-" + UUID.randomUUID();
        Files.writeString(directory.resolve("product-key"), secret + "\n");
        var reference = "file:product-key";
        var requests = new AtomicReference<String>();
        var audit = new ArrayBlockingQueue<String>(8);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/products/p-1", exchange -> {
            try (exchange) {
                requests.set(exchange.getRequestHeaders().getFirst("X-Product-Key"));
                String payload = "{\"id\":\"p-1\",\"internal\":\"" + secret + "\"}";
                byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var destination = URI.create("https://127.0.0.1:" + server.getAddress().getPort());
            var source = Files.writeString(directory.resolve("catalog.json"), """
                    {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
                     "components":{"securitySchemes":{"key":{"type":"apiKey","in":"header","name":"X-Product-Key"}}},
                     "paths":{"/products/p-1":{"get":{"operationId":"readProduct","security":[{"key":[]}],
                       "responses":{"200":{"description":"Product","content":{"application/json":{
                        "schema":{"type":"object","required":["id"],"properties":{"id":{"type":"string"}}}}}}}}}}}
                    """);
            var review = Files.writeString(directory.resolve("review.json"), """
                    {"version":1,"metadataReviewed":true,"operations":{"readProduct":
                     {"serverUrl":"%s","securityAlternative":0,"confirmedNoAuthentication":false}}}
                    """.formatted(destination));
            var converter = new LocalOpenApiConverter();
            var artifact = converter.export(converter.inspect(source), review);
            var scheme = new SecurityScheme("apiKey", "header", "X-Product-Key", null);
            var credentials = Set.of(new ScopedCredentials.Binding("readProduct", "catalog-reader", destination,
                    "key", scheme, reference, Set.of(), null));
            var operation = new RestExecutor.Binding(true, true, Set.of("fixture-reader"), Set.of("fixture-reader"),
                    "catalog-reader", Map.of("key", reference), Set.of("/id"), true);
            var scope = new ReviewedResourceScope(Set.of(new ReviewedResourceScope.Grant("fixture-reader",
                    "readProduct", "catalog-reader", "/products/p-1")));
            var logger = new CapturingLogger(audit);
            var executor = new RestExecutor(artifact, artifact.sha256(), Map.of("readProduct", operation),
                    RestExecutor.Limits.defaults(), scope,
                    new ScopedCredentials(credentials, SecretProviders.runtime(Set.of(directory))),
                    SSLContext.getDefault(), new RuntimeAudit(logger));
            var authentication = new JwtCallerAuthentication(JwtFixture.ISSUER, "fixture-audience",
                    JwtFixture.publicKey(), JwtFixture.CLOCK);
            var invocation = new SecuredInvocation(authentication, executor);
            var token = JwtFixture.bearer("fixture-reader", "fixture-audience");
            var result = invocation.execute(token, "readProduct", JsonMapper.builder().build().createObjectNode());
            assertNull(result.code());
            assertEquals("{\"id\":\"p-1\"}", result.body().toString());
            assertTrue(secret.equals(requests.get()), "Fixture did not receive its mounted credential");
            assertFalse(artifact.canonicalJson().contains(secret));
            assertFalse(artifact.canonicalJson().contains(reference));
            var event = audit.poll(3, TimeUnit.SECONDS);
            assertNotNull(event);
            assertTrue(event.contains("readProduct"));
            assertFalse(event.contains(secret));
            assertFalse(event.contains(reference));
            assertFalse(event.contains("fixture-reader"));
            assertFalse(event.contains(token.getFirst()));
            assertThrows(IllegalArgumentException.class, () -> new SecurityRuntime.Configuration(artifact,
                    artifact.sha256(), Map.of("readProduct", operation), RestExecutor.Limits.defaults(),
                    Set.of(), Set.of(), credentials, Set.of(directory)));
            requests.set(null);
            var productionBinding = new RestExecutor.Binding(true, true, Set.of("fixture-reader"), Set.of("fixture-reader"),
                    "catalog-reader", Map.of("key", reference), Set.of("/id"), false);
            var configuration = new SecurityRuntime.Configuration(artifact, artifact.sha256(),
                    Map.of("readProduct", productionBinding), RestExecutor.Limits.defaults(),
                    Set.of(), Set.of(), credentials, Set.of(directory));
            var production = SecurityRuntime.create(configuration, authentication, scope, logger);
            assertEquals(RestExecutor.Code.ACCESS_DENIED, production.execute(token, "readProduct",
                    JsonMapper.builder().build().createObjectNode()).code());
            assertNull(requests.get());
        } finally {
            server.stop(0);
        }
    }

    private record CapturingLogger(ArrayBlockingQueue<String> records) implements System.Logger {
        @Override
        public String getName() {
            return "fixture-audit";
        }

        @Override
        public boolean isLoggable(Level level) {
            return true;
        }

        @Override
        public void log(Level level, ResourceBundle bundle, String message, Throwable thrown) {
            fail("Unexpected audit exception");
        }

        @Override
        public void log(Level level, ResourceBundle bundle, String format, Object... parameters) {
            records.add(format + Arrays.toString(parameters));
        }
    }
}
