package io.api2agent.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.sun.net.httpserver.HttpServer;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.RestExecutor;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.security.JwtFixture.bearer;
import static io.api2agent.security.JwtFixture.date;
import static org.junit.jupiter.api.Assertions.*;

class InboundSecurityTest {
    private static final String AUDIENCE = "api2agent-fixture";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String OPENAPI = """
            {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
             "components":{"securitySchemes":{"token":{"type":"http","scheme":"bearer"}}},
             "paths":{"/products/{id}":{"get":{"operationId":"getProduct","security":[{"token":[]}],
               "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}},
                {"name":"tenant","in":"query","schema":{"type":"string"}}],
               "responses":{"204":{"description":"No content"}}}}}}
            """;

    @TempDir Path directory;

    @Test
    void rejectsUnverifiedTokensBeforeBusinessHttpAndUsesOnlyTheReviewedOutboundCredential() throws Exception {
        try (var fixture = new ProductFixture(directory)) {
            var allowed = bearer("reader-a", AUDIENCE);
            var cases = List.of(List.<String>of(), List.of("Bearer malformed"), List.of(allowed.getFirst(), allowed.getFirst()),
                    List.of(allowed.getFirst() + ", " + allowed.getFirst()), List.of("Basic example"),
                    List.of("Bearer " + "a".repeat(8192)),
                    bearer("reader-a", "upstream-fixture"), bearer("reader-a", AUDIENCE, claims -> claims.audience((String) null)),
                    bearer("reader-a", AUDIENCE, claims -> claims.issuer("https://other.example.test")),
                    bearer("reader-a", AUDIENCE, claims -> claims.expirationTime(date(-1))),
                    bearer("reader-a", AUDIENCE, claims -> claims.expirationTime(date(0))),
                    bearer("reader-a", AUDIENCE, claims -> claims.expirationTime(null)),
                    bearer("reader-a", AUDIENCE, claims -> claims.notBeforeTime(date(1))),
                    bearer("reader-a", AUDIENCE, claims -> claims.issueTime(date(1))),
                    bearer("reader-a", AUDIENCE, claims -> claims.claim("typ", "ID")),
                    bearer(null, AUDIENCE), bearer("reader-a", AUDIENCE, claims -> claims.claim("sub", 16)),
                    bearer("reader-a", AUDIENCE, JWSAlgorithm.RS256, JOSEObjectType.JWT, JwtFixture.UNTRUSTED, claims -> {}),
                    bearer("reader-a", AUDIENCE, JWSAlgorithm.RS512, JOSEObjectType.JWT, JwtFixture.TRUSTED, claims -> {}),
                    List.of("Bearer " + new PlainJWT(new JWTClaimsSet.Builder().subject("reader-a").build()).serialize()));
            for (var rejected : cases) {
                assertEquals(RestExecutor.Code.AUTHENTICATION_REQUIRED,
                        fixture.invocation.execute(rejected, "getProduct", arguments("p-1")).code());
            }
            assertEquals(0, fixture.requests.get());
            assertEquals(0, fixture.lookups.get());
            assertNull(fixture.invocation.execute(allowed, "getProduct", arguments("p-1")).code());
            assertEquals("Bearer fixture-business-credential", fixture.outboundAuthorization.get());
            assertEquals(1, fixture.requests.get());
            assertEquals(1, fixture.lookups.get());
        }
    }

    @Test
    void permitsOnlyExplicitIdentityAndExactConcreteRoutesForEachVerifiedSubject() throws Exception {
        try (var fixture = new ProductFixture(directory)) {
            var alice = bearer("reader-a", AUDIENCE, JWSAlgorithm.RS256, new JOSEObjectType("at+jwt"),
                    JwtFixture.TRUSTED, claims -> claims.claim("typ", null));
            var bob = bearer("reader-b", AUDIENCE);
            var outsider = bearer("outsider", AUDIENCE, claims -> claims.claim("preferred_username", "reader-a"));
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(outsider, "getProduct", arguments("p-1")).code());
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(alice, "getProduct", arguments("p-2")).code());
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(bob, "getProduct", arguments("p-1")).code());
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(alice, "getProduct", arguments("reports")).code());
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(alice, "getProduct", arguments("p-10")).code());
            assertEquals(RestExecutor.Code.OPERATION_NOT_FOUND,
                    fixture.invocation.execute(bearer("stranger", AUDIENCE), "getProduct", arguments("p-1")).code());
            assertEquals(0, fixture.requests.get());
            assertEquals(0, fixture.lookups.get());
            assertNull(fixture.invocation.execute(alice, "getProduct", arguments("p-1")).code());
            assertNull(fixture.invocation.execute(bob, "getProduct", arguments("p-2")).code());
            assertEquals(2, fixture.requests.get());
            assertEquals(2, fixture.lookups.get());
        }
    }

    @Test
    void rejectsAmbiguousRouteConfigurationAndDeniesAnUnconfiguredPolicy() {
        for (var path : List.of("/products/*", "/products/{id}", "/products/../p-1", "/products/%2Fp-1",
                "/products//p-1", "/products/p-1?private=true", "https://example.test/products/p-1")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new ReviewedResourceScope.Grant("reader-a", "getProduct", "product-reader", path));
        }
        var policy = new ReviewedResourceScope(Set.of(new ReviewedResourceScope.Grant(
                "reader-a", "getProduct", "product-reader", "/products/p-1")));
        assertFalse(policy.permits("reader-a", "getProduct", "another-identity", null, "/products/p-1"));
        assertFalse(policy.permits("reader-a", "otherOperation", "product-reader", null, "/products/p-1"));
        assertFalse(new ReviewedResourceScope(Set.of()).permits("reader-a", "getProduct", "product-reader", null, "/products/p-1"));
    }

    @Test
    void boundsConcurrentVerificationAcrossTrustConfigurations() throws Exception {
        var clock = new PausedClock(20);
        var authenticator = new JwtCallerAuthentication(JwtFixture.ISSUER, AUDIENCE, JwtFixture.publicKey(), clock);
        var other = new JwtCallerAuthentication(JwtFixture.ISSUER, AUDIENCE, JwtFixture.publicKey(), JwtFixture.CLOCK);
        var authorization = bearer("reader-a", AUDIENCE);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var active = new ArrayList<Future<JwtCallerAuthentication.VerifiedPrincipal>>();
            try {
                for (int i = 0; i < 20; i++) {
                    active.add(workers.submit(() -> authenticator.authenticate(authorization)));
                }
                assertTrue(clock.entered.await(10, TimeUnit.SECONDS));
                assertNull(other.authenticate(authorization));
            } finally {
                clock.resume.countDown();
            }
            for (var result : active) {
                assertNotNull(result.get(10, TimeUnit.SECONDS));
            }
        }
        assertNotNull(other.authenticate(authorization));
    }

    @Test
    void deniesCallerSelectedTenantBeforeCredentialLookupOrBusinessHttp() throws Exception {
        try (var fixture = new ProductFixture(directory)) {
            var alice = bearer("reader-a", AUDIENCE);
            var callerSelected = JSON.readTree("""
                    {"parameters":{"path":{"id":"p-1"},"query":{"tenant":"another-tenant"}}}
                    """);
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(alice, "getProduct", callerSelected).code());
            assertEquals(0, fixture.requests.get());
            assertEquals(0, fixture.lookups.get());
            var emptyQuery = JSON.readTree("""
                    {"parameters":{"path":{"id":"p-1"},"query":{}}}
                    """);
            assertNull(fixture.invocation.execute(alice, "getProduct", emptyQuery).code());
            assertEquals(1, fixture.requests.get());
            var reviewedTenant = JSON.readTree("""
                    {"parameters":{"path":{"id":"p-3"},"query":{"tenant":"reviewed-tenant"}}}
                    """);
            assertEquals(RestExecutor.Code.ACCESS_DENIED, fixture.invocation.execute(alice, "getProduct", arguments("p-3")).code());
            assertNull(fixture.invocation.execute(alice, "getProduct", reviewedTenant).code());
            assertEquals(2, fixture.requests.get());
        }
    }

    private static JsonNode arguments(String id) {
        var input = JSON.createObjectNode();
        input.putObject("parameters").putObject("path").put("id", id);
        return input;
    }

    private static final class ProductFixture implements AutoCloseable {
        private final AtomicInteger requests = new AtomicInteger();
        private final AtomicInteger lookups = new AtomicInteger();
        private final AtomicReference<String> outboundAuthorization = new AtomicReference<>();
        private final HttpServer server;
        private final SecuredInvocation invocation;

        private ProductFixture(Path directory) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    requests.incrementAndGet();
                    outboundAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                    exchange.sendResponseHeaders(204, -1);
                }
            });
            var review = """
                    {"version":1,"metadataReviewed":true,"operations":{"getProduct":{
                    "serverUrl":"https://127.0.0.1:%d","securityAlternative":0,"confirmedNoAuthentication":false}}}
                    """.formatted(server.getAddress().getPort());
            var converter = new LocalOpenApiConverter();
            var artifact = converter.export(converter.inspect(Files.writeString(directory.resolve("products.json"), OPENAPI)),
                    Files.writeString(directory.resolve("review.json"), review));
            var binding = new RestExecutor.Binding(true, true, Set.of("reader-a", "reader-b", "outsider"),
                    Set.of("reader-a", "reader-b"), "product-reader", Map.of("token", "memory:fixture-product"), Set.of(), true);
            var scopes = new ReviewedResourceScope(Set.of(
                    new ReviewedResourceScope.Grant("reader-a", "getProduct", "product-reader", "/products/p-1"),
                    new ReviewedResourceScope.Grant("reader-b", "getProduct", "product-reader", "/products/p-2"),
                    new ReviewedResourceScope.Grant("reader-a", "getProduct", "product-reader", "/products/p-3",
                            JSON.readTree("{\"query\":{\"tenant\":\"reviewed-tenant\"}}"))));
            var executor = new RestExecutor(artifact, artifact.sha256(), Map.of("getProduct", binding),
                    RestExecutor.Limits.defaults(), scopes, credential -> {
                        lookups.incrementAndGet();
                        return "fixture-business-credential";
                    }, SSLContext.getDefault(), event -> {});
            invocation = new SecuredInvocation(new JwtCallerAuthentication(JwtFixture.ISSUER, AUDIENCE,
                    JwtFixture.publicKey(), JwtFixture.CLOCK), executor);
            server.start();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static final class PausedClock extends Clock {
        private final CountDownLatch entered;
        private final CountDownLatch resume = new CountDownLatch(1);

        private PausedClock(int callers) {
            entered = new CountDownLatch(callers);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant(), zone);
        }

        @Override
        public Instant instant() {
            entered.countDown();
            try {
                resume.await();
                return JwtFixture.NOW;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
    }
}
