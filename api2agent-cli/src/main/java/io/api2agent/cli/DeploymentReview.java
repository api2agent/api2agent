package io.api2agent.cli;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.api2agent.a2a.A2aEndpoint;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.security.ScopedCredentials;
import io.api2agent.security.SecurityRuntime;
import java.net.InetAddress;
import java.net.URI;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import javax.net.ssl.SSLContext;

import static io.api2agent.studio.StudioDeployment.Problem.*;

record DeploymentReview(URI origin, URI issuer, RSAPublicKey key, Set<String> mcpScopes, CatalogArtifact artifact,
                        ReviewedResourceScope scope, Map<String, Operation> operations,
                        Set<OutboundNetwork.Route> tokenRoutes, Set<String> references) {
    private static final Set<String> PROTOCOLS = Set.of("MCP", "A2A");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).build();

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(40).maxNumberLength(128).maxStringLength(1_048_576).build());
    }

    record Operation(Set<String> protocols, RestExecutor.Binding binding, OutboundNetwork.Route route,
                     Set<ScopedCredentials.Binding> credentials) {}

    static DeploymentReview parse(JsonNode config, JsonNode policy, CatalogArtifact artifact, RestExecutor.Limits limits)
            throws Exception {
        fields(config, "version", "publicOrigin", "issuer", "publicKeyPem", "requiredMcpScopes", "tokenRoutes",
                "oauthClients", "runtimeImage");
        fields(policy, "version", "operations");
        require(version(config.path("version"), 1) && version(policy.path("version"), 1));
        var origin = protectedAddress(config.path("publicOrigin"), true);
        var issuer = protectedAddress(config.path("issuer"), false);
        var key = key(config.path("publicKeyPem"));
        text(config.path("runtimeImage"), 512);
        var mcpScopes = strings(config.path("requiredMcpScopes"), 16, 128);
        var tokens = tokenRoutes(config.path("tokenRoutes"));
        var oauth = oauthClients(config.path("oauthClients"), tokens);
        var usedOauth = new HashSet<String>();
        var items = policy.path("operations");
        require(items.isObject() && !items.isEmpty() && items.size() <= 24);
        var catalog = catalogOperations(artifact);
        require(catalog.keySet().equals(items.properties().stream().map(Map.Entry::getKey)
                .collect(java.util.stream.Collectors.toSet())));
        var operations = new HashMap<String, Operation>();
        var grants = new HashSet<ReviewedResourceScope.Grant>();
        var references = new HashSet<String>();
        for (var item : items.properties()) {
            var name = item.getKey();
            var settings = item.getValue();
            var operation = operation(name, settings, catalog.get(name), oauth, usedOauth);
            operations.put(name, operation);
            references.addAll(operation.binding().references().values());
            for (String subject : operation.binding().identityGrantedTo()) {
                grants.add(new ReviewedResourceScope.Grant(subject, name, operation.binding().identity(),
                        text(settings.path("resourcePath"), 8192), settings.path("argumentProfile")));
            }
        }
        require(usedOauth.equals(oauth.keySet()));
        var scope = new ReviewedResourceScope(grants);
        var review = new DeploymentReview(origin, issuer, key, mcpScopes, artifact, scope, Map.copyOf(operations),
                tokens, Set.copyOf(references));
        review.validateOperations(limits);
        return review;
    }

    SecurityRuntime.Configuration security(String protocol, Set<Path> mounts, RestExecutor.Limits limits) {
        var bindings = new HashMap<String, RestExecutor.Binding>();
        var routes = new HashSet<OutboundNetwork.Route>();
        var credentials = new HashSet<ScopedCredentials.Binding>();
        operations.forEach((name, operation) -> {
            if (protocol == null || operation.protocols().contains(protocol)) {
                bindings.put(name, operation.binding());
                routes.add(operation.route());
                credentials.addAll(operation.credentials());
            }
        });
        return new SecurityRuntime.Configuration(artifact, artifact.sha256(), bindings, limits, routes, tokenRoutes,
                credentials, mounts);
    }

    private void validateOperations(RestExecutor.Limits limits) throws Exception {
        var configuration = security(null, Set.of(), limits);
        var network = new OutboundNetwork(configuration.businessRoutes(), SSLContext.getDefault());
        var executor = new RestExecutor(artifact, artifact.sha256(), configuration.operations(), limits, scope,
                request -> { throw new IllegalStateException("Credential resolution requires a running deployment."); },
                network, event -> {});
        require(operations.entrySet().stream().allMatch(operation -> operation.getValue().binding().identityGrantedTo().stream()
                .allMatch(subject -> executor.discoverable(subject, operation.getKey()))));
    }

    private static Map<String, JsonNode> catalogOperations(CatalogArtifact artifact) throws Exception {
        require(artifact.canonicalJson().length() <= 1_048_576);
        var document = JSON.readTree(artifact.canonicalJson());
        require(version(document.path("modelVersion"), 2) && "REVIEW_REQUIRED".equals(document.path("deploymentPolicy").textValue())
                && document.path("operations").isArray());
        var operations = new HashMap<String, JsonNode>();
        for (var operation : document.path("operations")) {
            var name = text(operation.path("operationId"), 256);
            require(operations.putIfAbsent(name, operation) == null);
        }
        return operations;
    }

    private static Operation operation(String name, JsonNode settings, JsonNode catalog,
                                       Map<String, ScopedCredentials.OAuthClient> oauth, Set<String> usedOauth) throws Exception {
        fields(settings, "serverUrl", "protocols", "resourcePath", "argumentProfile", "outputPointers", "peers",
                "allowNonHeaderApiKeys", "subjects", "serviceIdentity", "credentials");
        var server = https(settings.path("serverUrl"));
        require(server.toASCIIString().equals(catalog.path("serverUrl").textValue()));
        var route = new OutboundNetwork.Route(server, peers(settings.path("peers")));
        var protocols = strings(settings.path("protocols"), 2, 3);
        var subjects = strings(settings.path("subjects"), 64, 256);
        require(!protocols.isEmpty() && PROTOCOLS.containsAll(protocols) && !subjects.isEmpty());
        var identity = text(settings.path("serviceIdentity"), 256);
        var pointers = strings(settings.path("outputPointers"), 32, 8192, true);
        var allowNonHeader = settings.path("allowNonHeaderApiKeys");
        require(allowNonHeader.isBoolean());
        var auth = catalog.path("authentication");
        var schemes = auth.path("schemes");
        var scopes = auth.path("scopes");
        var supplied = settings.path("credentials");
        require(schemes.isObject() && scopes.isObject() && supplied.isObject() && schemes.size() == supplied.size());
        var references = new HashMap<String, String>();
        var credentials = new HashSet<ScopedCredentials.Binding>();
        for (var entry : schemes.properties()) {
            var id = entry.getKey();
            var scheme = JSON.treeToValue(entry.getValue(), SecurityScheme.class);
            require(!"apiKey".equals(scheme.type()) || "header".equals(scheme.location()) || allowNonHeader.booleanValue());
            var reference = text(supplied.path(id), 133);
            require(reference.matches("file:[A-Za-z0-9][A-Za-z0-9._-]{0,127}"));
            references.put(id, reference);
            ScopedCredentials.OAuthClient client = null;
            if ("clientCredentials".equals(scheme.type())) {
                client = oauth.get(id);
                require(client != null && client.endpoint().toASCIIString().equals(scheme.tokenUrl()));
                usedOauth.add(id);
            }
            credentials.add(new ScopedCredentials.Binding(name, identity, server, id, scheme, reference,
                    strings(scopes.path(id), 16, 256), client));
        }
        return new Operation(protocols, new RestExecutor.Binding(true, true, subjects, subjects, identity, references,
                pointers, false), route, Set.copyOf(credentials));
    }

    private static Set<OutboundNetwork.Route> tokenRoutes(JsonNode node) {
        require(node.isArray() && node.size() <= 32);
        var result = new HashMap<URI, OutboundNetwork.Route>();
        for (var route : node) {
            fields(route, "address", "peers");
            var address = https(route.path("address"));
            require(result.putIfAbsent(address, new OutboundNetwork.Route(address, peers(route.path("peers")))) == null);
        }
        return Set.copyOf(result.values());
    }

    private static Map<String, ScopedCredentials.OAuthClient> oauthClients(JsonNode node, Set<OutboundNetwork.Route> tokens) {
        require(node.isObject() && node.size() <= 32);
        var result = new HashMap<String, ScopedCredentials.OAuthClient>();
        for (var entry : node.properties()) {
            var client = entry.getValue();
            fields(client, "issuer", "endpoint", "clientId");
            URI endpoint = https(client.path("endpoint"));
            require(tokens.stream().anyMatch(route -> route.address().equals(endpoint)));
            result.put(entry.getKey(), new ScopedCredentials.OAuthClient(https(client.path("issuer")), endpoint,
                    text(client.path("clientId"), 256)));
        }
        require(tokens.stream().allMatch(route -> result.values().stream().anyMatch(client -> route.address().equals(client.endpoint()))));
        return Map.copyOf(result);
    }

    private static Set<InetAddress> peers(JsonNode node) {
        var peers = new HashSet<InetAddress>();
        for (var value : strings(node, 32, 64)) {
            require(value.indexOf('%') == -1 && peers.add(InetAddress.ofLiteral(value)));
        }
        return Set.copyOf(peers);
    }

    private static RSAPublicKey key(JsonNode value) {
        String header = "-----BEGIN PUBLIC KEY-----";
        String footer = "-----END PUBLIC KEY-----";
        try {
            var normalized = text(value, 8192).strip();
            require(normalized.startsWith(header) && normalized.endsWith(footer));
            var encoded = normalized.substring(header.length(), normalized.length() - footer.length()).replaceAll("[\\r\\n]", "");
            var decoded = Base64.getDecoder().decode(encoded);
            var publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(decoded));
            require(publicKey instanceof RSAPublicKey rsa && rsa.getModulus().bitLength() >= 2048 && rsa.getModulus().bitLength() <= 8192);
            return (RSAPublicKey) publicKey;
        } catch (IllegalArgumentException | GeneralSecurityException invalid) {
            throw new CliProblem(INVALID_RSA_PUBLIC_KEY);
        }
    }

    private static URI protectedAddress(JsonNode value, boolean originOnly) {
        try {
            var address = https(value);
            require(!originOnly || address.getRawPath().isEmpty()
                    && JwtCallerAuthentication.validSubject(address.resolve(A2aEndpoint.PATH).toASCIIString()));
            return address;
        } catch (IllegalArgumentException invalid) {
            throw new CliProblem(originOnly ? INVALID_PUBLIC_ORIGIN : INVALID_TRUSTED_ISSUER);
        }
    }

    private static URI https(JsonNode node) {
        var uri = URI.create(text(node, 2048));
        require("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0 && uri.getPort() <= 65_535
                && uri.normalize().equals(uri));
        return uri;
    }

    private static void fields(JsonNode node, String... names) {
        require(node.isObject() && node.size() == names.length && java.util.Arrays.stream(names).allMatch(node::has));
    }

    private static Set<String> strings(JsonNode node, int count, int length) {
        return strings(node, count, length, false);
    }

    private static Set<String> strings(JsonNode node, int count, int length, boolean allowEmpty) {
        require(node.isArray() && node.size() <= count);
        var values = new HashSet<String>();
        for (var value : node) {
            require(values.add(allowEmpty && "".equals(value.textValue()) ? "" : text(value, length)));
        }
        return Set.copyOf(values);
    }

    private static String text(JsonNode node, int length) {
        String value = node.textValue();
        require(value != null && !value.isBlank() && value.length() <= length);
        return value;
    }

    private static boolean version(JsonNode node, int expected) {
        return node.isIntegralNumber() && node.canConvertToInt() && node.intValue() == expected;
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw new IllegalArgumentException("Invalid reviewed deployment configuration.");
        }
    }
}
