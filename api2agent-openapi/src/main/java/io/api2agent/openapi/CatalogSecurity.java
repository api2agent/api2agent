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

    CatalogSecurity(JsonNode schemes) {
        this.schemes = schemes;
    }

    Security read(JsonNode security) throws InvalidOpenApiException {
        if (security.isMissingNode()) {
            return new Security(false, List.of(), Map.of());
        }
        require(security.isArray(), "Expected security alternatives as an array.");
        var alternatives = new ArrayList<Map<String, List<String>>>();
        var definitions = new TreeMap<String, SecurityScheme>();
        for (var alternative : security) {
            object(alternative);
            var requirements = new TreeMap<String, List<String>>();
            for (var requirement : alternative.properties()) {
                String name = requirement.getKey();
                require(name.matches("[A-Za-z0-9._-]{1,128}"), "Invalid security scheme identifier.");
                var definition = schemes.path(name);
                var scopes = CatalogSchemas.textSet(requirement.getValue());
                var scheme = scheme(definition, scopes);
                definitions.put(name, scheme);
                requirements.put(name, List.copyOf(scopes));
            }
            alternatives.add(requirements);
        }
        return new Security(true, alternatives, definitions);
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
        fields(flows, "clientCredentials");
        var flow = flows.path("clientCredentials");
        fields(flow, "tokenUrl", "scopes");
        var scopes = flow.path("scopes");
        object(scopes);
        for (var entry : scopes.properties()) {
            require(entry.getValue().isTextual(), "Invalid OAuth scope description.");
        }
        require(scopes.properties().stream().map(Map.Entry::getKey).toList().containsAll(requiredScopes),
                "Unknown OAuth scope.");
        return new SecurityScheme("clientCredentials", null, null,
                CatalogExporter.httpsUrl(string(flow, "tokenUrl")));
    }
}
