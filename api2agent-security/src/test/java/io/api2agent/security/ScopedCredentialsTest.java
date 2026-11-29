package io.api2agent.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor.CredentialRequest;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;

class ScopedCredentialsTest {
    private static final URI BUSINESS = URI.create("https://catalog.example.test/api");
    private static final URI ISSUER = URI.create("https://login.example.test/realm");
    private static final URI ENDPOINT = URI.create("https://login.example.test/realm/token");
    private static final SecurityScheme OAUTH = new SecurityScheme("clientCredentials", null, null,
            "https://imported.example.test/untrusted");
    private static final SecurityScheme API_KEY = new SecurityScheme("apiKey", "header", "X-Catalog-Key", null);
    private static final SecurityScheme BASIC = new SecurityScheme("basic", null, null, null);
    private static final String REFERENCE = "env:CATALOG_KEY";
    private static final Duration BUDGET = Duration.ofSeconds(7);

    @Test
    void requiresTheReviewedOperationIdentityDestinationSchemeReferenceAndScopesBeforeLookup() throws IOException {
        var lookups = new AtomicInteger();
        var credentials = new ScopedCredentials(Set.of(binding("getCatalog", "reader", BUSINESS, API_KEY, Set.of(), null)),
                reference -> {
                    lookups.incrementAndGet();
                    return "fixture-key";
                });
        var alternateDestination = URI.create("https://catalog.example.test/another-api");
        var alternateHeader = new SecurityScheme("apiKey", "header", "X-Altered-Key", null);

        for (var denied : List.of(request("otherOperation", "reader", BUSINESS, API_KEY, REFERENCE, List.of()),
                request("getCatalog", "writer", BUSINESS, API_KEY, REFERENCE, List.of()),
                request("getCatalog", "reader", alternateDestination, API_KEY, REFERENCE, List.of()),
                request("getCatalog", "reader", BUSINESS, alternateHeader, REFERENCE, List.of()),
                request("getCatalog", "reader", BUSINESS, API_KEY, "env:OTHER_KEY", List.of()),
                request("getCatalog", "reader", BUSINESS, API_KEY, REFERENCE, List.of("write")))) {
            assertThrows(IOException.class, () -> credentials.resolve(denied));
        }
        assertEquals(0, lookups.get());
        assertEquals("fixture-key", credentials.resolve(request("getCatalog", "reader", BUSINESS,
                API_KEY, REFERENCE, List.of())));
        assertEquals(1, lookups.get());
    }

    @Test
    void encodesBasicAndRejectsUnsafeCredentialValues() throws IOException {
        var binding = binding("getCatalog", "reader", BUSINESS, BASIC, Set.of(), null);
        var request = request("getCatalog", "reader", BUSINESS, BASIC, REFERENCE, List.of());
        var credentials = new ScopedCredentials(Set.of(binding), reference -> "sample:user:pass");

        assertEquals(Base64.getEncoder().encodeToString("sample:user:pass".getBytes(StandardCharsets.UTF_8)),
                credentials.resolve(request));
        for (String invalid : Set.of("sample", ":pass", "sample:pass\r\nprivate")) {
            var unsafe = new ScopedCredentials(Set.of(binding), reference -> invalid);
            assertFalse(assertThrows(IOException.class, () -> unsafe.resolve(request)).toString().contains(invalid));
        }
    }

    @Test
    void deniesOAuthProfilesWithoutAReviewedTokenEndpoint() throws Exception {
        var binding = oauthBinding("getCatalog", "reader", BUSINESS, ISSUER, ENDPOINT, "client-a", "catalog.read");
        var noRoutes = new OutboundNetwork(Set.of(), SSLContext.getDefault());

        assertThrows(IllegalArgumentException.class, () -> new ScopedCredentials(Set.of(binding),
                reference -> "fixture-secret", noRoutes));
    }

    @Test
    void sendsASpringClientCredentialsRequestOnlyToTheReviewedEndpoint() throws IOException {
        var cacheClock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        var binding = oauthBinding("getCatalog", "reader", BUSINESS, ISSUER, ENDPOINT, "app+test", "catalog.read");
        var credentials = new ScopedCredentials(Set.of(binding), reference -> "fixture secret:&", (uri, headers, form, budget) -> {
            assertEquals(ENDPOINT, uri);
            assertTrue(budget.compareTo(BUDGET) <= 0 && budget.compareTo(BUDGET.minusSeconds(1)) > 0);
            assertEquals(Map.of("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                    "app%2Btest:fixture+secret%3A%26".getBytes(StandardCharsets.US_ASCII))), headers);
            assertEquals("grant_type=client_credentials&scope=catalog.read", new String(form, StandardCharsets.UTF_8));
            return token("outbound-1", 60, null);
        }, cacheClock, 2);

        assertEquals("outbound-1", credentials.resolve(request("getCatalog", "reader", BUSINESS,
                OAUTH, REFERENCE, List.of("catalog.read"))));
    }

    @Test
    void reacquiresBeforeExpiryAndSeparatesIncompatibleTokenProfiles() throws IOException {
        var clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        var first = oauthBinding("getCatalog", "reader", BUSINESS, ISSUER, ENDPOINT, "client-a", "catalog.read");
        var secondOrigin = URI.create("https://new-catalog.example.test/api");
        var secondIssuer = URI.create("https://login.example.test/other");
        var secondEndpoint = URI.create("https://login.example.test/other/token");
        var second = oauthBinding("getStock", "stock-reader", secondOrigin, secondIssuer, secondEndpoint,
                "client-b", "stock.read");
        var exchanges = new AtomicInteger();
        var credentials = new ScopedCredentials(Set.of(first, second), reference -> "fixture-secret",
                (uri, headers, form, budget) -> token("outbound-" + exchanges.incrementAndGet(), 20, null), clock, 2);
        var firstRequest = request("getCatalog", "reader", BUSINESS, OAUTH, REFERENCE, List.of("catalog.read"));
        var secondRequest = request("getStock", "stock-reader", secondOrigin, OAUTH, REFERENCE, List.of("stock.read"));

        assertEquals("outbound-1", credentials.resolve(firstRequest));
        assertEquals("outbound-1", credentials.resolve(firstRequest));
        assertEquals("outbound-2", credentials.resolve(secondRequest));
        clock.advance(Duration.ofSeconds(18));
        assertEquals("outbound-3", credentials.resolve(firstRequest));
        assertEquals(3, exchanges.get());
    }

    @Test
    void evictsTokensAtCapacity() throws IOException {
        var clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        var first = oauthBinding("getCatalog", "reader", BUSINESS, ISSUER, ENDPOINT, "client-a", "catalog.read");
        var second = oauthBinding("getStock", "reader", BUSINESS, ISSUER, ENDPOINT, "client-a", "stock.read");
        var exchanges = new AtomicInteger();
        var credentials = new ScopedCredentials(Set.of(first, second), reference -> "fixture-secret",
                (uri, headers, form, budget) -> token("outbound-" + exchanges.incrementAndGet(), 60, null), clock, 1);

        assertEquals("outbound-1", credentials.resolve(request("getCatalog", "reader", BUSINESS,
                OAUTH, REFERENCE, List.of("catalog.read"))));
        assertEquals("outbound-2", credentials.resolve(request("getStock", "reader", BUSINESS,
                OAUTH, REFERENCE, List.of("stock.read"))));
        assertEquals("outbound-3", credentials.resolve(request("getCatalog", "reader", BUSINESS,
                OAUTH, REFERENCE, List.of("catalog.read"))));
    }

    @Test
    void neverCachesAnUnexpectedOrMalformedTokenResponse() throws IOException {
        var binding = oauthBinding("getCatalog", "reader", BUSINESS, ISSUER, ENDPOINT, "client-a", "catalog.read");
        var request = request("getCatalog", "reader", BUSINESS, OAUTH, REFERENCE, List.of("catalog.read"));
        var attempts = new AtomicInteger();
        var responses = List.of(token("private-fixture-token", 60, "catalog.read write"),
                token("private-fixture-token", 60, "write"), token("private-fixture-token", 0, null),
                "{\"access_token\":\"private-fixture-token\",\"token_type\":\"other\",\"expires_in\":60}"
                        .getBytes(StandardCharsets.UTF_8),
                "{\"access_token\":\"private-fixture-token\",\"token_type\":\"Bearer\",\"expires_in\":60,\"expires_in\":90}"
                        .getBytes(StandardCharsets.UTF_8), token("outbound-success", 60, "catalog.read"));
        var credentials = new ScopedCredentials(Set.of(binding), reference -> "fixture-secret",
                (uri, headers, form, budget) -> responses.get(attempts.getAndIncrement()),
                new TestClock(Instant.parse("2026-01-01T00:00:00Z")), 2);

        for (int attempt = 0; attempt < responses.size() - 1; attempt++) {
            var failure = assertThrows(IOException.class, () -> credentials.resolve(request));
            assertFalse(failure.toString().contains("private-fixture-token"));
            assertFalse(failure.toString().contains("fixture-secret"));
            assertNull(failure.getCause());
        }
        assertEquals("outbound-success", credentials.resolve(request));
        assertEquals(responses.size(), attempts.get());
    }

    @Test
    void sessionRevocationAlsoDeniesFurtherOAuthAcquisition() throws IOException {
        String localReference = "memory:catalog";
        var binding = new ScopedCredentials.Binding("getCatalog", "reader", BUSINESS, "auth", OAUTH, localReference,
                Set.of("catalog.read"), new ScopedCredentials.OAuthClient(ISSUER, ENDPOINT, "client-a"));
        var clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        var exchanges = new AtomicInteger();
        try (var session = new MemorySecrets(clock, 1)) {
            session.put("catalog", "fixture-secret".toCharArray(), Duration.ofMinutes(5));
            var credentials = new ScopedCredentials(Set.of(binding), SecretProviders.local(Set.of(), session),
                    (uri, headers, form, budget) -> token("outbound-" + exchanges.incrementAndGet(), 60, null), clock, 2);
            var request = request("getCatalog", "reader", BUSINESS, OAUTH, localReference, List.of("catalog.read"));

            assertEquals("outbound-1", credentials.resolve(request));
            session.revoke("catalog");
            assertThrows(IOException.class, () -> credentials.resolve(request));
            assertEquals(1, exchanges.get());
        }
    }

    private static ScopedCredentials.Binding binding(String operation, String identity, URI destination,
            SecurityScheme scheme, Set<String> scopes, ScopedCredentials.OAuthClient client) {
        return new ScopedCredentials.Binding(operation, identity, destination, "auth", scheme, REFERENCE, scopes, client);
    }

    private static ScopedCredentials.Binding oauthBinding(String operation, String identity, URI destination,
            URI issuer, URI endpoint, String client, String scope) {
        return binding(operation, identity, destination, OAUTH, Set.of(scope),
                new ScopedCredentials.OAuthClient(issuer, endpoint, client));
    }

    private static CredentialRequest request(String operation, String identity, URI destination,
            SecurityScheme scheme, String reference, List<String> scopes) {
        return new CredentialRequest(operation, identity, destination, "auth", scheme, reference, scopes, BUDGET);
    }

    private static byte[] token(String value, int expiry, String scope) {
        String scopeField = scope == null ? "" : ",\"scope\":\"" + scope + "\"";
        return ("{\"access_token\":\"" + value + "\",\"token_type\":\"Bearer\",\"expires_in\":"
                + expiry + scopeField + "}").getBytes(StandardCharsets.UTF_8);
    }
}
