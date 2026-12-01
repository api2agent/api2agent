package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.security.ReviewedResourceScope;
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
                         Map<URI, ScopedCredentials.OAuthClient> oauth, Set<OutboundNetwork.Route> sources,
                         Set<Path> secretRoots, Set<CredentialReference> credentialReferences, Set<SandboxPost> sandboxPosts) {
    record SandboxPost(String operation, URI address, String resourcePath) {
        SandboxPost {
            if (!operation.matches("[A-Za-z0-9_.-]{1,128}") || !ReviewedResourceScope.reviewablePath(resourcePath)) {
                throw new IllegalArgumentException("Invalid sandbox POST operation or resource path.");
            }
        }
    }

    record CredentialReference(String operation, String scheme, URI address, String reference) {
        CredentialReference {
            if (operation.isBlank() || scheme.isBlank() || operation.length() > 128 || scheme.length() > 128
                    || !reference.matches("env:[A-Za-z_][A-Za-z0-9_]{0,127}|file:[^\\p{Cntrl}]{1,1024}")) {
                throw new IllegalArgumentException("Invalid provisioned credential reference.");
            }
        }
    }

    StudioConnections(Set<OutboundNetwork.Route> business, Set<OutboundNetwork.Route> tokens,
                      Map<URI, ScopedCredentials.OAuthClient> oauth) {
        this(business, tokens, oauth, Set.of(), Set.of(), Set.of(), Set.of());
    }

    StudioConnections(Set<OutboundNetwork.Route> business, Set<OutboundNetwork.Route> tokens,
                      Map<URI, ScopedCredentials.OAuthClient> oauth, Set<OutboundNetwork.Route> sources,
                      Set<Path> secretRoots, Set<CredentialReference> credentialReferences) {
        this(business, tokens, oauth, sources, secretRoots, credentialReferences, Set.of());
    }

    StudioConnections {
        business = Set.copyOf(business);
        tokens = Set.copyOf(tokens);
        oauth = Map.copyOf(oauth);
        sources = Set.copyOf(sources);
        secretRoots = Set.copyOf(secretRoots);
        credentialReferences = Set.copyOf(credentialReferences);
        sandboxPosts = Set.copyOf(sandboxPosts);
        requireUnique(business);
        requireUnique(tokens);
        requireUnique(sources);
        var destinations = business.stream().map(OutboundNetwork.Route::address).collect(Collectors.toUnmodifiableSet());
        if (secretRoots.stream().anyMatch(root -> !root.isAbsolute())
                || credentialReferences.stream().anyMatch(ref -> !destinations.contains(ref.address()))) {
            throw new IllegalArgumentException("Invalid secret roots or credential destination.");
        }
        if (sandboxPosts.stream().anyMatch(post -> !destinations.contains(post.address()))) {
            throw new IllegalArgumentException("Sandbox POST requires a provisioned business destination.");
        }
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
            fields(document, "business", "tokens", "oauth", "sources", "secretRoots", "credentials", "sandboxPosts");
            var clients = new HashMap<URI, ScopedCredentials.OAuthClient>();
            for (var entry : array(document, "oauth")) {
                fields(entry, "issuer", "endpoint", "clientId");
                var endpoint = URI.create(text(entry, "endpoint"));
                var profile = new ScopedCredentials.OAuthClient(URI.create(text(entry, "issuer")), endpoint, text(entry, "clientId"));
                if (clients.putIfAbsent(endpoint, profile) != null) {
                    throw new IllegalArgumentException("Duplicate OAuth profile.");
                }
            }
            var roots = document.has("secretRoots") ? strings(document, "secretRoots", 8).stream()
                    .map(Path::of).collect(Collectors.toUnmodifiableSet()) : Set.<Path>of();
            var references = array(document, "credentials").valueStream().map(entry -> {
                fields(entry, "operation", "scheme", "address", "reference");
                return new CredentialReference(text(entry, "operation"), text(entry, "scheme"),
                        URI.create(text(entry, "address")), text(entry, "reference"));
            }).collect(Collectors.toUnmodifiableSet());
            var posts = array(document, "sandboxPosts").valueStream().map(entry -> {
                fields(entry, "operation", "address", "resourcePath");
                return new SandboxPost(text(entry, "operation"), URI.create(text(entry, "address")), text(entry, "resourcePath"));
            }).collect(Collectors.toUnmodifiableSet());
            return new StudioConnections(routes(document, "business"), routes(document, "tokens"), clients,
                    routes(document, "sources"), roots, references, posts);
        }
    }

    Set<InetAddress> peers(URI server) {
        return business.stream().filter(route -> route.address().equals(server)).findFirst()
                .map(OutboundNetwork.Route::peers).orElse(Set.of());
    }

    boolean permitsReference(String operation, String scheme, URI address, String reference) {
        return credentialReferences.contains(new CredentialReference(operation, scheme, address, reference));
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
