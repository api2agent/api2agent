package io.api2agent.rest;

import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OutboundNetworkTest {
    private static final URI APPROVED = URI.create("https://api.example.invalid/v1");
    private static final InetAddress ALLOWED = InetAddress.ofLiteral("192.0.2.16");

    @Test
    void deniesUnknownBoundaryAndMixedAnswersBeforeOpeningAnyConnection() throws Exception {
        var resolutions = new AtomicInteger();
        var routes = Set.of(new OutboundNetwork.Route(APPROVED, Set.of(ALLOWED)));
        var policy = new OutboundNetwork(routes, SSLContext.getDefault(), host -> {
            resolutions.incrementAndGet();
            return new InetAddress[]{ALLOWED, InetAddress.ofLiteral("192.0.2.17")};
        });
        try (var deadline = new Deadline(Duration.ofSeconds(2))) {
            for (var uri : List.of("https://api.example.invalid/v10/products",
                    "https://api.example.invalid:8443/v1/products",
                    "https://api.example.invalid/v1/../private")) {
                assertEquals(RestExecutor.Code.ACCESS_DENIED, assertThrows(Failure.class,
                        () -> policy.connect(APPROVED, URI.create(uri), false, deadline, 1000)).code());
            }
            assertEquals(0, resolutions.get());
            assertEquals(RestExecutor.Code.ACCESS_DENIED, assertThrows(OutboundNetwork.UnreviewedPeers.class,
                    () -> policy.connect(APPROVED, URI.create(APPROVED + "/products"), false, deadline, 1000)).code());
            assertEquals(1, resolutions.get());
        }
        assertThrows(java.io.IOException.class, () -> policy.postForm(URI.create(APPROVED + "/unexpected"),
                Map.of(), new byte[]{1}, Duration.ofSeconds(1)));
        assertEquals(1, resolutions.get());
    }

    @Test
    void publicImportRejectsDnsResultsContainingNonPublicAddresses() throws Exception {
        var url = URI.create("https://spec.example.invalid/openapi.json");
        for (String denied : List.of("127.0.0.1", "10.0.0.2", "100.64.0.1", "169.254.1.1", "fd12::1", "2001:db8::1")) {
            var network = new OutboundNetwork(Set.of(), SSLContext.getDefault(),
                    host -> new InetAddress[]{InetAddress.ofLiteral("1.1.1.1"), InetAddress.ofLiteral(denied)});
            try (var deadline = new Deadline(Duration.ofSeconds(1))) {
                assertThrows(SpecificationSource.NonPublicSourceException.class,
                        () -> network.connectPublicSource(url, deadline));
            }
        }
    }

    @Test
    void rejectsSpecialUsePeersAndRequiresExactApprovedPrivateAddress() throws Exception {
        for (String blocked : List.of("127.0.0.1", "::1", "::ffff:127.0.0.1", "169.254.169.254",
                "100.100.100.200", "168.63.129.16", "fd00:ec2::254", "fe80::1", "0.0.0.0", "224.0.0.1")) {
            assertThrows(IllegalArgumentException.class,
                    () -> new OutboundNetwork.Route(APPROVED, Set.of(InetAddress.ofLiteral(blocked))));
        }
        assertDoesNotThrow(() -> new OutboundNetwork.Route(APPROVED, Set.of(InetAddress.ofLiteral("10.0.0.42"))));
        assertThrows(IllegalArgumentException.class,
                () -> new OutboundNetwork.Route(URI.create("https://example.invalid/v1?x=1"), Set.of(ALLOWED)));
    }
}
