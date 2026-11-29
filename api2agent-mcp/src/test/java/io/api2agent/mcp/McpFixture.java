package io.api2agent.mcp;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpServer;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.security.SecuredInvocation;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.apache.catalina.startup.Tomcat;

final class McpFixture implements AutoCloseable {
    static final URI RESOURCE = URI.create("https://agent.example/mcp");
    static final URI ISSUER = URI.create("https://identity.example/realms/products");
    static final String ORIGIN = "https://studio.example";
    private static final String SPEC = """
            {"openapi":"3.0.3","info":{"title":"Products","version":"1"},
             "components":{"securitySchemes":{"key":{"type":"apiKey","in":"header","name":"X-Product-Key"}}},
             "paths":{"/products/{id}":{"get":{"operationId":"getProduct","security":[{"key":[]}],
               "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}},
                 {"name":"page","in":"query","schema":{"type":"integer","minimum":0,"exclusiveMinimum":true}}],
               "responses":{"200":{"description":"Product","content":{"application/json":{"schema":
                 {"type":"object","required":["id"],"properties":{"id":{"type":"string"},
                 "name":{"type":"string"},"price":{"type":"number","nullable":true,"minimum":0,"exclusiveMinimum":false}}}}}},
                 "204":{"description":"No content"}}}},
              "/hidden":{"get":{"operationId":"hidden","security":[{"key":[]}],
               "responses":{"204":{"description":"No content"}}}},
              "/ungranted/{id}":{"get":{"operationId":"ungranted","security":[{"key":[]}],
               "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"integer"}},
                 {"name":"tag","in":"query","required":true,"schema":{"type":"string"}}],
               "responses":{"204":{"description":"No content"}}}},
              "/conformance/text":{"get":{"operationId":"test_simple_text","security":[{"key":[]}],
               "responses":{"200":{"description":"Text","content":{"application/json":{"schema":{"type":"string"}}}}}}},
              "/conformance/error":{"get":{"operationId":"test_error_handling","security":[{"key":[]}],
               "responses":{"204":{"description":"No content"}}}}}}
            """;
    final AtomicInteger lookups = new AtomicInteger();
    final AtomicInteger requests = new AtomicInteger();
    final AtomicInteger validUpstreamHeaders = new AtomicInteger();
    final KeyPair key;
    final URI endpoint;
    final String digest;
    private final HttpServer upstream;
    private final Tomcat tomcat;
    private final Clock clock = Clock.systemUTC();

    McpFixture(Path directory, Set<String> scopes) throws Exception {
        var keys = KeyPairGenerator.getInstance("RSA");
        keys.initialize(2048);
        key = keys.generateKeyPair();
        upstream = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 8);
        upstream.createContext("/", exchange -> {
            try (exchange) {
                if (!"GET".equals(exchange.getRequestMethod())) {
                    exchange.sendResponseHeaders(405, -1);
                    return;
                }
                requests.incrementAndGet();
                if (exchange.getRequestHeaders().getFirst("Authorization") == null
                        && "synthetic-fixture".equals(exchange.getRequestHeaders().getFirst("X-Product-Key"))) {
                    validUpstreamHeaders.incrementAndGet();
                }
                switch (exchange.getRequestURI().getPath()) {
                    case "/products/p-1" -> {
                        byte[] payload = """
                                {"id":"p-1","name":"Sample product","price":null}
                                """.getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, payload.length);
                        exchange.getResponseBody().write(payload);
                    }
                    case "/products/empty", "/hidden" -> exchange.sendResponseHeaders(204, -1);
                    case "/products/rejected", "/conformance/error" -> exchange.sendResponseHeaders(403, -1);
                    case "/conformance/text" -> {
                        byte[] payload = "\"This is a simple text response for testing.\"".getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders().set("Content-Type", "application/json");
                        exchange.sendResponseHeaders(200, payload.length);
                        exchange.getResponseBody().write(payload);
                    }
                    default -> exchange.sendResponseHeaders(404, -1);
                }
            }
        });
        upstream.start();
        tomcat = new Tomcat();
        try {
            var destination = "https://127.0.0.1:" + upstream.getAddress().getPort();
            var converter = new LocalOpenApiConverter();
            String binding = """
                    {"serverUrl":"%s","securityAlternative":0,"confirmedNoAuthentication":false}
                    """.formatted(destination).strip();
            var review = Files.writeString(directory.resolve("review.json"), """
                    {"version":1,"metadataReviewed":true,"operations":{"getProduct":%s,"hidden":%s,"ungranted":%s,
                     "test_simple_text":%s,"test_error_handling":%s}}
                    """.formatted(binding, binding, binding, binding, binding));
            var artifact = converter.export(converter.inspect(Files.writeString(directory.resolve("openapi.json"), SPEC)), review);
            digest = artifact.sha256();
            var grant = new ReviewedResourceScope(Set.of(
                    new ReviewedResourceScope.Grant("reader", "getProduct", "service", "/products/p-1"),
                    new ReviewedResourceScope.Grant("reader", "getProduct", "service", "/products/empty"),
                    new ReviewedResourceScope.Grant("reader", "getProduct", "service", "/products/rejected"),
                    new ReviewedResourceScope.Grant("other", "hidden", "service", "/hidden"),
                    new ReviewedResourceScope.Grant("reader", "ungranted", "service", "/ungranted/1"),
                    new ReviewedResourceScope.Grant("reader", "ungranted", "service", "/ungranted/not-an-integer",
                            JsonMapper.builder().build().readTree("{\"query\":{\"tag\":\"granted\"}}")),
                    new ReviewedResourceScope.Grant("conformance", "test_simple_text", "service", "/conformance/text"),
                    new ReviewedResourceScope.Grant("conformance", "test_error_handling", "service", "/conformance/error")));
            var executor = new RestExecutor(artifact, digest, Map.of(
                    "getProduct", binding("reader", Set.of("/id", "/price")),
                    "hidden", binding("other", Set.of()),
                    "ungranted", binding("reader", Set.of()),
                    "test_simple_text", binding("conformance", Set.of("")),
                    "test_error_handling", binding("conformance", Set.of())), RestExecutor.Limits.defaults(), grant, credential -> {
                lookups.incrementAndGet();
                return "synthetic-fixture";
            }, SSLContext.getDefault(), event -> {});
            var auth = new JwtCallerAuthentication(ISSUER, RESOURCE.toString(), (RSAPublicKey) key.getPublic(), clock);
            var servlet = new McpEndpoint(new McpEndpoint.Configuration(RESOURCE, ISSUER, Set.of(ORIGIN), scopes,
                    Map.of("getProduct", "Read a product by ID."), 4096, 8, Duration.ofSeconds(3)),
                    new SecuredInvocation(auth, executor));
            tomcat.setBaseDir(Files.createDirectory(directory.resolve("tomcat")).toString());
            tomcat.setPort(0);
            tomcat.getConnector().setProperty("address", "127.0.0.1");
            var context = tomcat.addContext("", directory.toString());
            context.addServletContainerInitializer((classes, container) -> servlet.registration().onStartup(container),
                    Set.of());
            tomcat.start();
            endpoint = URI.create("http://127.0.0.1:" + tomcat.getConnector().getLocalPort() + McpEndpoint.PATH);
        } catch (Exception failure) {
            close();
            throw failure;
        }
    }

    String bearer(String subject, String audience, String scopes) throws Exception {
        String payload = """
                {"iss":"%s","aud":"%s","sub":"%s","exp":%d,"scope":"%s"}
                """.formatted(ISSUER, audience, subject, clock.instant().plusSeconds(600).getEpochSecond(), scopes);
        String unsigned = encode("{\"alg\":\"RS256\",\"typ\":\"at+jwt\"}".getBytes(StandardCharsets.UTF_8))
                + "." + encode(payload.getBytes(StandardCharsets.UTF_8));
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(key.getPrivate());
        signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        return "Bearer " + unsigned + "." + encode(signature.sign());
    }

    String bearer(String subject) throws Exception {
        return bearer(subject, RESOURCE.toString(), "");
    }

    private static String encode(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private static RestExecutor.Binding binding(String subject, Set<String> pointers) {
        return new RestExecutor.Binding(true, true, Set.of(subject), Set.of(subject), "service",
                Map.of("key", "fixture:product"), pointers, true);
    }

    @Override
    public void close() throws Exception {
        try {
            tomcat.stop();
            tomcat.destroy();
        } finally {
            upstream.stop(0);
        }
    }
}
