package io.api2agent.security;

import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static io.api2agent.security.JwtFixture.bearer;
import static org.junit.jupiter.api.Assertions.*;

class AdminBoundaryTest {
    private static final URI ORIGIN = URI.create("http://127.0.0.1:18880");
    private static final String AUTHORITY = "127.0.0.1:18880";
    private static final String AUDIENCE = "api2agent-local-admin";
    private static final InetSocketAddress LISTENER = new InetSocketAddress("127.0.0.1", 18880);
    private static final InetSocketAddress LOCAL_PEER = new InetSocketAddress("127.0.0.1", 47700);

    @Test
    void productionAdministrationRejectsEvenALocalAuthenticatedSession() throws Exception {
        var local = local(JwtFixture.CLOCK);
        var request = localRequest("POST", List.of(ORIGIN.toString()));
        var authorization = bearer("admin", AUDIENCE);
        var session = local.openSession(request, authorization).orElseThrow();
        var production = AdminBoundary.production();
        assertTrue(production.openSession(request, authorization).isEmpty());
        assertFalse(production.permits(request, session, List.of(session.csrfToken())));
        assertFalse(production.permits(request, null, List.of()));
    }

    @Test
    void localBootstrapRequiresDirectLoopbackTrustedHostOriginAndAdminAudience() throws Exception {
        var boundary = local(JwtFixture.CLOCK);
        var origin = List.of(ORIGIN.toString());
        var admin = bearer("admin", AUDIENCE);
        var remote = new InetSocketAddress("192.0.2.20", 47700);
        var anyInterface = new InetSocketAddress("0.0.0.0", 18880);
        var wrongPort = new InetSocketAddress("127.0.0.1", 18881);
        var rejected = List.of(
                new AdminBoundary.Request(LISTENER, remote, "http", List.of(AUTHORITY), origin, "POST"),
                new AdminBoundary.Request(anyInterface, LOCAL_PEER, "http", List.of(AUTHORITY), origin, "POST"),
                new AdminBoundary.Request(wrongPort, LOCAL_PEER, "http", List.of(AUTHORITY), origin, "POST"),
                new AdminBoundary.Request(LISTENER, LOCAL_PEER, "https", List.of(AUTHORITY), origin, "POST"),
                new AdminBoundary.Request(LISTENER, LOCAL_PEER, "http", List.of("other.example.test"), origin, "POST"),
                new AdminBoundary.Request(LISTENER, LOCAL_PEER, "http", List.of(AUTHORITY, AUTHORITY), origin, "POST"),
                localRequest("POST", List.of("http://evil.example.test")), localRequest("POST", List.of("null")),
                localRequest("POST", List.of(ORIGIN.toString(), ORIGIN.toString())),
                localRequest("POST", List.of()), localRequest("GET", origin));
        for (var request : rejected) {
            assertTrue(boundary.openSession(request, admin).isEmpty());
        }
        var request = localRequest("POST", origin);
        assertTrue(boundary.openSession(request, List.of()).isEmpty());
        assertTrue(boundary.openSession(request, bearer("reader", AUDIENCE)).isEmpty());
        assertTrue(boundary.openSession(request, bearer("admin", "api2agent-fixture")).isEmpty());
        assertTrue(boundary.openSession(request, admin).isPresent());
        assertThrows(IllegalArgumentException.class, () -> AdminBoundary.local(URI.create("https://public.example.test"),
                authenticator(JwtFixture.CLOCK), Set.of("admin")));
    }

    @Test
    void stateChangeRequiresFreshLocalSessionAndItsOwnCsrfToken() throws Exception {
        var clock = new MutableClock();
        var boundary = local(clock);
        var origin = List.of(ORIGIN.toString());
        var write = localRequest("POST", origin);
        var admin = bearer("admin", AUDIENCE, claims -> claims.expirationTime(JwtFixture.date(5)));
        var session = boundary.openSession(write, admin).orElseThrow();
        var second = boundary.openSession(write, admin).orElseThrow();
        var csrf = List.of(session.csrfToken());
        assertTrue(boundary.permits(write, session, csrf));
        assertTrue(boundary.permits(localRequest("GET", List.of()), session, List.of()));
        assertFalse(boundary.permits(write, null, csrf));
        assertFalse(boundary.permits(write, session, List.of()));
        assertFalse(boundary.permits(write, session, List.of(second.csrfToken())));
        assertFalse(boundary.permits(write, session, List.of(session.csrfToken(), session.csrfToken())));
        assertFalse(boundary.permits(localRequest("POST", List.of()), session, csrf));
        assertFalse(boundary.permits(localRequest("GET", List.of("http://evil.example.test")), session, List.of()));
        assertFalse(boundary.permits(localRequest("OPTIONS", origin), session, csrf));
        assertFalse(local(clock).permits(write, session, csrf));
        second.close();
        assertFalse(boundary.permits(write, second, List.of(second.csrfToken())));
        clock.now = JwtFixture.NOW.plusSeconds(5);
        assertFalse(boundary.permits(write, session, csrf));
    }

    private static AdminBoundary local(Clock clock) {
        return AdminBoundary.local(ORIGIN, authenticator(clock), Set.of("admin"));
    }

    private static JwtCallerAuthentication authenticator(Clock clock) {
        return new JwtCallerAuthentication(JwtFixture.ISSUER, AUDIENCE, JwtFixture.publicKey(), clock);
    }

    private static AdminBoundary.Request localRequest(String method, List<String> origins) {
        return new AdminBoundary.Request(LISTENER, LOCAL_PEER, "http", List.of(AUTHORITY), origins, method);
    }

    private static final class MutableClock extends Clock {
        private Instant now = JwtFixture.NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
