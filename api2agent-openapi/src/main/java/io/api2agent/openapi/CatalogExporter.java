package io.api2agent.openapi;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.Status;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import static io.api2agent.openapi.OpenApiFields.*;

final class CatalogExporter {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    JsonNode export(CatalogReview review, JsonNode configuration) throws InvalidOpenApiException, JsonProcessingException {
        fields(configuration, "version", "metadataReviewed", "allowPartial", "operations");
        var version = configuration.path("version");
        require(version.isIntegralNumber() && version.canConvertToInt() && version.intValue() == 1,
                "Unsupported export configuration version.");
        require(flag(configuration, "metadataReviewed", false), "Export requires metadata review.");
        boolean allowPartial = flag(configuration, "allowPartial", false);
        var selected = configuration.path("operations");
        object(selected);
        require(!selected.isEmpty(), "Select at least one operation for export.");
        var operations = new TreeMap<String, Operation>();
        review.operations().forEach(operation -> operations.put(operation.operationId(), operation));
        var artifact = JSON.createObjectNode();
        artifact.put("modelVersion", review.catalog().modelVersion());
        artifact.put("openApiVersion", review.catalog().openApiVersion());
        artifact.put("deploymentPolicy", "REVIEW_REQUIRED");
        var approved = artifact.putArray("operations");
        var targets = new TreeMap<String, JsonNode>();
        selected.properties().forEach(field -> targets.put(field.getKey(), field.getValue()));
        for (var entry : targets.entrySet()) {
            var operation = operations.get(entry.getKey());
            require(operation != null && operation.status() != Status.UNSUPPORTED,
                    "Export selection includes an unknown or unsupported operation.");
            approved.add(exportOperation(operation, entry.getValue()));
        }
        require(allowPartial || approved.size() == operations.size(), "Partial export requires explicit confirmation.");
        return artifact;
    }

    private ObjectNode exportOperation(Operation operation, JsonNode config)
            throws InvalidOpenApiException, JsonProcessingException {
        fields(config, "serverUrl", "securityAlternative", "confirmedNoAuthentication");
        String server = httpsUrl(string(config, "serverUrl"));
        require(operation.serverOptions().isEmpty() || operation.serverOptions().contains(server),
                "Selected server must match an advertised HTTPS server.");
        var choice = securityChoice(operation, config);
        ObjectNode value = JSON.valueToTree(operation);
        value.remove(List.of("summary", "description", "status", "diagnostics", "serverOptions", "security"));
        value.put("serverUrl", server);
        var authentication = value.putObject("authentication");
        var selected = authentication.putObject("schemes");
        var requiredScopes = authentication.putObject("scopes");
        for (var requirement : choice.entrySet()) {
            selected.set(requirement.getKey(), JSON.valueToTree(operation.security().schemes().get(requirement.getKey())));
            requiredScopes.set(requirement.getKey(), JSON.valueToTree(requirement.getValue()));
        }
        authentication.put("noAuthentication", choice.isEmpty());
        authentication.put("sourceSecurityDeclared", operation.security().declared());
        for (var parameter : value.path("parameters")) {
            removeDefault((ObjectNode) parameter.path("schema"));
        }
        if (value.path("requestBody").isObject()) {
            removeDefault((ObjectNode) value.path("requestBody").path("schema"));
        }
        for (var response : value.path("responses")) {
            ((ObjectNode) response).remove("description");
            if (response.path("schema").isObject()) {
                removeDefault((ObjectNode) response.path("schema"));
            }
        }
        return value;
    }

    private static Map<String, List<String>> securityChoice(Operation operation, JsonNode config)
            throws InvalidOpenApiException {
        boolean noAuth = flag(config, "confirmedNoAuthentication", false);
        var alternatives = operation.security().alternatives();
        if (alternatives.isEmpty()) {
            require(!config.has("securityAlternative") && noAuth, "Explicitly confirm the no-authentication decision.");
            return Map.of();
        }
        var index = config.path("securityAlternative");
        require(index.isIntegralNumber() && index.canConvertToInt() && index.intValue() >= 0
                && index.intValue() < alternatives.size(), "Select a documented authentication alternative.");
        var selected = alternatives.get(index.intValue());
        require(noAuth == selected.isEmpty(), "Confirm no authentication only for a no-authentication alternative.");
        return selected;
    }

    private static void removeDefault(ObjectNode schema) throws JsonProcessingException {
        var data = (ObjectNode) JSON.readTree(schema.path("json").textValue());
        stripDefaults(data);
        schema.put("json", canonical(data).toString());
    }

    private static void stripDefaults(ObjectNode schema) {
        schema.remove("default");
        schema.path("properties").forEach(property -> stripDefaults((ObjectNode) property));
        if (schema.path("items") instanceof ObjectNode items) {
            stripDefaults(items);
        }
        if (schema.path("additionalProperties") instanceof ObjectNode additional) {
            stripDefaults(additional);
        }
    }

    static String httpsUrl(String value) throws InvalidOpenApiException {
        return serverUrl(value, "https", "HTTPS");
    }

    static String httpUrl(String value) throws InvalidOpenApiException {
        return serverUrl(value, "http", "HTTP");
    }

    private static String serverUrl(String value, String scheme, String label) throws InvalidOpenApiException {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException invalid) {
            throw new InvalidOpenApiException("Expected a concrete " + label + " URL.");
        }
        String path = uri.getRawPath();
        require(value.length() <= 2048 && scheme.equals(uri.getScheme()) && uri.getHost() != null
                && uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                && (uri.getPort() == -1 || uri.getPort() >= 1 && uri.getPort() <= 65535)
                && serverPath(path),
                "Expected a concrete " + label + " URL without credentials, query or fragment.");
        require(uri.getRawAuthority().equals(uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort())),
                "Unsupported server authority syntax.");
        return uri.toASCIIString();
    }

    static boolean serverPath(String path) {
        return path != null && path.matches("(?:/[A-Za-z0-9_-][A-Za-z0-9._~-]*)*/?");
    }
}
