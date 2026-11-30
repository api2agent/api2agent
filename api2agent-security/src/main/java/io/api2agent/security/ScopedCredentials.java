package io.api2agent.security;

import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor.CredentialProvider;
import io.api2agent.rest.RestExecutor.CredentialRequest;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class ScopedCredentials implements CredentialProvider {
    private static final int MAX_CACHE_ENTRIES = 128;
    private static final Duration MAX_CACHE_TIME = Duration.ofMinutes(5);
    private static final Pattern BEARER = Pattern.compile("[A-Za-z0-9._~+/-]+=*");
    private static final Pattern FIELD_NAME = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

    public record OAuthClient(URI issuer, URI endpoint, String clientId) {
        public OAuthClient {
            if (!https(issuer) || !https(endpoint) || !reviewedText(clientId, 256)) {
                throw new IllegalArgumentException("Invalid reviewed OAuth client profile.");
            }
        }

        @Override
        public String toString() {
            return "Reviewed OAuth client profile";
        }
    }

    public record Binding(String operationId, String identity, URI destination, String schemeId, SecurityScheme scheme,
                          String reference, Set<String> scopes, OAuthClient oauthClient) {
        public Binding {
            scopes = Set.copyOf(scopes);
            if (!reviewedText(operationId, 256) || !reviewedText(identity, 256) || !https(destination)
                    || !reviewedText(schemeId, 256) || !validScheme(scheme) || !SecretProviders.validReference(reference)
                    || scopes.size() > 16 || scopes.stream().anyMatch(scope -> !validScope(scope))
                    || (scheme.type().equals("clientCredentials")
                            ? scopes.isEmpty() || oauthClient == null : !scopes.isEmpty() || oauthClient != null)) {
                throw new IllegalArgumentException("Invalid reviewed credential binding.");
            }
        }

        @Override
        public String toString() {
            return "Reviewed credential binding";
        }
    }

    @FunctionalInterface
    interface Exchange {
        byte[] postForm(URI endpoint, Map<String, String> headers, byte[] form, Duration timeout) throws IOException;
    }

    private record Key(String operationId, String identity, URI destination, String schemeId) {
        private Key(Binding binding) {
            this(binding.operationId(), binding.identity(), binding.destination(), binding.schemeId());
        }

        private Key(CredentialRequest request) {
            this(request.operationId(), request.identity(), request.destination(), request.schemeId());
        }
    }

    private record CachedToken(String value, Instant issuedOn, Instant expiresBefore, long usableUntil) {
        @Override
        public String toString() {
            return "Cached outbound token";
        }

        boolean usable(Instant now, long ticks) {
            return !now.isBefore(issuedOn) && now.isBefore(expiresBefore) && usableUntil - ticks > 0;
        }
    }

    private final Map<Key, Binding> bindings;
    private final SecretProvider secrets;
    private final Exchange exchange;
    private final Clock clock;
    private final int cacheCapacity;
    private final Map<Binding, CachedToken> cache = new LinkedHashMap<>(16, 0.75f, true);

    public ScopedCredentials(Set<Binding> bindings, SecretProvider secrets) {
        this(bindings, secrets, (Exchange) null, Clock.systemUTC(), MAX_CACHE_ENTRIES);
    }

    public ScopedCredentials(Set<Binding> bindings, SecretProvider secrets, OutboundNetwork tokenNetwork) {
        this(bindings, secrets, reviewedExchange(bindings, tokenNetwork), Clock.systemUTC(), MAX_CACHE_ENTRIES);
    }

    ScopedCredentials(Set<Binding> configured, SecretProvider secrets, Exchange exchange, Clock clock, int capacity) {
        this.secrets = Objects.requireNonNull(secrets);
        this.exchange = exchange;
        this.clock = Objects.requireNonNull(clock);
        if (capacity < 1 || capacity > MAX_CACHE_ENTRIES) {
            throw new IllegalArgumentException("Invalid token cache capacity.");
        }
        cacheCapacity = capacity;
        var reviewed = new HashMap<Key, Binding>();
        for (Binding binding : Set.copyOf(configured)) {
            if (binding.oauthClient() != null && exchange == null) {
                throw new IllegalArgumentException("Reviewed token transport required.");
            }
            if (reviewed.putIfAbsent(new Key(binding), binding) != null) {
                throw new IllegalArgumentException("Duplicate reviewed credential binding.");
            }
        }
        bindings = Map.copyOf(reviewed);
    }

    @Override
    public String resolve(CredentialRequest request) throws IOException {
        if (request == null || request.remaining() == null || request.remaining().compareTo(Duration.ofMinutes(5)) > 0) {
            throw unavailable();
        }
        if (request.remaining().isNegative() || request.remaining().isZero()) {
            throw new SocketTimeoutException("Credential resolution timed out.");
        }
        long deadline = System.nanoTime() + request.remaining().toNanos();
        Binding binding = bindings.get(new Key(request));
        if (binding == null || !binding.reference().equals(request.reference()) || !sameScheme(binding, request.scheme())
                || !sameScopes(binding.scopes(), request.scopes())) {
            throw unavailable();
        }
        remaining(deadline);
        try {
            String value = binding.oauthClient() != null ? token(binding, deadline) : staticCredential(binding);
            remaining(deadline);
            return value;
        } catch (SocketTimeoutException timeout) {
            throw new SocketTimeoutException("Credential resolution timed out.");
        } catch (IOException | RuntimeException failure) {
            throw unavailable();
        }
    }

    public static void checkRequiredSecrets(Set<Binding> bindings, SecretProvider provider) throws IOException {
        for (var binding : bindings) {
            var value = secret(provider, binding.reference());
            if (binding.oauthClient() == null) {
                staticCredential(binding, value);
            }
        }
    }

    private String staticCredential(Binding binding) throws IOException {
        return staticCredential(binding, secret(secrets, binding.reference()));
    }

    private static String staticCredential(Binding binding, String value) throws IOException {
        return switch (binding.scheme().type()) {
            case "apiKey" -> value;
            case "basic" -> basic(value);
            case "bearer" -> {
                if (!bearer(value)) {
                    throw unavailable();
                }
                yield value;
            }
            default -> throw unavailable();
        };
    }

    private String token(Binding binding, long deadline) throws IOException {
        boolean cacheable = !binding.reference().startsWith("memory:");
        CachedToken cached = cacheable ? cached(binding) : null;
        if (cached != null) {
            return cached.value();
        }
        String clientSecret = secret(secrets, binding.reference());
        Instant started = clock.instant();
        long startedTicks = System.nanoTime();
        var acquired = OAuthTokens.acquire(binding.oauthClient(), binding.scopes(), clientSecret, exchange,
                remaining(deadline));
        Duration lifetime = Duration.between(acquired.getIssuedAt(), acquired.getExpiresAt());
        Duration margin = Duration.ofNanos(Math.min(Duration.ofSeconds(5).toNanos(), lifetime.toNanos() / 10));
        Duration safeLifetime = lifetime.minus(margin);
        if (safeLifetime.compareTo(MAX_CACHE_TIME) > 0) {
            safeLifetime = MAX_CACHE_TIME;
        }
        var entry = new CachedToken(acquired.getTokenValue(), started, started.plus(safeLifetime),
                startedTicks + safeLifetime.toNanos());
        if (!entry.usable(clock.instant(), System.nanoTime())) {
            throw unavailable();
        }
        remaining(deadline);
        if (cacheable) {
            cache(binding, entry);
        }
        return entry.value();
    }

    private synchronized CachedToken cached(Binding binding) {
        CachedToken cached = cache.get(binding);
        if (cached != null && !cached.usable(clock.instant(), System.nanoTime())) {
            cache.remove(binding);
            return null;
        }
        return cached;
    }

    private synchronized void cache(Binding binding, CachedToken entry) {
        Instant now = clock.instant();
        long ticks = System.nanoTime();
        cache.values().removeIf(token -> !token.usable(now, ticks));
        cache.put(binding, entry);
        if (cache.size() > cacheCapacity) {
            cache.remove(cache.keySet().iterator().next());
        }
    }

    private static String secret(SecretProvider provider, String reference) throws IOException {
        String value = provider.resolve(reference);
        if (!reviewedText(value, SecretProviders.MAX_CHARACTERS)) {
            throw unavailable();
        }
        return value;
    }

    private static String basic(String value) throws IOException {
        if (value.indexOf(':') < 1) {
            throw unavailable();
        }
        String encoded = Base64.getEncoder().encodeToString(value.getBytes(StandardCharsets.UTF_8));
        if (encoded.length() > SecretProviders.MAX_CHARACTERS) {
            throw unavailable();
        }
        return encoded;
    }

    private static boolean sameScheme(Binding binding, SecurityScheme scheme) {
        var approved = binding.scheme();
        return scheme != null && approved.type().equals(scheme.type())
                && Objects.equals(approved.location(), scheme.location()) && Objects.equals(approved.name(), scheme.name());
    }

    private static boolean sameScopes(Set<String> approved, List<String> requested) {
        return approved.size() == requested.size() && approved.equals(new HashSet<>(requested));
    }

    private static boolean validScheme(SecurityScheme scheme) {
        if (scheme == null || scheme.type() == null) {
            return false;
        }
        return switch (scheme.type()) {
            case "apiKey" -> scheme.name() != null && FIELD_NAME.matcher(scheme.name()).matches()
                    && scheme.location() != null && Set.of("header", "query", "cookie").contains(scheme.location());
            case "basic", "bearer", "clientCredentials" -> scheme.name() == null && scheme.location() == null;
            default -> false;
        };
    }

    static boolean validScope(String scope) {
        return !scope.isEmpty() && scope.length() <= 256 && scope.chars()
                .allMatch(c -> c == 0x21 || c >= 0x23 && c <= 0x5b || c >= 0x5d && c <= 0x7e);
    }

    static boolean bearer(String value) {
        return value != null && value.length() <= SecretProviders.MAX_CHARACTERS && BEARER.matcher(value).matches();
    }

    private static boolean reviewedText(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit
                && value.chars().noneMatch(Character::isISOControl)
                && StandardCharsets.UTF_8.newEncoder().canEncode(value);
    }

    private static boolean https(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                && uri.getPort() != 0 && uri.getPort() <= 65_535
                && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                && uri.normalize().equals(uri);
    }

    private static Duration remaining(long deadline) throws SocketTimeoutException {
        long nanos = deadline - System.nanoTime();
        if (nanos <= 0 || Thread.currentThread().isInterrupted()) {
            throw new SocketTimeoutException("Credential resolution timed out.");
        }
        return Duration.ofNanos(nanos);
    }

    private static Exchange reviewedExchange(Set<Binding> bindings, OutboundNetwork tokenNetwork) {
        Objects.requireNonNull(tokenNetwork);
        if (bindings.stream().map(Binding::oauthClient).filter(Objects::nonNull)
                .anyMatch(client -> !tokenNetwork.approvesTokenEndpoint(client.endpoint()))) {
            throw new IllegalArgumentException("Unapproved token endpoint in credential binding.");
        }
        return tokenNetwork::postForm;
    }

    static IOException unavailable() {
        return new IOException("Credential unavailable.");
    }
}
