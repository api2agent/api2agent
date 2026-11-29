package io.api2agent.rest;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import io.api2agent.openapi.CatalogArtifact;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.rest.RestExecutor.Code.*;
import static io.api2agent.rest.RestExecutorTest.JSON;
import static org.junit.jupiter.api.Assertions.*;

class ExecutionDecisionsTest {
    private static final String ID = "getProduct";
    private static final String INPUT = """
            {"parameters":{"path":{"id":"p-1"}}}
            """;

    @TempDir Path directory;
    final AtomicInteger lookups = new AtomicInteger();

    @Test
    void e02ThroughE08DenyWithoutBusinessRequests() throws Exception {
        try (var fixture = new Fixture(null, exchange -> respond(exchange, 200, "application/json", "{}"))) {
            var artifact = artifact(fixture.url());
            var executor = executor(artifact, binding(true, true), limits(2, 60), credential -> {
                lookups.incrementAndGet();
                throw new IOException("Synthetic provider detail");
            });
            assertEquals(AUTHENTICATION_REQUIRED, invoke(executor, null, ID, INPUT).code());
            assertEquals(ACCESS_DENIED, invoke(executor, "outsider", ID, INPUT).code());
            assertEquals(ACCESS_DENIED, invoke(executor, "reader", ID, INPUT.replace("p-1", "out-of-scope")).code());
            assertEquals(OPERATION_NOT_FOUND, invoke(executor, "reader", "unknown", INPUT).code());
            assertEquals(ACCESS_DENIED, invoke(executor(artifact, binding(false, true), limits(2, 60), this::key),
                    "reader", ID, INPUT).code());
            assertEquals(ACCESS_DENIED, invoke(executor(artifact, binding(true, false), limits(2, 60), this::key),
                    "reader", ID, INPUT).code());
            for (String invalid : List.of("{}", INPUT.replace("\"p-1\"", "1"),
                    INPUT.replace("\"path\"", "\"headers\""), INPUT.replace("p-1", ".."),
                    INPUT.replace("\"path\":", "\"headers\":{\"Authorization\":\"override\"},\"path\":"),
                    INPUT.replace("p-1", "x".repeat(2048)))) {
                assertEquals(INVALID_ARGUMENTS, invoke(executor, "reader", ID, invalid).code());
            }
            var outside = executor(artifact("https://example.invalid"), binding(true, true), limits(2, 60), this::key);
            assertEquals(ACCESS_DENIED, invoke(outside, "reader", ID, INPUT).code());
            assertEquals(0, lookups.get());
            assertEquals(0, fixture.requests.get());
            var credentialFailure = invoke(executor, "reader", ID, INPUT);
            assertEquals(UPSTREAM_AUTH_FAILED, credentialFailure.code());
            assertFalse(credentialFailure.toString().contains("provider detail"));
            assertEquals(1, lookups.get());
            assertEquals(0, fixture.requests.get());
            assertThrows(IllegalArgumentException.class, () -> new RestExecutor(artifact, "unreviewed",
                    Map.of(ID, binding(true, true)), limits(2, 60), (p, o, i, a, path) -> true, this::key,
                    SSLContext.getDefault(), event -> {}));
        }
    }

    @Test
    void e09ExplicitAnonymousAndDocumentedNoContent() throws Exception {
        try (var fixture = new Fixture(null, exchange -> respond(exchange, 204, null, ""))) {
            var source = RestExecutorTest.SPEC.replace("[{\"key\":[]}]", "[{}]");
            var artifact = artifact(fixture.url(), source, true);
            var anonymous = new RestExecutor.Binding(true, true, Set.of("reader"), Set.of("reader"),
                    "anonymous", Map.of(), Set.of(), true);
            var result = invoke(executor(artifact, anonymous, limits(2, 60), this::key), "reader", ID, INPUT);
            assertNull(result.code());
            assertEquals(204, result.upstreamStatus());
            assertNull(result.body());
            assertEquals(0, lookups.get());
            assertEquals(1, fixture.requests.get());
        }
    }

    @Test
    void e10ThroughE12AndE15NormalizeUpstreamOutcomes() throws Exception {
        record Scenario(int status, String media, String body, RestExecutor.Code expected) {}
        var scenarios = List.of(
                new Scenario(401, null, "upstream-private", UPSTREAM_AUTH_FAILED),
                new Scenario(403, null, "upstream-private", UPSTREAM_AUTH_FAILED),
                new Scenario(429, null, "upstream-private", RATE_LIMIT_EXCEEDED),
                new Scenario(503, null, "upstream-private", UPSTREAM_UNAVAILABLE),
                new Scenario(302, null, "upstream-private", UPSTREAM_UNAVAILABLE),
                new Scenario(201, "application/json", "{\"id\":\"p-1\"}", RESPONSE_SCHEMA_MISMATCH),
                new Scenario(200, "text/plain", "{\"id\":\"p-1\"}", RESPONSE_SCHEMA_MISMATCH),
                new Scenario(200, "application/json", "{\"id\":false}", RESPONSE_SCHEMA_MISMATCH),
                new Scenario(200, "application/json", "{\"id\":\"p-1\",\"id\":\"duplicate\"}", RESPONSE_SCHEMA_MISMATCH),
                new Scenario(200, "application/json", "{\"id\":\"p-1\"}{}", RESPONSE_SCHEMA_MISMATCH));
        var current = new AtomicReference<Scenario>();
        try (var redirect = new Fixture(null, exchange -> respond(exchange, 204, null, ""));
             var fixture = new Fixture(null, exchange -> {
                 var scenario = current.get();
                 exchange.getResponseHeaders().set("Location", redirect.url().replace("https:", "http:"));
                 respond(exchange, scenario.status(), scenario.media(), scenario.body());
             })) {
            var events = new java.util.concurrent.CopyOnWriteArrayList<RestExecutor.Event>();
            var delivered = new CountDownLatch(scenarios.size());
            var artifact = artifact(fixture.url());
            var executor = new RestExecutor(artifact, artifact.sha256(), Map.of(ID, binding(true, true)),
                    limits(2, 60), (p, o, i, a, path) -> true, this::key, SSLContext.getDefault(), event -> {
                        events.add(event);
                        delivered.countDown();
                    });
            int count = 0;
            for (var scenario : scenarios) {
                current.set(scenario);
                var result = invoke(executor, "reader", ID, INPUT);
                assertEquals(scenario.expected(), result.code());
                assertEquals(scenario.status(), result.upstreamStatus());
                assertNull(result.body());
                assertEquals(++count, lookups.get());
                assertEquals(count, fixture.requests.get());
            }
            assertEquals(0, redirect.requests.get());
            assertTrue(delivered.await(4, TimeUnit.SECONDS));
            assertEquals(scenarios.size(), events.size());
            assertNotNull(events.getFirst().timestamp());
            assertTrue(events.getFirst().actor().matches("[0-9a-f]{32}"));
            assertEquals(1, events.stream().map(RestExecutor.Event::actor).distinct().count());
            assertFalse(events.toString().contains("reader"));
            assertFalse(events.toString().contains("fixture-value"));
            assertFalse(events.toString().contains("upstream-private"));
            assertFalse(events.toString().contains("p-1"));
        }
    }

    @Test
    void e13AndE16BoundTimeConcurrencyAndPerPrincipalRate() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var fixture = new Fixture(null, exchange -> {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        }); var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var timeout = new RestExecutor.Limits(Duration.ofSeconds(1), Duration.ofMillis(1000), 1024, 1024, 1, 2);
            var executor = executor(artifact(fixture.url()), binding(true, true), timeout, this::key);
            try {
                var first = callers.submit(() -> invoke(executor, "reader", ID, INPUT));
                assertTrue(entered.await(4, TimeUnit.SECONDS));
                var denied = invoke(executor, "reader", ID, INPUT);
                assertEquals(RATE_LIMIT_EXCEEDED, denied.code());
                assertEquals(RestExecutor.LimitCategory.CONCURRENCY, denied.limit());
                assertEquals(UPSTREAM_TIMEOUT, first.get(4, TimeUnit.SECONDS).code());
                assertEquals(1, fixture.requests.get());
                assertEquals(1, lookups.get());
            } finally {
                release.countDown();
            }
        }
        try (var fixture = new Fixture(null, exchange -> respond(exchange, 204, null, ""))) {
            var executor = executor(artifact(fixture.url()), binding(true, true), limits(2, 1), this::key);
            assertNull(invoke(executor, "reader", ID, INPUT).code());
            var limited = invoke(executor, "reader", ID, INPUT);
            assertEquals(RATE_LIMIT_EXCEEDED, limited.code());
            assertEquals(RestExecutor.LimitCategory.PRINCIPAL_RATE, limited.limit());
            assertEquals(1, fixture.requests.get());
            assertEquals(2, lookups.get());
        }
    }

    @Test
    void e14EnforcesTheDecodedByteBoundary() throws Exception {
        var payload = new AtomicReference<>("{\"id\":\"p-1\",\"extra\":\"" + "x".repeat(39) + "\"}");
        try (var fixture = new Fixture(null, exchange -> {
            var bytes = new ByteArrayOutputStream();
            try (var gzip = new GZIPOutputStream(bytes)) {
                gzip.write(payload.get().getBytes(StandardCharsets.UTF_8));
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(200, bytes.size());
            bytes.writeTo(exchange.getResponseBody());
        })) {
            var limits = new RestExecutor.Limits(Duration.ofSeconds(1), Duration.ofSeconds(4), 1024,
                    payload.get().getBytes(StandardCharsets.UTF_8).length, 2, 60);
            var executor = executor(artifact(fixture.url()), binding(true, true), limits, this::key);
            assertNull(invoke(executor, "reader", ID, INPUT).code());
            payload.set(payload.get() + " ");
            var oversized = invoke(executor, "reader", ID, INPUT);
            assertEquals(RESPONSE_TOO_LARGE, oversized.code());
            assertNull(oversized.body());
            assertEquals(2, fixture.requests.get());
            assertEquals(2, lookups.get());
        }
    }

    @Test
    void slowAuditCannotHoldTheCallerAndTimedOutCredentialCannotSend() throws Exception {
        var auditEntered = new CountDownLatch(1);
        var auditRelease = new CountDownLatch(1);
        var credentialEntered = new CountDownLatch(1);
        var credentialRelease = new CountDownLatch(1);
        var providerReturned = new CountDownLatch(1);
        try (var fixture = new Fixture(null, exchange -> respond(exchange, 204, null, ""));
             var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var artifact = artifact(fixture.url());
            var limits = new RestExecutor.Limits(Duration.ofSeconds(1), Duration.ofMillis(750), 1024, 1024, 1, 60);
            var executor = new RestExecutor(artifact, artifact.sha256(), Map.of(ID, binding(true, true)), limits,
                    (p, o, i, a, path) -> true, credential -> {
                        lookups.incrementAndGet();
                        credentialEntered.countDown();
                        try {
                            while (credentialRelease.getCount() != 0) {
                                try {
                                    credentialRelease.await();
                                } catch (InterruptedException ignored) {
                                }
                            }
                            return "fixture-value";
                        } finally {
                            providerReturned.countDown();
                        }
                    }, SSLContext.getDefault(), event -> {
                        auditEntered.countDown();
                        try {
                            auditRelease.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException stopped) {
                            Thread.currentThread().interrupt();
                        }
                    });
            try {
                var call = callers.submit(() -> invoke(executor, "reader", ID, INPUT));
                assertTrue(credentialEntered.await(4, TimeUnit.SECONDS));
                assertEquals(UPSTREAM_TIMEOUT, call.get(3, TimeUnit.SECONDS).code());
                assertTrue(auditEntered.await(3, TimeUnit.SECONDS));
                assertEquals(RestExecutor.LimitCategory.CONCURRENCY, invoke(executor, "reader", ID, INPUT).limit());
                credentialRelease.countDown();
                assertTrue(providerReturned.await(3, TimeUnit.SECONDS));
                assertEquals(1, lookups.get());
                assertEquals(0, fixture.requests.get());
            } finally {
                auditRelease.countDown();
                credentialRelease.countDown();
            }
        }
    }

    @Test
    void e17ReportsOneAmbiguousWriteInTheIsolatedTransportHarness() throws Exception {
        var lookedUp = new AtomicInteger();
        try (var fixture = new Fixture(null, exchange -> {
            assertEquals("POST", exchange.getRequestMethod());
            assertEquals("fixture-value", exchange.getRequestHeaders().getFirst("X-Product-Key"));
        })) {
            var raw = new Arguments.Request("POST", java.net.URI.create(fixture.url()), "/products",
                    List.of(), Map.of(), List.of(), null);
            var artifact = artifact(fixture.url());
            var prepared = ReviewedOperation.load(artifact, artifact.sha256(), Map.of(ID, binding(true, true))).get(ID);
            var tls = SSLContext.getDefault();
            try (var deadline = new Deadline(Duration.ofSeconds(3))) {
                var socket = DirectTransport.connect(raw, true, tls, deadline, 1000);
                var authorized = Credentials.apply(raw, prepared, credential -> {
                    lookedUp.incrementAndGet();
                    return "fixture-value";
                }, deadline);
                assertEquals(OUTCOME_UNKNOWN, DirectTransport.exchange(socket, authorized, deadline,
                        response -> fail("The fixture drops its response")).code());
            }
            assertEquals(1, fixture.requests.get());
            assertEquals(1, lookedUp.get());
        }
    }

    @Test
    void e19VerifiesTlsHostnameBeforeCredentialAccess() throws Exception {
        var tls = tlsContexts();
        try (var fixture = new Fixture(tls[0], exchange -> respond(exchange, 204, null, ""))) {
            var binding = RestExecutorTest.binding(true, true, false);
            var wrong = artifact(fixture.url());
            var rejected = new RestExecutor(wrong, wrong.sha256(), Map.of(ID, binding), limits(2, 60),
                    (p, o, i, a, path) -> true, this::key, tls[1], event -> {});
            assertEquals(UPSTREAM_UNAVAILABLE, invoke(rejected, "reader", ID, INPUT).code());
            assertEquals(0, lookups.get());
            assertEquals(0, fixture.requests.get());

            var right = artifact("https://localhost:" + fixture.server.getAddress().getPort());
            var accepted = new RestExecutor(right, right.sha256(), Map.of(ID, binding), limits(2, 60),
                    (p, o, i, a, path) -> true, this::key, tls[1], event -> {});
            assertNull(invoke(accepted, "reader", ID, INPUT).code());
            assertEquals(1, lookups.get());
            assertEquals(1, fixture.requests.get());
        }
    }

    @Test
    void tokenExchangeUsesTheExactTlsEndpointAndBoundsTheResponse() throws Exception {
        var tls = tlsContexts();
        var status = new AtomicInteger(200);
        var payload = new AtomicReference<>("{\"token_type\":\"Bearer\"}");
        var observed = new AtomicReference<List<String>>();
        try (var redirected = new Fixture(tls[0], exchange -> respond(exchange, 200, "application/json", "{}"));
             var fixture = new Fixture(tls[0], exchange -> {
                 observed.set(List.of(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                         exchange.getRequestHeaders().getFirst("Authorization"),
                         new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                 exchange.getResponseHeaders().set("Location", redirected.url());
                 respond(exchange, status.get(), "application/json", payload.get());
             })) {
            var endpoint = java.net.URI.create("https://localhost:" + fixture.server.getAddress().getPort() + "/oidc/token");
            var network = OutboundNetwork.tokenFixture(tls[1], endpoint);
            var headers = Map.of("Authorization", "Basic Zml4dHVyZTpmaXh0dXJl");
            var content = "grant_type=client_credentials&scope=catalog.read".getBytes(StandardCharsets.UTF_8);
            assertEquals(payload.get(), new String(network.postForm(endpoint, headers, content, Duration.ofSeconds(3)),
                    StandardCharsets.UTF_8));
            assertEquals(List.of("POST", "/oidc/token", headers.get("Authorization"),
                    new String(content, StandardCharsets.UTF_8)), observed.get());
            assertThrows(IOException.class, () -> network.postForm(endpoint.resolve("other"), headers, content,
                    Duration.ofSeconds(3)));
            assertEquals(1, fixture.requests.get());
            status.set(302);
            assertThrows(IOException.class, () -> network.postForm(endpoint, headers, content, Duration.ofSeconds(3)));
            assertEquals(0, redirected.requests.get());
            status.set(200);
            payload.set(" ".repeat(65_537));
            assertThrows(IOException.class, () -> network.postForm(endpoint, headers, content, Duration.ofSeconds(3)));
            assertEquals(3, fixture.requests.get());
        }
    }

    @Test
    void productionDeniesAnUnconfiguredRouteBeforeCredentialAccess() throws Exception {
        try (var fixture = new Fixture(null, exchange -> respond(exchange, 204, null, ""))) {
            var artifact = artifact(fixture.url());
            var network = new OutboundNetwork(Set.of(), SSLContext.getDefault());
            var executor = new RestExecutor(artifact, artifact.sha256(),
                    Map.of(ID, RestExecutorTest.binding(true, true, false)), limits(2, 60),
                    (p, o, i, a, path) -> true, this::key, network, event -> {});
            assertEquals(ACCESS_DENIED, invoke(executor, "reader", ID, INPUT).code());
            assertEquals(0, lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    private SSLContext[] tlsContexts() throws Exception {
        Path keys = directory.resolve("fixture.p12");
        String executable = System.getProperty("os.name").startsWith("Windows") ? "keytool.exe" : "keytool";
        String password = java.util.UUID.randomUUID().toString();
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "-genkeypair", "-keyalg", "EC", "-alias", "fixture", "-storetype", "PKCS12",
                "-keystore", keys.toString(), "-storepass", password, "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost", "-validity", "1").redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            fail("Fixture certificate creation timed out");
        }
        assertEquals(0, process.exitValue());
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(keys)) {
            store.load(input, password.toCharArray());
        }
        var managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(store, password.toCharArray());
        var server = SSLContext.getInstance("TLS");
        server.init(managers.getKeyManagers(), null, null);

        var trustStore = KeyStore.getInstance("PKCS12");
        trustStore.load(null, null);
        trustStore.setCertificateEntry("fixture", store.getCertificate("fixture"));
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(trustStore);
        var client = SSLContext.getInstance("TLS");
        client.init(null, trust.getTrustManagers(), null);
        return new SSLContext[]{server, client};
    }

    private CatalogArtifact artifact(String url) throws Exception {
        return artifact(url, RestExecutorTest.SPEC, false);
    }

    private CatalogArtifact artifact(String url, String source, boolean anonymous) throws Exception {
        return RestExecutorTest.artifact(directory, url, source, anonymous);
    }

    private static RestExecutor.Binding binding(boolean enabled, boolean read) {
        return RestExecutorTest.binding(enabled, read, true);
    }

    private static RestExecutor.Limits limits(int concurrency, int rate) {
        return new RestExecutor.Limits(Duration.ofSeconds(2), Duration.ofSeconds(5), 1024, 1024, concurrency, rate);
    }

    private RestExecutor executor(CatalogArtifact artifact, RestExecutor.Binding binding, RestExecutor.Limits limits,
                                  RestExecutor.CredentialProvider provider) throws Exception {
        return new RestExecutor(artifact, artifact.sha256(), Map.of(ID, binding), limits,
                (p, o, i, a, path) -> path.equals("/products/p-1"), provider,
                SSLContext.getDefault(), event -> {});
    }

    private String key(RestExecutor.CredentialRequest credential) {
        assertEquals("fixture:product", credential.reference());
        assertEquals("key", credential.schemeId());
        lookups.incrementAndGet();
        return "fixture-value";
    }

    private static RestExecutor.Result invoke(RestExecutor executor, String principal, String operation, String input)
            throws Exception {
        return executor.execute(principal, operation, JSON.readTree(input));
    }

    private static void respond(HttpExchange exchange, int status, String media, String payload) throws IOException {
        if (media != null) {
            exchange.getResponseHeaders().set("Content-Type", media);
        }
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, data.length == 0 ? -1 : data.length);
        if (data.length != 0) {
            exchange.getResponseBody().write(data);
        }
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger requests = new AtomicInteger();

        Fixture(SSLContext tls, com.sun.net.httpserver.HttpHandler handler) throws IOException {
            var address = tls == null ? new InetSocketAddress("127.0.0.1", 0)
                    : new InetSocketAddress(java.net.InetAddress.getAllByName("localhost")[0], 0);
            if (tls == null) {
                server = HttpServer.create(address, 0);
            } else {
                var secure = HttpsServer.create(address, 0);
                secure.setHttpsConfigurator(new HttpsConfigurator(tls));
                server = secure;
            }
            server.createContext("/", exchange -> {
                try (exchange) {
                    requests.incrementAndGet();
                    handler.handle(exchange);
                }
            });
            server.start();
        }

        String url() {
            String host = server.getAddress().getAddress().getHostAddress();
            return "https://" + (host.indexOf(':') >= 0 ? "[::1]" : host) + ":" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
