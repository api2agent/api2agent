package io.api2agent.security;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class KeycloakFixtureCheck {
    @Test
    void acceptsFixtureKeycloakAccessTokenOnlyForConfiguredAudience() throws Exception {
        var issuer = URI.create(System.getProperty("api2agent.keycloak.fixture"));
        assertEquals("http", issuer.getScheme());
        assertEquals("127.0.0.1", issuer.getHost());
        assertEquals("/realms/api2agent-fixture", issuer.getRawPath());
        assertNull(issuer.getRawUserInfo());
        assertNull(issuer.getRawQuery());
        assertNull(issuer.getRawFragment());
        var secret = System.getenv("API2AGENT_KEYCLOAK_FIXTURE_SECRET");
        assertNotNull(secret);
        var oidc = issuer + "/protocol/openid-connect";
        var certsRequest = HttpRequest.newBuilder(URI.create(oidc + "/certs")).timeout(Duration.ofSeconds(10)).build();
        var tokenRequest = HttpRequest.newBuilder(URI.create(oidc + "/token")).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&client_id=fixture-reader&client_secret="
                        + URLEncoder.encode(secret, StandardCharsets.UTF_8))).build();
        var json = JsonMapper.builder().build();
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            var certs = client.send(certsRequest, HttpResponse.BodyHandlers.ofString());
            var token = client.send(tokenRequest, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, certs.statusCode());
            assertEquals(200, token.statusCode());
            var publicKey = JWKSet.parse(certs.body()).getKeys().stream().filter(RSAKey.class::isInstance)
                    .map(RSAKey.class::cast).filter(key -> KeyUse.SIGNATURE.equals(key.getKeyUse()))
                    .filter(key -> JWSAlgorithm.RS256.equals(key.getAlgorithm())).findFirst().orElseThrow().toRSAPublicKey();
            var credential = json.readTree(token.body()).path("access_token");
            assertTrue(credential.isTextual());
            var authorization = List.of("Bearer " + credential.textValue());
            var authenticated = new JwtCallerAuthentication(issuer, "api2agent-fixture", publicKey, Clock.systemUTC())
                    .authenticate(authorization);
            assertNotNull(authenticated);
            assertEquals("82ada4d1-d199-4259-a251-b0a8e66681dd", authenticated.subject());
            assertNull(new JwtCallerAuthentication(issuer, "api2agent-other", publicKey, Clock.systemUTC())
                    .authenticate(authorization));
        }
    }
}
