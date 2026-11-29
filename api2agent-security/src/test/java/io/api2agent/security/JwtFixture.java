package io.api2agent.security;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.net.URI;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;

final class JwtFixture {
    static final URI ISSUER = URI.create("https://identity.example.test/realms/fixture");
    static final Instant NOW = Instant.parse("2026-11-29T10:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    static final KeyPair TRUSTED = keys();
    static final KeyPair UNTRUSTED = keys();

    private JwtFixture() {}

    static RSAPublicKey publicKey() {
        return (RSAPublicKey) TRUSTED.getPublic();
    }

    static List<String> bearer(String subject, String audience) throws Exception {
        return bearer(subject, audience, claims -> {});
    }

    static List<String> bearer(String subject, String audience, Consumer<JWTClaimsSet.Builder> customize) throws Exception {
        return bearer(subject, audience, JWSAlgorithm.RS256, JOSEObjectType.JWT, TRUSTED, customize);
    }

    static List<String> bearer(String subject, String audience, JWSAlgorithm algorithm, JOSEObjectType type,
                               KeyPair keys, Consumer<JWTClaimsSet.Builder> customize) throws Exception {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER.toString()).subject(subject).audience(audience)
                .issueTime(date(-60)).notBeforeTime(date(-60)).expirationTime(date(300)).claim("typ", "Bearer");
        customize.accept(claims);
        var token = new SignedJWT(new JWSHeader.Builder(algorithm).type(type).build(), claims.build());
        token.sign(new RSASSASigner(keys.getPrivate()));
        return List.of("Bearer " + token.serialize());
    }

    static Date date(long offsetSeconds) {
        return Date.from(NOW.plusSeconds(offsetSeconds));
    }

    private static KeyPair keys() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}
