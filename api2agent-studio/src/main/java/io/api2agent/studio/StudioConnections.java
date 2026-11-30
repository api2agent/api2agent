package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.security.ScopedCredentials;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static io.api2agent.studio.StudioJson.*;

record StudioConnections(Set<OutboundNetwork.Route> business, Set<OutboundNetwork.Route> tokens,
                         Map<URI, ScopedCredentials.OAuthClient> oauth) {
    StudioConnections {
        business = Set.copyOf(business);
        tokens = Set.copyOf(tokens);
        oauth = Map.copyOf(oauth);
        requireUnique(business);
        requireUnique(tokens);
    }

    private static void requireUnique(Set<OutboundNetwork.Route> routes) {
        if (routes.stream().map(OutboundNetwork.Route::address).distinct().count() != routes.size()) {
            throw new IllegalArgumentException("Duplicate provisioned route.");
        }
    }

    static StudioConnections load(Path file) throws IOException {
        if (file == null) {
            return new StudioConnections(Set.of(), Set.of(), Map.of());
        }
        try (var stream = Files.newInputStream(file)) {
            var bytes = stream.readNBytes(65_537);
            if (bytes.length > 65_536) {
                throw new IllegalArgumentException("Sandbox configuration is too large.");
            }
            var document = request(bytes);
            fields(document, "business", "tokens", "oauth");
            var clients = new HashMap<URI, ScopedCredentials.OAuthClient>();
            for (var entry : array(document, "oauth")) {
                fields(entry, "issuer", "endpoint", "clientId");
                var endpoint = URI.create(text(entry, "endpoint"));
                var profile = new ScopedCredentials.OAuthClient(URI.create(text(entry, "issuer")), endpoint, text(entry, "clientId"));
                if (clients.putIfAbsent(endpoint, profile) != null) {
                    throw new IllegalArgumentException("Duplicate OAuth profile.");
                }
            }
            return new StudioConnections(routes(document, "business"), routes(document, "tokens"), clients);
        }
    }

    Set<InetAddress> peers(URI server) {
        return business.stream().filter(route -> route.address().equals(server)).findFirst()
                .map(OutboundNetwork.Route::peers).orElse(Set.of());
    }

    private static Set<OutboundNetwork.Route> routes(JsonNode document, String field) {
        return array(document, field).valueStream().map(entry -> {
            fields(entry, "address", "peers");
            return new OutboundNetwork.Route(URI.create(text(entry, "address")), peerSet(strings(entry, "peers", 32)));
        }).collect(Collectors.toUnmodifiableSet());
    }

    static Set<InetAddress> peerSet(java.util.List<String> peers) {
        return peers.stream().map(InetAddress::ofLiteral).collect(Collectors.toUnmodifiableSet());
    }

    private static JsonNode array(JsonNode document, String field) {
        var node = document.path(field);
        if (node.isMissingNode()) {
            return JSON.createArrayNode();
        }
        if (!node.isArray() || node.size() > 32) {
            throw new IllegalArgumentException("Expected a bounded sandbox configuration list.");
        }
        return node;
    }
}
