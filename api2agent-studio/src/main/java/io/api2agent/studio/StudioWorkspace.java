package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.foundation.ProductFixture;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.openapi.CatalogReview;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.MemorySecrets;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.security.RuntimeAudit;
import io.api2agent.security.ScopedCredentials;
import io.api2agent.security.SecretProviders;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import javax.net.ssl.SSLContext;

import static io.api2agent.studio.StudioJson.*;

final class StudioWorkspace implements AutoCloseable {
    private static final String IDENTITY = "studio-reviewed-read";
    private static final RestExecutor.Limits LIMITS = new RestExecutor.Limits(Duration.ofSeconds(3),
            Duration.ofSeconds(8), 65_536, 131_072, 2, 30);

    private record Selection(JsonNode settings, URI destination, List<String> protocols, List<String> output,
                             ReviewedResourceScope.Grant grant, Map<String, String> references) {}

    private record Verification(String operation, String protocol, String mode) {}
    private final LocalOpenApiConverter converter = new LocalOpenApiConverter();
    private final StudioConnections connections;
    private final Map<String, Selection> reviews = new TreeMap<>();
    private final Map<Verification, ObjectNode> reports = new HashMap<>();
    private MemorySecrets secrets = new MemorySecrets();
    private CatalogReview review;
    private CatalogArtifact artifact;
    private ProductFixture demo;

    StudioWorkspace(StudioConnections connections) {
        this.connections = connections;
    }

    ObjectNode state(String csrf) {
        var state = JSON.createObjectNode().put("demo", demo != null).put("csrf", csrf);
        var operations = state.putArray("operations");
        if (review != null) {
            for (var operation : review.operations()) {
                operations.add(display(operation));
            }
        }
        var approved = state.putObject("reviews");
        reviews.forEach((name, selection) -> approved.set(name, selection.settings()));
        var report = state.putArray("report");
        reviews.forEach((name, selection) -> selection.protocols().forEach(protocol -> {
            for (String mode : List.of("MOCK", "LIVE")) {
                var key = new Verification(name, protocol, mode);
                report.add(reports.getOrDefault(key, entry(key, "UNTESTED")));
            }
        }));
        return state;
    }

    private ObjectNode display(Operation operation) {
        ObjectNode result = JSON.valueToTree(operation);
        result.remove(List.of("summary", "description", "sourcePointer"));
        var routes = result.putObject("provisionedPeers");
        connections.business().stream().sorted(java.util.Comparator.comparing(route -> route.address().toString()))
                .filter(route -> operation.serverOptions().isEmpty() || operation.serverOptions().contains(route.address().toString()))
                .forEach(route -> {
                    var values = routes.putArray(route.address().toString());
                    route.peers().stream().map(java.net.InetAddress::getHostAddress).sorted().forEach(values::add);
                });
        return result;
    }

    void importFile(ObjectNode request) throws IOException {
        fields(request, "filename", "source");
        var name = text(request, "filename");
        if (name.length() > 255 || name.contains("/") || name.contains("\\")) {
            throw new IllegalArgumentException("Expected a local filename.");
        }
        var next = converter.inspectUpload(name, text(request, "source").getBytes(StandardCharsets.UTF_8));
        replace(next, null);
    }

    void demo() throws IOException {
        var fixture = new ProductFixture();
        try {
            var source = """
                    {"openapi":"3.1.0","info":{"title":"Products","version":"1.0"},
                     "servers":[{"url":"https://127.0.0.1:%d"}],
                     "paths":{"/products/{id}":{"get":{"operationId":"getProduct",
                      "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}}],
                      "responses":{"200":{"description":"Product","content":{"application/json":{"schema":{
                       "type":"object","required":["id"],"properties":{"id":{"type":"string"},"name":{"type":"string"}}}}}}}}}}}
                    """.formatted(fixture.productUri().getPort());
            replace(converter.inspectUpload("products.json", source.getBytes(StandardCharsets.UTF_8)), fixture);
        } catch (IOException | RuntimeException failure) {
            fixture.close();
            throw failure;
        }
    }

    void verifyDemo() throws Exception {
        demo();
        var selection = JSON.createObjectNode().put("operation", "getProduct")
                .put("serverUrl", operation("getProduct").serverOptions().getFirst())
                .put("confirmedNoAuthentication", true).put("resourcePath", "/products/p-1");
        selection.putArray("protocols").add("MCP").add("A2A");
        selection.putArray("outputPointers").add("/id");
        selection.putArray("peers");
        selection.putObject("argumentProfile");
        approve(selection);
        for (var protocol : List.of("MCP", "A2A")) {
            var request = JSON.createObjectNode().put("operation", "getProduct").put("mode", "MOCK")
                    .put("protocol", protocol);
            request.putObject("arguments").putObject("parameters").putObject("path").put("id", "p-1");
            var result = verify(request);
            if (!"PASSED".equals(result.path("status").textValue())
                    || !"p-1".equals(result.at("/body/body/id").textValue())
                    || !result.at("/body/body/name").isMissingNode()) {
                throw new IOException("The local demo verification did not pass.");
            }
        }
    }

    private void replace(CatalogReview candidate, ProductFixture fixture) {
        close();
        secrets = new MemorySecrets();
        review = candidate;
        demo = fixture;
    }

    void approve(ObjectNode request) throws IOException {
        fields(request, "operation", "serverUrl", "securityAlternative", "confirmedNoAuthentication", "protocols",
                "resourcePath", "argumentProfile", "outputPointers", "peers", "liveAllowed", "allowNonHeaderApiKeys");
        var name = text(request, "operation");
        var operation = operation(name);
        if (!Set.of("GET", "HEAD").contains(operation.method()) || operation.requestBody() != null && operation.requestBody().required()
                || !reviews.containsKey(name) && reviews.size() >= 24) {
            throw new IllegalArgumentException("Select an available read operation.");
        }
        var destination = URI.create(text(request, "serverUrl"));
        var protocols = strings(request, "protocols", 2);
        var pointers = strings(request, "outputPointers", 32);
        if (protocols.isEmpty() || !PROTOCOLS.containsAll(protocols) || pointers.stream().anyMatch(pointer ->
                !pointer.isEmpty() && (!pointer.startsWith("/") || pointer.matches(".*~(?![01]).*")))) {
            throw new IllegalArgumentException("Review protocol settings and output pointers.");
        }
        boolean live = flag(request, "liveAllowed");
        var peers = strings(request, "peers", 32);
        var permitted = connections.peers(destination);
        if (live && (demo != null || permitted.isEmpty()
                || !Set.copyOf(StudioConnections.peerSet(peers)).equals(permitted))) {
            throw new IllegalArgumentException("Live verification requires the provisioned HTTPS sandbox and its reviewed peers.");
        }
        var grant = new ReviewedResourceScope.Grant(StudioProtocolRuntime.CALLER, name, IDENTITY, text(request, "resourcePath"),
                object(request, "argumentProfile"));
        var settings = JSON.createObjectNode().put("serverUrl", destination.toASCIIString())
                .put("confirmedNoAuthentication", flag(request, "confirmedNoAuthentication"))
                .put("resourcePath", grant.concretePath()).put("liveAllowed", live)
                .put("allowNonHeaderApiKeys", flag(request, "allowNonHeaderApiKeys"));
        if (request.has("securityAlternative")) {
            var alternative = request.get("securityAlternative");
            if (!alternative.isIntegralNumber() || !alternative.canConvertToInt()) {
                throw new IllegalArgumentException("Invalid security alternative.");
            }
            settings.put("securityAlternative", alternative.intValue());
        }
        settings.set("protocols", JSON.valueToTree(protocols));
        settings.set("outputPointers", JSON.valueToTree(pointers));
        settings.set("argumentProfile", grant.nonPathArguments());
        settings.set("peers", JSON.valueToTree(peers));

        var prospective = new TreeMap<>(reviews);
        prospective.put(name, new Selection(settings, destination, protocols, pointers, grant, Map.of()));
        var report = converter.exportReviewed(review, exportSelection(prospective));
        var schemes = JSON.readTree(report.canonicalJson()).path("operations").valueStream()
                .filter(value -> name.equals(value.path("operationId").textValue())).findFirst().orElseThrow()
                .path("authentication").path("schemes");
        if (!settings.path("allowNonHeaderApiKeys").asBoolean() && schemes.valueStream().anyMatch(scheme ->
                "apiKey".equals(scheme.path("type").textValue()) && !"header".equals(scheme.path("location").textValue()))) {
            throw new IllegalArgumentException("Explicit approval is required for API keys in queries or cookies.");
        }
        var refs = new TreeMap<String, String>();
        schemes.fieldNames().forEachRemaining(scheme -> refs.put(scheme, UUID.randomUUID().toString()));
        settings.set("credentials", JSON.valueToTree(refs.keySet()));
        var replacement = new Selection(settings, destination, protocols, pointers, grant, Map.copyOf(refs));
        if (!preview(report, name, replacement).discoverable(StudioProtocolRuntime.CALLER, name)) {
            throw new IllegalArgumentException("The reviewed resource is incompatible with the operation mapping.");
        }
        var previous = reviews.put(name, replacement);
        if (previous != null) {
            previous.references().values().forEach(secrets::revoke);
        }
        artifact = report;
        reports.clear();
    }

    private static ObjectNode exportSelection(Map<String, Selection> reviews) {
        var config = JSON.createObjectNode().put("version", 1).put("metadataReviewed", true).put("allowPartial", true);
        var operations = config.putObject("operations");
        reviews.forEach((name, selection) -> {
            var settings = selection.settings().deepCopy();
            ((ObjectNode) settings).retain("serverUrl", "securityAlternative", "confirmedNoAuthentication");
            operations.set(name, settings);
        });
        return config;
    }

    void secret(ObjectNode request, Duration ttl) {
        fields(request, "operation", "scheme", "value");
        var selection = approved(text(request, "operation"));
        var reference = selection.references().get(text(request, "scheme"));
        var value = text(request, "value").toCharArray();
        try {
            if (reference == null || ttl.isNegative() || ttl.isZero()) {
                throw new IllegalArgumentException("Select a reviewed credential in an active session.");
            }
            secrets.put(reference, value, ttl);
            reports.clear();
        } finally {
            Arrays.fill(value, '\0');
        }
    }

    ObjectNode configuration() throws Exception {
        if (artifact == null) {
            throw new IllegalArgumentException("Review an operation first.");
        }
        var result = JSON.createObjectNode().put("version", 1).put("artifactSha256", artifact.sha256());
        result.set("artifact", JSON.readTree(artifact.canonicalJson()));
        var config = result.putObject("reviews");
        reviews.forEach((id, selected) -> config.set(id, selected.settings()));
        return result.put("digest", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(JSON.writeValueAsBytes(canonical(result)))));
    }

    private static JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            var ordered = JSON.createObjectNode();
            value.properties().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(field -> ordered.set(field.getKey(), canonical(field.getValue())));
            return ordered;
        }
        if (value.isArray()) {
            var items = JSON.createArrayNode();
            value.forEach(item -> items.add(canonical(item)));
            return items;
        }
        return value;
    }

    ObjectNode inspect(ObjectNode request) throws Exception {
        fields(request, "operation", "mode");
        String operation = text(request, "operation");
        var selected = approved(operation);
        if (!MODES.contains(text(request, "mode"))) {
            throw new IllegalArgumentException("Select a verification mode.");
        }
        try (var runtime = new StudioProtocolRuntime(preview(artifact, operation, selected),
                Set.copyOf(selected.protocols()))) {
            return runtime.inspect(operation);
        }
    }

    ObjectNode verify(ObjectNode request) throws Exception {
        fields(request, "operation", "mode", "protocol", "confirmedLive", "arguments");
        String operation = text(request, "operation");
        var selected = approved(operation);
        var mode = mode(request, selected);
        var protocol = text(request, "protocol");
        if (!selected.protocols().contains(protocol) || mode.equals("LIVE") && !flag(request, "confirmedLive")) {
            throw new IllegalArgumentException("Select a reviewed protocol and explicitly confirm each live read.");
        }
        var key = new Verification(operation, protocol, mode);
        var arguments = object(request, "arguments");
        var observed = new ConcurrentLinkedQueue<String>();
        long begin = System.nanoTime();
        ObjectNode result;
        try (var runtime = new StudioProtocolRuntime(executor(operation, selected, mode, observed), Set.of(protocol))) {
            result = runtime.verify(protocol, operation, arguments);
            if (containsCredential(result.get("body"), observed)) {
                result.remove("body");
                result.put("status", "FAILED").put("code", "RESPONSE_REDACTED");
            }
        } catch (IOException failure) {
            result = entry(key, "FAILED").put("code", "PROTOCOL_VERIFICATION_FAILED");
        } finally {
            observed.clear();
        }
        result.put("operation", operation).put("mode", mode).put("protocol", protocol)
                .put("elapsedMillis", Duration.ofNanos(System.nanoTime() - begin).toMillis())
                .put("digest", configuration().path("digest").textValue());
        reports.put(key, result);
        return result;
    }

    private RestExecutor executor(String name, Selection selection, String mode, ConcurrentLinkedQueue<String> observed)
            throws Exception {
        boolean mock = mode.equals("MOCK");
        var references = references(selection);
        var binding = binding(selection, references, mock);
        var scope = new ReviewedResourceScope(Set.of(selection.grant()));
        var tls = SSLContext.getDefault();
        var audit = new RuntimeAudit(System.getLogger("io.api2agent.studio.audit"));
        if (mock) {
            return new RestExecutor(artifact, artifact.sha256(), Map.of(name, binding), LIMITS, scope,
                    credential -> { throw new IOException("Fixture credentials are unavailable."); }, tls, audit);
        }
        var source = operation(name);
        var selected = new HashSet<ScopedCredentials.Binding>();
        for (var entry : references.entrySet()) {
            var scheme = source.security().schemes().get(entry.getKey());
            var oauth = oauthProfile(scheme);
            var scopes = oauth == null ? Set.<String>of() : Set.copyOf(source.security().alternatives()
                    .get(selection.settings().path("securityAlternative").intValue()).get(entry.getKey()));
            selected.add(new ScopedCredentials.Binding(name, IDENTITY, selection.destination(), entry.getKey(), scheme,
                    entry.getValue(), scopes, oauth));
        }
        var provider = SecretProviders.local(Set.of(), secrets);
        var configured = new ScopedCredentials(selected, ref -> {
            var value = provider.resolve(ref);
            track(observed, value);
            return value;
        }, new OutboundNetwork(connections.tokens(), tls));
        return new RestExecutor(artifact, artifact.sha256(), Map.of(name, binding), LIMITS, scope, credential -> {
            var value = configured.resolve(credential);
            track(observed, value);
            return value;
        }, new OutboundNetwork(connections.business(), tls), audit);
    }

    private static Map<String, String> references(Selection selection) {
        var references = new TreeMap<String, String>();
        selection.references().forEach((scheme, id) -> references.put(scheme, "memory:" + id));
        return references;
    }

    private static RestExecutor.Binding binding(Selection selection, Map<String, String> references, boolean mock) {
        var allowed = Set.of(StudioProtocolRuntime.CALLER);
        return new RestExecutor.Binding(true, true, allowed, allowed, IDENTITY, references,
                Set.copyOf(selection.output()), mock);
    }

    private static RestExecutor preview(CatalogArtifact artifact, String name, Selection selection) throws IOException {
        try {
            return new RestExecutor(artifact, artifact.sha256(), Map.of(name, binding(selection, references(selection), false)),
                    LIMITS, new ReviewedResourceScope(Set.of(selection.grant())),
                    credential -> { throw new IOException("Preview has no credentials."); },
                    new OutboundNetwork(Set.of(), SSLContext.getDefault()), event -> {});
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IOException("Default TLS context is unavailable.");
        }
    }

    private ScopedCredentials.OAuthClient oauthProfile(SecurityScheme scheme) {
        if (!scheme.type().equals("clientCredentials")) {
            return null;
        }
        var profile = connections.oauth().get(URI.create(scheme.tokenUrl()));
        if (profile == null) {
            throw new IllegalArgumentException("This sandbox requires a provisioned OAuth client profile.");
        }
        return profile;
    }

    private String mode(ObjectNode request, Selection selection) {
        var mode = text(request, "mode");
        if (!MODES.contains(mode) || mode.equals("MOCK") && demo == null
                || mode.equals("LIVE") && (demo != null || !selection.settings().path("liveAllowed").asBoolean())) {
            throw new IllegalArgumentException("Load the demo for Mock or review a provisioned sandbox for Live.");
        }
        return mode;
    }

    private Operation operation(String name) {
        return review == null ? missingOperation() : review.operations().stream()
                .filter(op -> op.operationId().equals(name)).findFirst().orElseGet(StudioWorkspace::missingOperation);
    }

    private static Operation missingOperation() {
        throw new IllegalArgumentException("Select an imported operation.");
    }

    private Selection approved(String name) {
        var selected = reviews.get(name);
        if (selected == null) {
            throw new IllegalArgumentException("Review the operation first.");
        }
        return selected;
    }

    private static ObjectNode entry(Verification key, String status) {
        return JSON.createObjectNode().put("operation", key.operation()).put("protocol", key.protocol())
                .put("mode", key.mode()).put("status", status);
    }

    private static void track(ConcurrentLinkedQueue<String> tracked, String value) {
        tracked.add(value);
        var encoded = URLEncoder.encode(value, StandardCharsets.UTF_8);
        if (!encoded.equals(value)) {
            tracked.add(encoded);
            if (encoded.indexOf('+') >= 0) {
                tracked.add(encoded.replace("+", "%20"));
            }
        }
    }

    private static boolean containsCredential(JsonNode body, ConcurrentLinkedQueue<String> tracked) {
        if (body == null || tracked.isEmpty()) {
            return false;
        }
        if (body.isValueNode()) {
            return tracked.stream().anyMatch(body.asText()::contains);
        }
        if (body.isObject()) {
            return body.properties().stream().anyMatch(field -> tracked.stream().anyMatch(field.getKey()::contains)
                    || containsCredential(field.getValue(), tracked));
        }
        return body.valueStream().anyMatch(item -> containsCredential(item, tracked));
    }

    @Override
    public void close() {
        secrets.close();
        if (demo != null) {
            demo.close();
            demo = null;
        }
        review = null;
        artifact = null;
        reviews.clear();
        reports.clear();
    }
}
