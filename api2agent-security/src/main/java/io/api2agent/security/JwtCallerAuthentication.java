package io.api2agent.security;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.URI;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

public final class JwtCallerAuthentication {
    private static final String BEARER = "Bearer ";
    private static final int MAX_AUTHORIZATION_LENGTH = 8192;
    private static final Pattern COMPACT_JWS = Pattern.compile("[a-zA-Z0-9_-]+\\.[a-zA-Z0-9_-]+\\.[a-zA-Z0-9_-]+");
    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]");
    private static final OAuth2TokenValidatorResult INVALID = OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
    private static final JsonMapper JWT_JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Semaphore TOKEN_VALIDATION = new Semaphore(20);

    private final NimbusJwtDecoder decoder;
    private final Clock clock;
    private final URI issuer;
    private final String audience;

    public JwtCallerAuthentication(URI issuer, String audience, RSAPublicKey trustedKey, Clock clock) {
        if (!validIssuer(issuer) || !validSubject(audience) || trustedKey == null || trustedKey.getModulus().bitLength() < 2048) {
            throw new IllegalArgumentException("Invalid inbound identity configuration.");
        }
        this.clock = Objects.requireNonNull(clock);
        this.issuer = issuer;
        this.audience = audience;
        decoder = NimbusJwtDecoder.withPublicKey(trustedKey).signatureAlgorithm(SignatureAlgorithm.RS256).validateType(false).build();
        var claimTypes = MappedJwtClaimSetConverter.withDefaults(Map.of(
                JwtClaimNames.ISS, value -> value, JwtClaimNames.SUB, value -> value, JwtClaimNames.AUD, value -> value));
        decoder.setClaimSetConverter(claims -> {
            var mapped = claimTypes.convert(claims);
            if (!claims.containsKey(JwtClaimNames.IAT)) {
                mapped.remove(JwtClaimNames.IAT);
            }
            return mapped;
        });
        var timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setAllowEmptyExpiryClaim(false);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(timestamps,
                jwt -> validClaims(jwt, issuer.toString(), audience, clock.instant())
                        ? OAuth2TokenValidatorResult.success() : INVALID));
    }

    VerifiedPrincipal authenticate(List<String> authorizationHeaders) {
        if (authorizationHeaders == null || authorizationHeaders.size() != 1) {
            return null;
        }
        String header = authorizationHeaders.getFirst();
        if (header == null || header.length() > MAX_AUTHORIZATION_LENGTH
                || !header.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
            return null;
        }
        String token = header.substring(BEARER.length());
        if (!COMPACT_JWS.matcher(token).matches() || !TOKEN_VALIDATION.tryAcquire()) {
            return null;
        }
        try {
            if (!validCompactClaims(token)) {
                return null;
            }
            var jwt = decoder.decode(token);
            return new VerifiedPrincipal(jwt.getSubject(), jwt.getExpiresAt(), scopes(jwt.getClaims().get("scope")));
        } catch (IOException | IllegalArgumentException | JwtException invalid) {
            return null;
        } finally {
            TOKEN_VALIDATION.release();
        }
    }

    private static Set<String> scopes(Object claim) {
        if (!(claim instanceof String value) || value.isEmpty()) {
            return Set.of();
        }
        var tokens = List.of(value.split(" ", -1));
        return tokens.stream().allMatch(token -> !token.isEmpty() && token.chars()
                .allMatch(character -> character >= '!' && character <= '~' && character != '"' && character != '\\'))
                ? Set.copyOf(tokens) : Set.of();
    }

    Instant now() {
        return clock.instant();
    }

    boolean matches(URI expectedIssuer, URI expectedAudience) {
        return issuer.toString().equals(expectedIssuer.toString()) && audience.equals(expectedAudience.toString());
    }

    public static boolean validSubject(String value) {
        return value != null && value.length() <= 256 && !value.isBlank() && value.equals(value.strip())
                && value.codePoints().noneMatch(Character::isISOControl);
    }

    static boolean loopbackHost(String host) {
        return host != null && LOOPBACK_HOSTS.contains(host);
    }

    private static boolean validIssuer(URI issuer) {
        return issuer != null && issuer.getHost() != null && issuer.getRawUserInfo() == null
                && issuer.getRawQuery() == null && issuer.getRawFragment() == null && issuer.getPort() != 0
                && issuer.getPort() <= 65_535 && issuer.toString().length() <= 2048
                && ("https".equals(issuer.getScheme()) || "http".equals(issuer.getScheme()) && loopbackHost(issuer.getHost()));
    }

    private static boolean validCompactClaims(String token) throws IOException {
        int headerEnd = token.indexOf('.');
        int claimsEnd = token.indexOf('.', headerEnd + 1);
        var base64 = Base64.getUrlDecoder();
        var header = JWT_JSON.readTree(base64.decode(token.substring(0, headerEnd)));
        var claims = JWT_JSON.readTree(base64.decode(token.substring(headerEnd + 1, claimsEnd)));
        if (header == null || !header.isObject() || claims == null || !claims.isObject()
                || !claims.path(JwtClaimNames.ISS).isTextual() || !claims.path(JwtClaimNames.SUB).isTextual()
                || !numericDate(claims.path(JwtClaimNames.EXP))
                || !optionalNumericDate(claims, JwtClaimNames.IAT) || !optionalNumericDate(claims, JwtClaimNames.NBF)) {
            return false;
        }
        var audiences = claims.path(JwtClaimNames.AUD);
        if (audiences.isArray()) {
            for (var audience : audiences) {
                if (!audience.isTextual()) {
                    return false;
                }
            }
            return !audiences.isEmpty();
        }
        return audiences.isTextual();
    }

    private static boolean optionalNumericDate(JsonNode claims, String name) {
        return !claims.has(name) || numericDate(claims.path(name));
    }

    private static boolean numericDate(JsonNode date) {
        return date.isIntegralNumber() && date.canConvertToLong()
                && date.longValue() >= Long.MIN_VALUE / 1000 && date.longValue() <= Long.MAX_VALUE / 1000;
    }

    private static boolean validClaims(Jwt jwt, String issuer, String audience, Instant now) {
        var claims = jwt.getClaims();
        var expires = jwt.getExpiresAt();
        var issuedAt = jwt.getIssuedAt();
        var notBefore = jwt.getNotBefore();
        return issuer.equals(claims.get(JwtClaimNames.ISS))
                && claims.get(JwtClaimNames.SUB) instanceof String subject && validSubject(subject)
                && claims.get(JwtClaimNames.AUD) instanceof List<?> audiences
                && audiences.contains(audience) && audiences.stream().allMatch(String.class::isInstance)
                && expires != null && expires.isAfter(now)
                && (issuedAt == null || !issuedAt.isAfter(now) && issuedAt.isBefore(expires))
                && (notBefore == null || notBefore.isBefore(expires))
                && accessTokenType(jwt);
    }

    private static boolean accessTokenType(Jwt jwt) {
        Object header = jwt.getHeaders().get("typ");
        Object claim = jwt.getClaims().get("typ");
        return ("at+jwt".equals(header) || "application/at+jwt".equals(header)) && (claim == null || "Bearer".equals(claim))
                || "JWT".equals(header) && "Bearer".equals(claim);
    }

    record VerifiedPrincipal(String subject, Instant expiresAt, Set<String> scopes) {
        @Override
        public String toString() {
            return "Verified caller";
        }
    }
}
