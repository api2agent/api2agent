package io.api2agent.studio;

import io.api2agent.security.AdminBoundary;
import io.api2agent.security.JwtCallerAuthentication;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

final class StudioLogin {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
    private static final String SUBJECT = "studio-local-administrator";
    private final AtomicBoolean available = new AtomicBoolean(true);
    private final String nonce = nonce();
    private final String authorization;
    private final AdminBoundary boundary;

    StudioLogin(URI origin) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var keys = generator.generateKeyPair();
        var issuer = origin.resolve("/studio");
        var clock = Clock.systemUTC();
        Instant expires = clock.instant().plus(Duration.ofMinutes(10));
        var header = StudioJson.JSON.createObjectNode().put("alg", "RS256").put("typ", "at+jwt");
        var claims = StudioJson.JSON.createObjectNode().put("iss", issuer.toString()).put("aud", issuer.toString())
                .put("sub", SUBJECT).put("exp", expires.getEpochSecond());
        String unsigned = encode(header.toString()) + "." + encode(claims.toString());
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(keys.getPrivate());
        signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        authorization = "Bearer " + unsigned + "." + BASE64.encodeToString(signature.sign());
        boundary = AdminBoundary.local(origin,
                new JwtCallerAuthentication(issuer, issuer.toString(), (RSAPublicKey) keys.getPublic(), clock), Set.of(SUBJECT));
    }

    AdminBoundary boundary() {
        return boundary;
    }

    URI launchUri(URI origin) {
        return origin.resolve("/studio/#bootstrap=" + nonce);
    }

    List<String> consume(String candidate) {
        if (candidate.length() != nonce.length() || !MessageDigest.isEqual(nonce.getBytes(StandardCharsets.UTF_8),
                candidate.getBytes(StandardCharsets.UTF_8)) || !available.compareAndSet(true, false)) {
            return List.of();
        }
        return List.of(authorization);
    }

    static String nonce() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return BASE64.encodeToString(bytes);
    }

    private static String encode(String value) {
        return BASE64.encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
