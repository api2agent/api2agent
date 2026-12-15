package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.Status;
import io.api2agent.security.ReviewedResourceScope;
import java.io.IOException;
import java.net.URI;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static io.api2agent.studio.StudioJson.*;

final class QuickConversion {
    private static final int MAX_PLAN_BYTES = 98_304;
    private static final int MAX_OPERATIONS = 24;
    private static final int NO_SECURITY_ALTERNATIVE = -1;
    private static final int CREDENTIALS_REQUIRED = -2;
    private static final Set<String> SCALARS = Set.of("string", "integer", "number", "boolean", "null");
    private static final Pattern CREDENTIAL_NAME = Pattern.compile(
            "(?:^|[^a-z0-9])(?:authorization|credentials?|passcode|password|secret|token|cookie)(?:[^a-z0-9]|$)|"
                    + "api[^a-z0-9]*key|private[^a-z0-9]*key|(?:access|refresh|id)token|clientsecret");

    private QuickConversion() {}

    static ObjectNode preview(ObjectNode input) throws Exception {
        fields(input, "filename", "source", "protocol", "format", "language", "operation", "sourceOrigin");
        var protocol = text(input, "protocol");
        if (!PROTOCOLS.contains(protocol)) throw new IllegalArgumentException("Select one supported protocol.");
        if (input.has("language")) {
            fields(input, "filename", "source", "protocol", "language", "operation", "sourceOrigin");
            return ExampleConversion.preview(text(input, "filename"), text(input, "source"), protocol,
                    text(input, "language"), input.has("operation") ? text(input, "operation") : null,
                    input.has("sourceOrigin") ? text(input, "sourceOrigin") : null);
        }
        if (input.has("operation") || input.has("sourceOrigin")) throw new IllegalArgumentException("Choose a target language.");
        if (input.has("format")) {
            if (!protocol.equals("A2A") || !text(input, "format").equals("JAVA_A2A")) {
                throw new IllegalArgumentException("Unsupported code format.");
            }
            return ExampleConversion.preview(text(input, "filename"), text(input, "source"), protocol, null, null, null);
        }
        var upload = input.deepCopy();
        upload.remove("protocol");
        try (var workspace = new StudioWorkspace(new StudioConnections(Set.of(), Set.of(), Map.of()))) {
            workspace.importLegacyFile(upload);
            var catalog = workspace.importedCatalog();
            var result = JSON.createObjectNode().put("title", workspace.state("").at("/source/title").asText()).put("protocol", protocol);
            var mappings = result.putArray("mappings");
            var excluded = result.putArray("excluded");
            String selectedServer = null;
            for (var operation : catalog.operations()) {
                var server = operation.serverOptions().size() == 1 ? operation.serverOptions().getFirst() : null;
                var anonymous = anonymousAlternative(operation);
                var reason = ineligible(operation, server, anonymous);
                if (reason == null && selectedServer != null && !selectedServer.equals(server)) reason = "Different HTTPS destination";
                if (reason == null && mappings.size() >= MAX_OPERATIONS) reason = "Quick conversion limit reached";
                if (reason != null) {
                    excluded.addObject().put("operation", operation.operationId()).put("reason", reason);
                    continue;
                }
                var prefix = URI.create(server).getRawPath().replaceFirst("/$", "");
                var path = prefix + operation.pathTemplate();
                if (!ReviewedResourceScope.reviewablePath(path)) {
                    excluded.addObject().put("operation", operation.operationId()).put("reason", "Resource path requires review");
                    continue;
                }
                var selection = JSON.createObjectNode().put("operation", operation.operationId()).put("serverUrl", server)
                        .put("resourcePath", path).put("confirmedNoAuthentication", true).put("liveAllowed", false);
                if (anonymous >= 0) selection.put("securityAlternative", anonymous);
                selection.putArray("protocols").add(protocol);
                selection.putArray("peers");
                selection.putObject("argumentProfile");
                var outputs = selection.putArray("outputPointers");
                projectedFields(operation).forEach(outputs::add);
                try {
                    workspace.approve(selection);
                } catch (IllegalArgumentException | IOException invalid) {
                    excluded.addObject().put("operation", operation.operationId()).put("reason", "Operation requires explicit review");
                    continue;
                }
                selectedServer = server;
                mappings.addObject().put("operation", operation.operationId()).put("method", operation.method()).put("path", path);
            }
            if (selectedServer != null) {
                var plan = JSON.writeValueAsBytes(workspace.configuration());
                if (plan.length > MAX_PLAN_BYTES) throw new IllegalArgumentException("The generated review is too large for quick conversion.");
                result.put("server", selectedServer).put("plan", Base64.getEncoder().encodeToString(plan));
            }
            return result;
        }
    }

    private static String ineligible(Operation operation, String server, int anonymous) {
        if (!Set.of("GET", "HEAD").contains(operation.method())) return "Write operation";
        if (operation.status() == Status.UNSUPPORTED) return "Unsupported OpenAPI mapping";
        if (anonymous == CREDENTIALS_REQUIRED) return "Credentials required";
        if (server == null) return "Choose one explicit HTTPS destination in Studio Pro";
        if (operation.requestBody() != null || operation.parameters().stream().anyMatch(parameter ->
                parameter.required() || "path".equals(parameter.location()))) return "Request inputs require review";
        return null;
    }

    private static int anonymousAlternative(Operation operation) {
        var security = operation.security();
        if (security == null) return CREDENTIALS_REQUIRED;
        if (security.alternatives().isEmpty()) {
            return security.schemes().isEmpty() ? NO_SECURITY_ALTERNATIVE : CREDENTIALS_REQUIRED;
        }
        for (int index = 0; index < security.alternatives().size(); index++) {
            if (security.alternatives().get(index).isEmpty()) return index;
        }
        return CREDENTIALS_REQUIRED;
    }

    static boolean allowsAnonymous(Operation operation) {
        return anonymousAlternative(operation) != CREDENTIALS_REQUIRED;
    }

    private static java.util.List<String> projectedFields(Operation operation) throws IOException {
        return projectedFields(operation.responses());
    }

    static java.util.List<String> projectedFields(java.util.List<io.api2agent.core.OperationCatalog.Response> responses)
            throws IOException {
        var scalars = new TreeSet<String>();
        var objects = new TreeSet<String>();
        var excluded = new TreeSet<String>();
        for (var response : responses) {
            if (response.schema() != null) {
                collectFields(JSON.readTree(response.schema().json()), "", scalars, objects, excluded);
            }
        }
        return scalars.stream().filter(pointer -> !objects.contains(pointer) && excluded.stream().noneMatch(blocked ->
                pointer.equals(blocked) || pointer.startsWith(blocked + "/") || blocked.startsWith(pointer + "/")))
                .limit(32).toList();
    }

    static boolean credentialName(String name) {
        var words = name.replaceAll("([a-z0-9])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT);
        return CREDENTIAL_NAME.matcher(words).find();
    }

    private static void collectFields(JsonNode node, String pointer, Set<String> scalars, Set<String> objects, Set<String> excluded) {
        if (node.path("writeOnly").asBoolean() || "password".equals(node.path("format").textValue())) {
            excluded.add(pointer);
        } else if (node.path("items").isObject()) {
            collectFields(node.path("items"), pointer, scalars, objects, excluded);
        } else if (node.path("properties").isObject()) {
            objects.add(pointer);
            node.path("properties").properties().forEach(field -> {
                var name = field.getKey();
                var property = pointer + "/" + name.replace("~", "~0").replace("/", "~1");
                if (credentialName(name) || property.length() > 2048) excluded.add(property);
                else collectFields(field.getValue(), property, scalars, objects, excluded);
            });
        } else if (node.path("type").isTextual() && SCALARS.contains(node.path("type").textValue())) {
            scalars.add(pointer);
        }
    }
}
