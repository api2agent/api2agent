package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.openapi.CatalogReview;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.rest.SpecificationSource;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;

import static io.api2agent.studio.StudioJson.*;

final class StudioWorkspace implements AutoCloseable {
    private static final String IDENTITY = "studio-reviewed-read";
    private static final String POST_IDENTITY = "studio-sandbox-post";
    private static final List<String> POST_OUTPUT = List.of("/ok");
    private static final int MAX_POST_CONFIRMATIONS = 256;
    private static final int MAX_READ_ATTEMPTS = 4096;
    private static final RestExecutor.Limits LIMITS = new RestExecutor.Limits(Duration.ofSeconds(3),
            Duration.ofSeconds(8), 65_536, 131_072, 2, 30);

    private record Selection(JsonNode settings, URI destination, List<String> protocols, List<String> output,
                             ReviewedResourceScope.Grant grant, Map<String, String> references) {
        boolean sandboxPost() {
            return settings.path("sandboxPost").asBoolean();
        }
    }

    private record Verification(String operation, String protocol, String mode) {}
    private record CredentialSlot(String operation, String scheme, URI destination, int alternative) {}
    private record Source(String title, String version, String openApiVersion, String label, String sha256, String kind) {}
    private final LocalOpenApiConverter converter = new LocalOpenApiConverter();
    private final StudioConnections connections;
    private final Map<String, Selection> reviews = new TreeMap<>();
    private final Map<Verification, ObjectNode> reports = new HashMap<>();
    private final Map<CredentialSlot, String> configured = new HashMap<>();
    private final Map<String, String> testedArguments = new HashMap<>();
    private final Set<UUID> readAttempts = new HashSet<>();
    private final Set<UUID> postConfirmations = new HashSet<>();
    private MemorySecrets secrets = new MemorySecrets();
    private CatalogReview review;
    private CatalogArtifact artifact;
    private Source source;
    private String exampleFilename;
    private String exampleDocument;
    private String exampleOrigin;
    private ObjectNode exampleCoverage;
    private boolean demo;
    private boolean wizardActive;
    private ObjectNode wizard = initialWizard("");
    private StudioLocalAgent localAgent;
    private ObjectNode localAddresses;

    StudioWorkspace(StudioConnections connections) {
        this.connections = connections;
    }

    ObjectNode state(String csrf) {
        var state = JSON.createObjectNode().put("demo", demo).put("csrf", csrf);
        state.set("wizard", wizard.deepCopy());
        if (localAddresses != null) state.set("localAgent", localAddresses);
        var approvedSources = state.putArray("approvedSources");
        connections.sources().stream().map(route -> route.address().toASCIIString()).sorted().forEach(approvedSources::add);
        if (source != null) {
            ObjectNode summary = JSON.valueToTree(source);
            var counts = summary.putObject("counts").put("discovered", review.operations().size());
            counts.put("supported", count("SUPPORTED"));
            counts.put("requiresConfiguration", count("REQUIRES_CONFIGURATION"));
            counts.put("unsupported", count("UNSUPPORTED"));
            if (exampleCoverage != null) summary.set("examples", exampleCoverage);
            state.set("source", summary);
        }
        var credentials = state.putObject("credentialStatus");
        configured.forEach((slot, ref) -> {
            if (matchesActiveSlot(slot)) {
                ObjectNode values = credentials.has(slot.operation()) ? (ObjectNode) credentials.get(slot.operation())
                        : credentials.putObject(slot.operation());
                values.put(slot.scheme(), ref.startsWith("memory:") ? "TEMPORARY" : "REFERENCE");
            }
        });
        var operations = state.putArray("operations");
        if (review != null) {
            for (var operation : review.operations()) {
                operations.add(display(operation));
            }
        }
        var approved = state.putObject("reviews");
        reviews.forEach((name, selection) -> approved.set(name, selection.settings()));
        var report = state.putArray("report");
        var mode = verificationMode();
        reviews.forEach((name, selection) -> selection.protocols().forEach(protocol -> {
            var key = new Verification(name, protocol, mode);
            report.add(reports.getOrDefault(key, entry(key, "UNTESTED")));
        }));
        return state;
    }

    private int count(String status) {
        return (int) review.operations().stream().filter(operation -> operation.status().name().equals(status)).count();
    }

    private boolean matchesActiveSlot(CredentialSlot slot) {
        var selection = reviews.get(slot.operation());
        if (selection != null) {
            return selection.destination().equals(slot.destination()) && alternative(selection.settings()) == slot.alternative();
        }
        var destination = wizard.path("serverUrl").asText("");
        return destination.isEmpty() || destination.equals(slot.destination().toASCIIString());
    }

    private ObjectNode display(Operation operation) {
        ObjectNode result = JSON.valueToTree(operation);
        result.remove(List.of("summary", "description", "sourcePointer"));
        result.set("tags", JSON.valueToTree(review.tags(operation.operationId())));
        result.path("responses").forEach(response -> ((ObjectNode) response).remove("description"));
        var provisioned = result.putObject("provisionedCredentials");
        connections.credentialReferences().stream().filter(item -> operation.operationId().equals(item.operation()))
                .sorted(java.util.Comparator.comparing(StudioConnections.CredentialReference::reference)).forEach(item -> {
                    var key = item.address().toASCIIString();
                    var byScheme = provisioned.has(key) ? (ObjectNode) provisioned.get(key) : provisioned.putObject(key);
                    var values = byScheme.has(item.scheme()) ? (com.fasterxml.jackson.databind.node.ArrayNode) byScheme.get(item.scheme())
                            : byScheme.putArray(item.scheme());
                    values.add(item.reference());
                });
        var oauthClients = result.putObject("oauthClients");
        var schemes = operation.security() == null ? Map.<String, SecurityScheme>of() : operation.security().schemes();
        schemes.forEach((name, scheme) -> {
            if ("clientCredentials".equals(scheme.type())) {
                var profile = connections.oauth().get(URI.create(scheme.tokenUrl()));
                if (profile != null) {
                    var peers = oauthClients.putObject(name).put("clientId", profile.clientId()).put("tokenUrl", profile.endpoint().toASCIIString())
                            .put("issuer", profile.issuer().toASCIIString()).putArray("peers");
                    connections.tokens().stream().filter(route -> route.address().equals(profile.endpoint()))
                            .flatMap(route -> route.peers().stream()).map(java.net.InetAddress::getHostAddress).sorted().forEach(peers::add);
                }
            }
        });
        var routes = result.putObject("provisionedPeers");
        connections.business().stream().sorted(java.util.Comparator.comparing(route -> route.address().toString()))
                .filter(route -> operation.serverOptions().isEmpty() || operation.serverOptions().contains(route.address().toString()))
                .forEach(route -> {
                    var values = routes.putArray(route.address().toString());
                    route.peers().stream().map(java.net.InetAddress::getHostAddress).sorted().forEach(values::add);
                });
        if (sandboxPostCandidate(operation)) {
            var resources = new TreeMap<String, java.util.SortedSet<String>>();
            connections.sandboxPosts().stream().filter(post -> post.operation().equals(operation.operationId())
                    && allowedServer(operation, post.address())).forEach(post -> resources
                    .computeIfAbsent(post.address().toASCIIString(), ignored -> new java.util.TreeSet<>()).add(post.resourcePath()));
            if (!resources.isEmpty()) {
                result.set("sandboxPostDestinations", JSON.valueToTree(resources.keySet()));
                result.set("sandboxPostResources", JSON.valueToTree(resources));
            }
        }
        return result;
    }

    void importFile(ObjectNode request) throws Exception {
        if (request.has("url")) {
            fields(request, "url");
            var uri = URI.create(text(request, "url").trim());
            var document = new SpecificationSource(connections.sources(), SSLContext.getDefault()).read(uri);
            var origin = uri.getScheme().toLowerCase(java.util.Locale.ROOT) + "://" + uri.getRawAuthority();
            importDocument(document.filename(), document.bytes(), origin + uri.getRawPath(), "URL", origin);
            return;
        }
        var upload = upload(request);
        importDocument(upload.filename(), upload.bytes(), upload.filename(), "FILE", null);
    }

    void importLegacyFile(ObjectNode request) throws IOException {
        var upload = upload(request);
        var bytes = upload.bytes();
        replace(converter.inspectUpload(upload.filename(), bytes), upload.filename(), bytes, "FILE");
    }

    private static SpecificationSource.Document upload(ObjectNode request) {
        fields(request, "filename", "source");
        var name = text(request, "filename");
        if (name.length() > 255 || name.codePoints().anyMatch(Character::isISOControl) || name.contains("/") || name.contains("\\")) {
            throw new IllegalArgumentException("Expected a local filename.");
        }
        var bytes = text(request, "source").getBytes(StandardCharsets.UTF_8);
        return new SpecificationSource.Document(name, bytes);
    }

    private void importDocument(String filename, byte[] bytes, String label, String kind, String origin) throws IOException {
        var candidate = converter.inspectStudioImport(filename, bytes, origin);
        var document = new String(bytes, StandardCharsets.UTF_8);
        var coverage = ExampleConversion.coverage(filename, document, origin);
        replace(candidate, label, bytes, kind);
        exampleFilename = filename;
        exampleDocument = document;
        exampleOrigin = origin;
        exampleCoverage = coverage;
    }

    record ProjectSelection(String protocol, String language, Set<String> operations, String fingerprint) {}

    ProjectSelection projectSelection(ObjectNode input) throws IOException {
        var protocol = text(input, "protocol");
        var language = text(input, "language");
        var operations = strings(input, "operations", 2048);
        if (exampleDocument == null || !PROTOCOLS.contains(protocol) || operations.isEmpty()) {
            throw new IllegalArgumentException("Import an OpenAPI document and select the protocol and operations.");
        }
        ExampleProject.target(language, protocol);
        var configuration = JSON.createObjectNode().put("sha256", source.sha256())
                .put("origin", exampleOrigin).put("protocol", protocol).put("language", language);
        configuration.set("operations", JSON.valueToTree(operations));
        return new ProjectSelection(protocol, language, Set.copyOf(operations), digest(JSON.writeValueAsBytes(configuration)));
    }

    byte[] exportExamples(ProjectSelection selection) throws IOException {
        return ExampleConversion.archive(exampleFilename, exampleDocument, selection.protocol(), selection.language(),
                exampleOrigin, selection.operations(), source.sha256());
    }

    CatalogReview importedCatalog() {
        return review;
    }

    void demo() throws IOException {
        var bytes = StudioMock.DEMO_SOURCE.getBytes(StandardCharsets.UTF_8);
        replace(converter.inspectUpload("ecommerce.yaml", bytes), "Ecommerce demo", bytes, "DEMO");
    }

    void verifyDemo() throws Exception {
        demo();
        var selection = JSON.createObjectNode().put("operation", "getProduct")
                .put("serverUrl", operation("getProduct").serverOptions().getFirst())
                .put("confirmedNoAuthentication", true).put("resourcePath", "/products/123").put("excludedUnsupported", true);
        selection.putArray("protocols").add("MCP").add("A2A");
        selection.putArray("outputPointers").add("/id");
        selection.putArray("peers");
        selection.putObject("argumentProfile");
        approve(selection);
        for (var protocol : List.of("MCP", "A2A")) {
            var request = JSON.createObjectNode().put("operation", "getProduct").put("mode", "MOCK")
                    .put("protocol", protocol);
            request.putObject("arguments").putObject("parameters").putObject("path").put("id", 123);
            var result = verify(request);
            if (!"PASSED".equals(result.path("status").textValue())
                    || result.at("/body/body/id").intValue() != 123
                    || !result.at("/body/body/name").isMissingNode()) {
                throw new IOException("The local demo verification did not pass.");
            }
        }
    }

    private void replace(CatalogReview candidate, String label, byte[] bytes, String kind) {
        close();
        secrets = new MemorySecrets();
        review = candidate;
        demo = "DEMO".equals(kind);
        source = new Source(safeLabel(candidate.title(), 100), safeLabel(candidate.version(), 64),
                candidate.catalog().openApiVersion(), safeLabel(label, 255), digest(bytes), kind);
        wizard = initialWizard(source.title());
    }

    private static String safeLabel(String value, int maximum) {
        var cleaned = value.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").strip();
        return cleaned.length() > maximum ? cleaned.substring(0, maximum) : cleaned;
    }

    private static ObjectNode initialWizard(String name) {
        var value = JSON.createObjectNode().put("mode", "MOCK").put("agentName", name)
                .put("environment", "sandbox").put("serverUrl", "").put("destinationConfirmed", false).put("productionConfirmed", false);
        value.putArray("protocols").add("A2A").add("MCP");
        return value;
    }

    void wizard(ObjectNode input) {
        fields(input, "mode", "agentName", "protocols", "environment", "serverUrl", "destinationConfirmed", "productionConfirmed");
        if (review == null) {
            throw new IllegalArgumentException("Import an API first.");
        }
        var next = wizard.deepCopy();
        input.properties().forEach(field -> next.set(field.getKey(), field.getValue()));
        var mode = text(next, "mode");
        var name = text(next, "agentName");
        var enabled = strings(next, "protocols", 2);
        var environment = text(next, "environment");
        var destination = next.path("serverUrl");
        var server = "LIVE".equals(mode) && destination.isTextual() ? URI.create(destination.textValue()) : null;
        if (!MODES.contains(mode) || enabled.isEmpty() || !PROTOCOLS.containsAll(enabled) || name.length() > 100
                || name.codePoints().anyMatch(Character::isISOControl) || !Set.of("sandbox", "development", "staging", "production", "custom").contains(environment)
                || !destination.isTextual() || mode.equals("LIVE") && (demo || !validLiveDestination(server)
                || !flag(next, "destinationConfirmed") || environment.equals("production")
                && !connections.peers(server).isEmpty() && !flag(next, "productionConfirmed"))) {
            throw new IllegalArgumentException("Review the mode, protocols and HTTPS destination.");
        }
        next.set("protocols", JSON.valueToTree(enabled));
        if (!next.equals(wizard)) {
            stopLocal();
            boolean connectionChanged = !next.path("mode").equals(wizard.path("mode")) || !next.path("serverUrl").equals(wizard.path("serverUrl"));
            if (connectionChanged) {
                var activeDestination = destination.asText("");
                configured.entrySet().removeIf(entry -> {
                    boolean remove = !mode.equals("LIVE") || !entry.getKey().destination().toASCIIString().equals(activeDestination);
                    if (remove) revoke(entry.getValue());
                    return remove;
                });
            }
            reviews.clear();
            artifact = null;
            reports.clear();
            testedArguments.clear();
        }
        wizard = next;
        wizardActive = true;
    }

    private static boolean validLiveDestination(URI server) {
        return server != null && "https".equals(server.getScheme()) && server.getHost() != null
                && server.getRawUserInfo() == null && server.getRawQuery() == null && server.getRawFragment() == null
                && server.getPort() != 0 && server.getPort() <= 65535 && server.equals(server.normalize());
    }

    void reset() {
        close();
        secrets = new MemorySecrets();
    }

    void approve(ObjectNode request) throws IOException {
        fields(request, "operation", "serverUrl", "securityAlternative", "confirmedNoAuthentication", "protocols",
                "resourcePath", "argumentProfile", "outputPointers", "peers", "liveAllowed", "allowNonHeaderApiKeys",
                "excludedUnsupported", "sandboxPost");
        var name = text(request, "operation");
        var operation = operation(name);
        var destination = URI.create(text(request, "serverUrl"));
        var path = text(request, "resourcePath");
        boolean post = flag(request, "sandboxPost");
        boolean live = flag(request, "liveAllowed");
        var protocols = strings(request, "protocols", 2);
        var pointers = strings(request, "outputPointers", 32);
        if (!reviews.containsKey(name) && reviews.size() >= 24
                || !post && (!isRead(operation) || operation.requestBody() != null && operation.requestBody().required())
                || post && (!live || !sandboxPostAllowed(operation, destination) || !POST_OUTPUT.equals(pointers)
                || !connections.sandboxPosts().contains(new StudioConnections.SandboxPost(name, destination, path))
                || flag(request, "confirmedNoAuthentication") || !bearerAlternative(operation, alternative(request)))) {
            throw new IllegalArgumentException("Review an available read or a provisioned sandbox POST.");
        }
        if (protocols.isEmpty() || !PROTOCOLS.containsAll(protocols) || pointers.stream().anyMatch(pointer ->
                !pointer.isEmpty() && (!pointer.startsWith("/") || pointer.matches(".*~(?![01]).*")))) {
            throw new IllegalArgumentException("Review protocol settings and output pointers.");
        }
        if (wizardActive && (!protocols.equals(strings(wizard, "protocols", 2)) || live != "LIVE".equals(wizard.path("mode").textValue())
                || live && !destination.toASCIIString().equals(wizard.path("serverUrl").textValue())
                || count("UNSUPPORTED") > 0 && !flag(request, "excludedUnsupported"))) {
            throw new IllegalArgumentException("Review the enabled protocols, connection and unsupported operations.");
        }
        var peers = strings(request, "peers", 32);
        var permitted = connections.peers(destination);
        if (live && (demo || permitted.isEmpty() && (!wizardActive || post)
                || !StudioConnections.peerSet(peers).equals(permitted))) {
            throw new IllegalArgumentException("Live verification requires the provisioned HTTPS sandbox and its reviewed peers.");
        }
        var grant = new ReviewedResourceScope.Grant(StudioProtocolRuntime.CALLER, name, post ? POST_IDENTITY : IDENTITY, path,
                object(request, "argumentProfile"));
        var settings = JSON.createObjectNode().put("serverUrl", destination.toASCIIString())
                .put("confirmedNoAuthentication", flag(request, "confirmedNoAuthentication"))
                .put("resourcePath", grant.concretePath()).put("liveAllowed", live)
                .put("allowNonHeaderApiKeys", flag(request, "allowNonHeaderApiKeys"));
        if (post) settings.put("sandboxPost", true);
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
        if ((live || !wizardActive) && !settings.path("allowNonHeaderApiKeys").asBoolean() && schemes.valueStream().anyMatch(scheme ->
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
        stopLocal();
        reviews.put(name, replacement);
        artifact = report;
        reports.clear();
        testedArguments.clear();
    }

    void approvals(ObjectNode input) throws IOException {
        fields(input, "operations", "confirmedRead");
        var selected = input.path("operations");
        if (!selected.isArray() || selected.isEmpty() || selected.size() > 24 || !flag(input, "confirmedRead")
                && selected.valueStream().anyMatch(item -> !item.path("sandboxPost").asBoolean())) {
            throw new IllegalArgumentException("Select and confirm each reviewed operation.");
        }
        var previous = new TreeMap<>(reviews);
        var previousReports = new HashMap<>(reports);
        var previousArguments = new HashMap<>(testedArguments);
        var previousArtifact = artifact;
        reviews.clear();
        try {
            for (var operation : selected) {
                if (!(operation instanceof ObjectNode candidate)) throw new IllegalArgumentException("Expected a reviewed operation.");
                approve(candidate);
            }
            if (reviews.size() != selected.size()) {
                throw new IllegalArgumentException("The review contains a duplicate operation.");
            }
        } catch (IOException | RuntimeException invalid) {
            reviews.clear();
            reviews.putAll(previous);
            reports.clear();
            reports.putAll(previousReports);
            testedArguments.clear();
            testedArguments.putAll(previousArguments);
            artifact = previousArtifact;
            throw invalid;
        }
    }

    void invalidate(ObjectNode input) {
        fields(input, "operation", "protocols");
        if (input.isEmpty()) {
            reports.clear();
            testedArguments.clear();
            return;
        }
        String operation = text(input, "operation");
        if (input.has("protocols")) {
            var protocols = strings(input, "protocols", 2);
            if (protocols.isEmpty() || !approved(operation).protocols().containsAll(protocols)) {
                throw new IllegalArgumentException("Select reviewed protocols.");
            }
            reports.keySet().removeIf(key -> key.operation().equals(operation) && protocols.contains(key.protocol()));
            return;
        }
        reports.keySet().removeIf(key -> key.operation().equals(operation));
        testedArguments.remove(operation);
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

    void secret(ObjectNode request, Duration ttl) throws IOException {
        fields(request, "operation", "scheme", "value", "reference", "serverUrl", "securityAlternative");
        var name = text(request, "operation");
        var scheme = text(request, "scheme");
        var operation = operation(name);
        var slot = request.has("serverUrl")
                ? new CredentialSlot(name, scheme, URI.create(text(request, "serverUrl")), alternative(request))
                : slot(name, approved(name), scheme);
        if (ttl.isNegative() || ttl.isZero() || demo || request.has("value") == request.has("reference")
                || connections.peers(slot.destination()).isEmpty() || !allowedServer(operation, slot.destination())
                || !canConfigure(operation, slot.destination(), slot.alternative())
                || !alternative(operation, slot.alternative()).containsKey(scheme)) {
            throw new IllegalArgumentException("Select a provisioned operation and authentication scheme.");
        }
        String reference;
        if (request.has("reference")) {
            reference = text(request, "reference");
            if (!connections.permitsReference(name, scheme, slot.destination(), reference)) {
                throw new IllegalArgumentException("Select a provisioned credential reference.");
            }
            SecretProviders.local(connections.secretRoots(), secrets).resolve(reference);
        } else {
            var value = text(request, "value").toCharArray();
            reference = "memory:" + UUID.randomUUID();
            try {
                secrets.put(reference.substring("memory:".length()), value, ttl);
            } finally {
                Arrays.fill(value, '\0');
            }
        }
        if (!configured.containsKey(slot) && configured.size() >= 96) {
            revoke(reference);
            throw new IllegalArgumentException("The session credential limit was reached.");
        }
        var previous = configured.put(slot, reference);
        if (previous != null) revoke(previous);
        invalidate(JSON.createObjectNode().put("operation", name));
    }

    ObjectNode checkConnection(ObjectNode input) throws Exception {
        fields(input, "serverUrl", "operation", "securityAlternative");
        var server = URI.create(text(input, "serverUrl"));
        var operation = operation(text(input, "operation"));
        if (demo || !wizardActive || !"LIVE".equals(wizard.path("mode").textValue())
                || !server.toASCIIString().equals(wizard.path("serverUrl").textValue())
                || connections.peers(server).isEmpty() || !allowedServer(operation, server)
                || !canConfigure(operation, server, alternative(input))) {
            throw new IllegalArgumentException("Select a provisioned destination.");
        }
        var selected = alternative(operation, alternative(input));
        var provider = SecretProviders.local(connections.secretRoots(), secrets);
        var oauthAcquired = false;
        for (var item : selected.entrySet()) {
            var scheme = operation.security().schemes().get(item.getKey());
            var slot = new CredentialSlot(operation.operationId(), item.getKey(), server, alternative(input));
            var reference = configured.get(slot);
            if (reference == null) throw new IllegalArgumentException("Configure the required credential.");
            var oauth = oauthProfile(scheme);
            var identity = isRead(operation) ? IDENTITY : POST_IDENTITY;
            var binding = new ScopedCredentials.Binding(operation.operationId(), identity, server, item.getKey(), scheme,
                    reference, Set.copyOf(item.getValue()), oauth);
            if (oauth == null) {
                ScopedCredentials.checkRequiredSecrets(Set.of(binding), provider);
            } else {
                var credentials = new ScopedCredentials(Set.of(binding), provider, new OutboundNetwork(connections.tokens(), SSLContext.getDefault()));
                credentials.resolve(new RestExecutor.CredentialRequest(operation.operationId(), identity, server, item.getKey(),
                        scheme, reference, item.getValue(), Duration.ofSeconds(8)));
                oauthAcquired = true;
            }
        }
        return JSON.createObjectNode().put("status", "CONFIGURED").put("message", oauthAcquired
                ? "Token obtained. API permissions will be checked in Test." : "Connection configured. Access will be checked in Test.");
    }

    private boolean canConfigure(Operation operation, URI destination, int alternative) {
        return isRead(operation) && operation.status() != io.api2agent.core.OperationCatalog.Status.UNSUPPORTED
                || sandboxPostAllowed(operation, destination) && bearerAlternative(operation, alternative);
    }

    private boolean sandboxPostAllowed(Operation operation, URI destination) {
        return !demo && wizardActive && "LIVE".equals(wizard.path("mode").asText())
                && "sandbox".equals(wizard.path("environment").asText())
                && destination.toASCIIString().equals(wizard.path("serverUrl").asText())
                && sandboxPostCandidate(operation) && allowedServer(operation, destination)
                && connections.sandboxPosts().stream().anyMatch(post -> post.operation().equals(operation.operationId())
                && post.address().equals(destination));
    }

    private static boolean sandboxPostCandidate(Operation operation) {
        if (!"POST".equals(operation.method()) || operation.status() == io.api2agent.core.OperationCatalog.Status.UNSUPPORTED
                || operation.requestBody() == null || !"application/json".equals(operation.requestBody().mediaType())) {
            return false;
        }
        if (java.util.stream.IntStream.range(0, operation.security().alternatives().size())
                .noneMatch(index -> bearerAlternative(operation, index))) return false;
        boolean signal = false;
        for (var response : operation.responses()) {
            if (response.status() < 200 || response.status() >= 300 || response.schema() == null) continue;
            try {
                var ok = JSON.readTree(response.schema().json()).at("/properties/ok");
                if (!ok.isMissingNode() && !ok.path("writeOnly").asBoolean()) {
                    if (!"boolean".equals(ok.path("type").asText()) || ok.path("nullable").asBoolean()) return false;
                    signal = true;
                }
            } catch (IOException invalid) {
                return false;
            }
        }
        return signal;
    }

    private static boolean bearerAlternative(Operation operation, int index) {
        var choices = operation.security().alternatives();
        if (index < 0 || index >= choices.size() || choices.get(index).size() != 1) return false;
        var scheme = operation.security().schemes().get(choices.get(index).keySet().iterator().next());
        return scheme != null && "bearer".equals(scheme.type());
    }

    private static boolean isRead(Operation operation) {
        return "GET".equals(operation.method()) || "HEAD".equals(operation.method());
    }

    private static boolean allowedServer(Operation operation, URI server) {
        return operation.serverOptions().isEmpty() || operation.serverOptions().contains(server.toASCIIString());
    }

    private static int alternative(JsonNode selection) {
        var value = selection.path("securityAlternative");
        return value.isMissingNode() ? -1 : value.isIntegralNumber() && value.canConvertToInt() ? value.intValue() : -2;
    }

    private static Map<String, List<String>> alternative(Operation operation, int index) {
        var choices = operation.security().alternatives();
        if (choices.isEmpty() && index == -1) return Map.of();
        if (index < 0 || index >= choices.size()) throw new IllegalArgumentException("Choose an available authentication alternative.");
        return choices.get(index);
    }

    private static CredentialSlot slot(String name, Selection selection, String scheme) {
        return new CredentialSlot(name, scheme, selection.destination(), alternative(selection.settings()));
    }

    private void revoke(String reference) {
        if (reference.startsWith("memory:")) secrets.revoke(reference.substring("memory:".length()));
    }

    String verificationMode() {
        return wizard.path("mode").textValue();
    }

    boolean hasDeploymentEvidence() {
        var mode = verificationMode();
        return !demo && wizardActive && !reviews.isEmpty() && !hasSandboxPost()
                && reviews.values().stream().allMatch(selection -> selection.protocols().stream().allMatch(protocol -> {
                    var report = reports.get(new Verification(selection.grant().operation(), protocol, mode));
                    return report != null && "PASSED".equals(report.path("status").textValue());
                }));
    }

    boolean canStartLocal() {
        return !demo && wizardActive && "LIVE".equals(verificationMode()) && !reviews.isEmpty()
                && !canExportPendingLiveTemplate()
                && reviews.values().stream().allMatch(item -> !item.sandboxPost() && item.references().isEmpty()
                        && flag(item.settings(), "confirmedNoAuthentication"));
    }

    boolean canExportPendingLiveTemplate() {
        return !demo && wizardActive && "LIVE".equals(verificationMode()) && !hasSandboxPost()
                && reviews.values().stream().anyMatch(selection -> connections.peers(selection.destination()).isEmpty());
    }

    void startLocal(StudioLocalLauncher launcher) throws Exception {
        if (!canStartLocal()) throw new IllegalArgumentException("Review anonymous Live reads first.");
        if (localAgent != null) return;
        var started = launcher.start(configuration());
        try {
            localAddresses = started.addresses();
            localAgent = started;
        } catch (IOException failure) {
            started.close();
            throw failure;
        }
    }

    ObjectNode localConnection(Duration remaining) throws IOException {
        if (localAgent == null) throw new IllegalArgumentException("Start the local agent first.");
        return localAgent.connection(remaining);
    }

    ObjectNode callLocal(ObjectNode input) {
        fields(input, "operation", "protocol", "arguments", "confirmedLive");
        var name = text(input, "operation");
        var protocol = text(input, "protocol");
        if (localAgent == null || !flag(input, "confirmedLive") || !approved(name).protocols().contains(protocol)) {
            throw new IllegalArgumentException("Start the local agent and confirm the reviewed Live call.");
        }
        return localAgent.verify(protocol, name, object(input, "arguments"));
    }

    void stopLocal() {
        var running = localAgent;
        localAgent = null;
        localAddresses = null;
        if (running != null) {
            try {
                running.close();
            } catch (IOException failure) {
                System.getLogger(StudioWorkspace.class.getName()).log(System.Logger.Level.WARNING, "Unable to close the local agent.");
            }
        }
    }

    ObjectNode configuration() throws Exception {
        if (hasSandboxPost()) {
            throw new IllegalArgumentException("Remove sandbox POST operations before exporting a deployment review.");
        }
        return configurationSnapshot();
    }

    private boolean hasSandboxPost() {
        return reviews.values().stream().anyMatch(Selection::sandboxPost);
    }

    private ObjectNode configurationSnapshot() throws Exception {
        if (artifact == null) {
            throw new IllegalArgumentException("Review an operation first.");
        }
        var result = JSON.createObjectNode().put("version", 1).put("artifactSha256", artifact.sha256());
        result.set("artifact", JSON.readTree(artifact.canonicalJson()));
        var config = result.putObject("reviews");
        reviews.forEach((id, selected) -> config.set(id, selected.settings()));
        return result.put("digest", digest(JSON.writeValueAsBytes(canonical(result))));
    }

    static String digest(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable.", failure);
        }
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
        var mode = text(request, "mode");
        if (!MODES.contains(mode) || selected.sandboxPost() && !"LIVE".equals(mode)) {
            throw new IllegalArgumentException("Select a verification mode.");
        }
        if (localAgent != null && "LIVE".equals(mode)) {
            return localAgent.inspect(operation);
        }
        try (var runtime = new StudioProtocolRuntime(preview(artifact, operation, selected),
                Set.copyOf(selected.protocols()), selected.sandboxPost())) {
            return runtime.inspect(operation);
        }
    }

    ObjectNode verify(ObjectNode request) throws Exception {
        fields(request, "operation", "mode", "protocol", "confirmedLive", "confirmedPost", "confirmationId", "attemptId", "arguments", "bodyJson");
        String operation = text(request, "operation");
        var selected = approved(operation);
        var mode = mode(request, selected);
        if ("LIVE".equals(mode) && connections.peers(selected.destination()).isEmpty()) {
            throw new IllegalArgumentException("Configure the destination peers before running Live verification.");
        }
        var protocol = text(request, "protocol");
        if (!selected.protocols().contains(protocol) || mode.equals("LIVE") && !flag(request, "confirmedLive")) {
            throw new IllegalArgumentException("Select a reviewed protocol and explicitly confirm each Live request.");
        }
        var attemptId = readAttemptId(request, selected);
        var key = new Verification(operation, protocol, mode);
        var arguments = object(request, "arguments").deepCopy();
        if (request.has("bodyJson")) {
            if (!selected.sandboxPost() || arguments.has("body")) {
                throw new IllegalArgumentException("Supply a single sandbox POST body.");
            }
            arguments.set("body", JSON.readTree(text(request, "bodyJson")));
        }
        if (selected.sandboxPost()) {
            confirmSandboxPost(request, operation, selected, mode);
        } else if (flag(request, "confirmedPost") || request.has("confirmationId")) {
            throw new IllegalArgumentException("POST confirmation applies only to a sandbox POST review.");
        }
        var argumentDigest = digest(JSON.writeValueAsBytes(canonical(arguments)));
        if (attemptId != null) {
            if (readAttempts.contains(attemptId)) {
                var previous = reports.get(key);
                if (previous != null && attemptId.toString().equals(previous.path("attemptId").textValue())
                        && argumentDigest.equals(testedArguments.get(operation))) {
                    return previous;
                }
                throw new IllegalArgumentException("The read verification attempt is no longer current.");
            }
            if (readAttempts.size() >= MAX_READ_ATTEMPTS) {
                throw new IllegalArgumentException("Start a new Studio session to continue testing reads.");
            }
            readAttempts.add(attemptId);
        }
        var previousArguments = testedArguments.put(operation, argumentDigest);
        if (previousArguments != null && !argumentDigest.equals(previousArguments)) {
            reports.keySet().removeIf(item -> item.operation().equals(operation));
        }
        var observed = new ConcurrentLinkedQueue<String>();
        var event = new CompletableFuture<RestExecutor.Event>();
        var logger = new RuntimeAudit(System.getLogger("io.api2agent.studio.audit"));
        RestExecutor.Audit audit = value -> { event.complete(value); logger.record(value); };
        long begin = System.nanoTime();
        ObjectNode result;
        try (var fixture = "MOCK".equals(mode) ? new StudioMock(artifact, operation, selected.grant().concretePath()) : null;
             var runtime = new StudioProtocolRuntime(executor(operation, selected, fixture, observed, audit, arguments),
                     Set.of(protocol), selected.sandboxPost())) {
            result = runtime.verify(protocol, operation, arguments);
            if (containsCredential(result.get("body"), observed)) {
                result.remove("body");
                result.put("status", "FAILED").put("code", "RESPONSE_REDACTED");
            }
        } catch (IOException failure) {
            result = entry(key, "FAILED").put("code", "PROTOCOL_VERIFICATION_FAILED");
        } catch (IllegalArgumentException failure) {
            if (!"MOCK".equals(mode)) throw failure;
            result = entry(key, "FAILED").put("code", "MOCK_RESPONSE_UNAVAILABLE");
        } finally {
            observed.clear();
        }
        if (selected.sandboxPost() && "PROTOCOL_VERIFICATION_FAILED".equals(result.path("code").asText())) {
            result.put("code", "OUTCOME_UNKNOWN");
        }
        result.put("operation", operation).put("mode", mode).put("protocol", protocol)
                .put("elapsedMillis", Duration.ofNanos(System.nanoTime() - begin).toMillis())
                .put("synthetic", "MOCK".equals(mode))
                .put("digest", configurationSnapshot().path("digest").textValue());
        if (result.has("upstreamStatus") || event.isDone()) {
            try {
                var recorded = event.get(150, TimeUnit.MILLISECONDS);
                result.put("correlationId", recorded.correlationId().toString());
                result.put("outcome", recorded.outcome() == null ? "SUCCESS" : recorded.outcome().name());
                if (recorded.upstreamStatus() != null) {
                    var sourceOperation = operation(operation);
                    result.put("method", sourceOperation.method()).put("resource", sourceOperation.pathTemplate());
                    result.put("upstreamStatus", recorded.upstreamStatus());
                }
            } catch (java.util.concurrent.TimeoutException ignored) {
                result.remove("correlationId");
            }
        }
        if (attemptId != null) result.put("attemptId", attemptId.toString());
        reports.put(key, result);
        return result;
    }

    private static UUID readAttemptId(ObjectNode request, Selection selected) {
        if (!request.has("attemptId")) return null;
        var raw = text(request, "attemptId");
        var id = UUID.fromString(raw);
        if (selected.sandboxPost() || !id.toString().equals(raw)) {
            throw new IllegalArgumentException("Use a valid read verification attempt ID.");
        }
        return id;
    }

    private void confirmSandboxPost(ObjectNode request, String operation, Selection selected, String mode) throws Exception {
        if (!"LIVE".equals(mode) || !flag(request, "confirmedPost") || postConfirmations.size() >= MAX_POST_CONFIRMATIONS) {
            throw new IllegalArgumentException("Confirm a new sandbox POST attempt.");
        }
        var raw = text(request, "confirmationId");
        var id = UUID.fromString(raw);
        if (!id.toString().equals(raw) || postConfirmations.contains(id)) {
            throw new IllegalArgumentException("Use a new sandbox POST confirmation.");
        }
        var connection = JSON.createObjectNode().put("operation", operation).put("serverUrl", selected.destination().toASCIIString())
                .put("securityAlternative", alternative(selected.settings()));
        checkConnection(connection);
        postConfirmations.add(id);
    }

    void withMock(String name, String protocol, QuickConversion.Session session) throws Exception {
        var selection = approved(name);
        var audit = new RuntimeAudit(System.getLogger("io.api2agent.studio.audit"));
        try (var mock = new StudioMock(artifact, name, selection.grant().concretePath());
             var agent = StudioLocalAgent.start(executor(name, selection, mock, new ConcurrentLinkedQueue<>(),
                     audit, JSON.createObjectNode()), Set.of(protocol))) {
            session.run(name, agent);
        }
    }

    private RestExecutor executor(String name, Selection selection, StudioMock fixture, ConcurrentLinkedQueue<String> observed,
                                  RestExecutor.Audit audit, ObjectNode arguments)
            throws Exception {
        var scope = new ReviewedResourceScope(Set.of(selection.grant()));
        var tls = SSLContext.getDefault();
        if (fixture != null) {
            var fixtureArtifact = fixture.artifact();
            return new RestExecutor(fixtureArtifact, fixtureArtifact.sha256(), Map.of(name, binding(selection, Map.of(), true)), LIMITS, scope,
                    credential -> { throw new IOException("Fixture credentials are unavailable."); }, tls, audit);
        }
        var defaults = references(selection);
        var references = new TreeMap<String, String>();
        defaults.forEach((scheme, placeholder) -> references.put(scheme, configured.getOrDefault(slot(name, selection, scheme), placeholder)));
        var binding = binding(selection, references, false);
        var source = operation(name);
        var selected = new HashSet<ScopedCredentials.Binding>();
        for (var entry : references.entrySet()) {
            var scheme = source.security().schemes().get(entry.getKey());
            var oauth = oauthProfile(scheme);
            var scopes = oauth == null ? Set.<String>of() : Set.copyOf(source.security().alternatives()
                    .get(selection.settings().path("securityAlternative").intValue()).get(entry.getKey()));
            selected.add(new ScopedCredentials.Binding(name, selection.grant().identity(), selection.destination(), entry.getKey(), scheme,
                    entry.getValue(), scopes, oauth));
        }
        var provider = SecretProviders.local(connections.secretRoots(), secrets);
        var configured = new ScopedCredentials(selected, ref -> {
            var value = provider.resolve(ref);
            track(observed, value);
            return value;
        }, new OutboundNetwork(connections.tokens(), tls));
        RestExecutor.CredentialProvider credentials = credential -> {
            var value = configured.resolve(credential);
            track(observed, value);
            return value;
        };
        var network = new OutboundNetwork(connections.business(), tls);
        var bindings = Map.of(name, binding);
        var scopedArtifact = protocolArtifact(artifact, name, selection);
        return selection.sandboxPost()
                ? RestExecutor.forStudioPost(scopedArtifact, scopedArtifact.sha256(), bindings, LIMITS, scope, credentials, network,
                audit, name, arguments)
                : new RestExecutor(scopedArtifact, scopedArtifact.sha256(), bindings, LIMITS, scope, credentials, network, audit);
    }

    private static Map<String, String> references(Selection selection) {
        var references = new TreeMap<String, String>();
        selection.references().forEach((scheme, id) -> references.put(scheme, "memory:" + id));
        return references;
    }

    private static RestExecutor.Binding binding(Selection selection, Map<String, String> references, boolean mock) {
        var allowed = Set.of(StudioProtocolRuntime.CALLER);
        return new RestExecutor.Binding(true, !selection.sandboxPost(), allowed, allowed, selection.grant().identity(), references,
                Set.copyOf(selection.output()), mock);
    }

    private RestExecutor preview(CatalogArtifact artifact, String name, Selection selection) throws IOException {
        try {
            var bindings = Map.of(name, binding(selection, references(selection), false));
            var scope = new ReviewedResourceScope(Set.of(selection.grant()));
            RestExecutor.CredentialProvider credentials = credential -> { throw new IOException("Preview has no credentials."); };
            var network = new OutboundNetwork(Set.of(), SSLContext.getDefault());
            var scopedArtifact = protocolArtifact(artifact, name, selection);
            return selection.sandboxPost()
                    ? RestExecutor.forStudioPost(scopedArtifact, scopedArtifact.sha256(), bindings, LIMITS, scope, credentials, network,
                    event -> {}, name, null)
                    : new RestExecutor(scopedArtifact, scopedArtifact.sha256(), bindings, LIMITS, scope, credentials, network, event -> {});
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IOException("Default TLS context is unavailable.");
        }
    }

    private CatalogArtifact protocolArtifact(CatalogArtifact artifact, String name, Selection selection) throws IOException {
        return selection.sandboxPost() ? converter.exportReviewed(review, exportSelection(Map.of(name, selection))) : artifact;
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
        if (!MODES.contains(mode) || wizardActive && !mode.equals(wizard.path("mode").textValue())
                || mode.equals("LIVE") && (demo || !selection.settings().path("liveAllowed").asBoolean())) {
            throw new IllegalArgumentException("Choose the reviewed mode or set up an approved Live destination.");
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
        stopLocal();
        secrets.close();
        demo = false;
        source = null;
        exampleFilename = null;
        exampleDocument = null;
        exampleOrigin = null;
        exampleCoverage = null;
        wizard = initialWizard("");
        wizardActive = false;
        review = null;
        artifact = null;
        reviews.clear();
        reports.clear();
        configured.clear();
        testedArguments.clear();
    }
}
