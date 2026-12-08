package io.api2agent.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.core.OperationCatalog.Security;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import static io.api2agent.openapi.OpenApiFields.*;

final class CatalogSecurity {
    private final JsonNode schemes;

    private final boolean acceptSupportedAlternatives;

    CatalogSecurity(JsonNode schemes, boolean acceptSupportedAlternatives) {
        this.schemes = schemes;
        this.acceptSupportedAlternatives = acceptSupportedAlternatives;
    }

    Security read(JsonNode security) throws InvalidOpenApiException {
        if (security.isMissingNode()) {
            return new Security(false, List.of(), Map.of());
        }
        require(security.isArray(), "Expected security alternatives as an array.");
        var alternatives = new ArrayList<Map<String, List<String>>>();
        var definitions = new TreeMap<String, SecurityScheme>();
        InvalidOpenApiException rejected = null;
        for (var alternative : security) {
            object(alternative);
            var supported = new TreeMap<String, SecurityScheme>();
            try {
                var requirements = alternative(alternative, supported);
                alternatives.add(requirements);
                definitions.putAll(supported);
            } catch (InvalidOpenApiException invalid) {
                if (!acceptSupportedAlternatives) throw invalid;
                if (rejected == null) rejected = invalid;
            }
        }
        if (alternatives.isEmpty() && rejected != null) throw rejected;
        return new Security(true, alternatives, definitions);
    }

    private Map<String, List<String>> alternative(JsonNode alternative, Map<String, SecurityScheme> definitions)
            throws InvalidOpenApiException {
        var requirements = new TreeMap<String, List<String>>();
        for (var requirement : alternative.properties()) {
            String name = requirement.getKey();
            require(name.matches("[A-Za-z0-9_.-]{1,128}"), "Invalid security scheme identifier.");
            var scopes = CatalogSchemas.textSet(requirement.getValue());
            definitions.put(name, scheme(schemes.path(name), scopes));
            requirements.put(name, List.copyOf(scopes));
        }
        return requirements;
    }

    private SecurityScheme scheme(JsonNode definition, Set<String> scopes) throws InvalidOpenApiException {
        String type = string(definition, "type");
        require(type.equals("oauth2") || scopes.isEmpty(), "Unsupported non-OAuth security scopes.");
        return switch (type) {
            case "apiKey" -> apiKey(definition);
            case "http" -> http(definition);
            case "oauth2" -> oauth(definition, scopes);
            default -> throw new InvalidOpenApiException("Unsupported security scheme.");
        };
    }

    private SecurityScheme apiKey(JsonNode definition) throws InvalidOpenApiException {
        fields(definition, "type", "description", "in", "name");
        String location = string(definition, "in");
        String name = string(definition, "name");
        require(Set.of("header", "query", "cookie").contains(location) && name.matches("[A-Za-z0-9_.-]{1,128}"),
                "Unsupported API key placement.");
        require(!location.equals("header") || !CatalogNormalizer.protectedHeader(name),
                "API key uses a reserved header.");
        return new SecurityScheme("apiKey", location, name, null);
    }

    private SecurityScheme http(JsonNode definition) throws InvalidOpenApiException {
        fields(definition, "type", "description", "scheme", "bearerFormat");
        String scheme = string(definition, "scheme").toLowerCase(Locale.ROOT);
        require(Set.of("basic", "bearer").contains(scheme), "Unsupported HTTP security scheme.");
        return new SecurityScheme(scheme, null, null, null);
    }

    private SecurityScheme oauth(JsonNode definition, Set<String> requiredScopes) throws InvalidOpenApiException {
        fields(definition, "type", "description", "flows");
        var flows = definition.path("flows");
        if (acceptSupportedAlternatives && flows.isObject() && flows.size() == 1 && flows.has("implicit")) {
            var flow = flows.path("implicit");
            fields(flow, "authorizationUrl", "refreshUrl", "scopes");
            CatalogExporter.httpsUrl(string(flow, "authorizationUrl"));
            if (flow.has("refreshUrl")) CatalogExporter.httpsUrl(string(flow, "refreshUrl"));
            validateScopes(flow.path("scopes"), requiredScopes);
            return new SecurityScheme("oauthBearer", null, null, null);
        }
        if (acceptSupportedAlternatives) {
            require(flows.isObject() && flows.size() == 1 && flows.has("clientCredentials"),
                    "This OAuth 2.0 flow requires a separate integration.");
        }
        fields(flows, "clientCredentials");
        var flow = flows.path("clientCredentials");
        fields(flow, "tokenUrl", "scopes");
        validateScopes(flow.path("scopes"), requiredScopes);
        return new SecurityScheme("clientCredentials", null, null,
                CatalogExporter.httpsUrl(string(flow, "tokenUrl")));
    }

    private static void validateScopes(JsonNode scopes, Set<String> requiredScopes) throws InvalidOpenApiException {
        object(scopes);
        for (var entry : scopes.properties()) {
            require(entry.getValue().isTextual(), "Invalid OAuth scope description.");
        }
        require(scopes.properties().stream().map(Map.Entry::getKey).toList().containsAll(requiredScopes),
                "Unknown OAuth scope.");
    }
}
