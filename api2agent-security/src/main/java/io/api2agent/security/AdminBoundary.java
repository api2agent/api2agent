package io.api2agent.security;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class AdminBoundary {
    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD");
    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Duration MAX_SESSION = Duration.ofMinutes(10);
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Request(InetSocketAddress listener, InetSocketAddress peer, String scheme,
                          List<String> hosts, List<String> origins, String method) {
        public Request {
            hosts = List.copyOf(hosts);
            origins = List.copyOf(origins);
            Objects.requireNonNull(method);
        }

        @Override
        public String toString() {
            return "Browser administration request";
        }
    }

    public static final class Session implements AutoCloseable {
        private final AdminBoundary owner;
        private final Instant expiresAt;
        private final String csrfToken;
        private volatile boolean closed;

        private Session(AdminBoundary owner, Instant expiresAt) {
            this.owner = owner;
            this.expiresAt = expiresAt;
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            csrfToken = Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        }

        public String csrfToken() {
            return csrfToken;
        }

        public Instant expiresAt() {
            return expiresAt;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private final URI origin;
    private final int port;
    private final JwtCallerAuthentication authentication;
    private final Set<String> adminSubjects;

    private AdminBoundary(URI origin, int port, JwtCallerAuthentication authentication, Set<String> adminSubjects) {
        this.origin = origin;
        this.port = port;
        this.authentication = authentication;
        this.adminSubjects = adminSubjects;
    }

    public static AdminBoundary production() {
        return new AdminBoundary(null, -1, null, Set.of());
    }

    public static AdminBoundary local(URI origin, JwtCallerAuthentication authentication, Set<String> adminSubjects) {
        Objects.requireNonNull(origin);
        var subjects = Set.copyOf(adminSubjects);
        int defaultPort = "https".equals(origin.getScheme()) ? 443 : 80;
        int explicitPort = origin.getPort();
        String canonicalAuthority = origin.getHost() + (explicitPort < 0 ? "" : ":" + explicitPort);
        if (!"http".equals(origin.getScheme()) && !"https".equals(origin.getScheme())
                || !JwtCallerAuthentication.loopbackHost(origin.getHost()) || explicitPort == 0 || explicitPort > 65_535
                || explicitPort == defaultPort || !origin.toString().equals(origin.getScheme() + "://" + canonicalAuthority)
                || subjects.stream().anyMatch(subject -> !JwtCallerAuthentication.validSubject(subject))) {
            throw new IllegalArgumentException("Invalid local administration configuration.");
        }
        return new AdminBoundary(origin, explicitPort < 0 ? defaultPort : explicitPort,
                Objects.requireNonNull(authentication), subjects);
    }

    public Optional<Session> openSession(Request request, List<String> authorizationHeaders) {
        if (!permitsLogin(request)) {
            return Optional.empty();
        }
        var principal = authentication.authenticate(authorizationHeaders);
        if (principal == null || !adminSubjects.contains(principal.subject())) {
            return Optional.empty();
        }
        var maximum = authentication.now().plus(MAX_SESSION);
        return Optional.of(new Session(this, principal.expiresAt().isBefore(maximum) ? principal.expiresAt() : maximum));
    }

    public boolean permitsLogin(Request request) {
        return localRequest(request) && "POST".equals(request.method()) && sameOrigin(request.origins());
    }

    public boolean permitsShell(Request request) {
        return localRequest(request) && READ_METHODS.contains(request.method())
                && (request.origins().isEmpty() || sameOrigin(request.origins()));
    }

    public boolean local(Request request) {
        return localRequest(request);
    }

    public boolean permits(Request request, Session session, List<String> csrfHeaders) {
        if (!localRequest(request) || !active(session)) {
            return false;
        }
        if (READ_METHODS.contains(request.method())) {
            return request.origins().isEmpty() || sameOrigin(request.origins());
        }
        return WRITE_METHODS.contains(request.method()) && sameOrigin(request.origins()) && matchingCsrf(session, csrfHeaders);
    }

    public boolean active(Session session) {
        return session != null && session.owner == this && !session.closed
                && authentication.now().isBefore(session.expiresAt);
    }

    private boolean localRequest(Request request) {
        return origin != null && request != null && loopback(request.listener()) && request.listener().getPort() == port
                && loopback(request.peer()) && origin.getScheme().equals(request.scheme())
                && request.hosts().size() == 1 && origin.getRawAuthority().equalsIgnoreCase(request.hosts().getFirst());
    }

    private boolean sameOrigin(List<String> origins) {
        return origins.size() == 1 && origin.toString().equals(origins.getFirst());
    }

    private static boolean matchingCsrf(Session session, List<String> submitted) {
        if (submitted == null || submitted.size() != 1) {
            return false;
        }
        String candidate = submitted.getFirst();
        return candidate != null && candidate.length() == session.csrfToken.length()
                && MessageDigest.isEqual(session.csrfToken.getBytes(StandardCharsets.UTF_8), candidate.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean loopback(InetSocketAddress address) {
        return address != null && address.getAddress() != null && address.getAddress().isLoopbackAddress();
    }
}
