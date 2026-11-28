package io.api2agent.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.core.OperationModel;
import io.api2agent.core.OperationModel.ObjectSchema;
import io.api2agent.core.OperationModel.Operation;
import io.api2agent.core.OperationModel.PathParameter;
import io.api2agent.core.OperationModel.Response;
import io.api2agent.core.OperationModel.ScalarSchema;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class OperationNormalizer {
    OperationModel normalize(JsonNode document) throws InvalidOpenApiException {
        fields(document, "openapi", "info", "paths");
        String revision = text(document, "openapi");
        require(Set.of("3.0.3", "3.1.0").contains(revision), "Unsupported OpenAPI revision.");
        var info = document.path("info");
        fields(info, "title", "version");
        text(info, "title");
        text(info, "version");
        var path = onlyEntry(document.path("paths"));
        String template = path.getKey();
        fields(path.getValue(), "get");
        var get = path.getValue().path("get");
        fields(get, "operationId", "parameters", "responses");
        var id = text(get, "operationId");
        var parameters = get.path("parameters");
        require(parameters.isArray() && parameters.size() == 1, "Expected one path parameter.");
        var parameter = pathParameter(parameters.get(0));
        require(template.length() <= 512 && template.matches("/(?:[a-zA-Z0-9_-]+/)*\\{[a-zA-Z_][a-zA-Z0-9_]*\\}")
                && template.endsWith("/{" + parameter.name() + "}"), "Unsupported or mismatched path template.");
        var operation = new Operation(id, "/paths/" + template.replace("/", "~1") + "/get", "GET",
                template, parameter, response(get.path("responses")));
        return new OperationModel(1, revision, operation);
    }

    private PathParameter pathParameter(JsonNode value) throws InvalidOpenApiException {
        fields(value, "name", "in", "required", "schema", "style", "explode");
        String name = text(value, "name");
        require(text(value, "in").equals("path") && value.path("required").isBoolean()
                && value.path("required").booleanValue(), "Expected a required path parameter.");
        require(!value.has("style") || text(value, "style").equals("simple"), "Unsupported path style.");
        require(!value.has("explode") || value.path("explode").isBoolean() && !value.path("explode").booleanValue(),
                "Unsupported explode value.");
        return new PathParameter(name, "path", "simple", false, true, scalar(value.path("schema")));
    }

    private Response response(JsonNode responses) throws InvalidOpenApiException {
        fields(responses, "200");
        var ok = responses.path("200");
        fields(ok, "description", "content");
        var content = ok.path("content");
        fields(content, "application/json");
        var media = content.path("application/json");
        fields(media, "schema");
        var schema = media.path("schema");
        fields(schema, "type", "properties", "required");
        require(text(schema, "type").equals("object"), "Expected an object response.");
        var definitions = schema.path("properties");
        require(definitions.isObject() && !definitions.isEmpty(), "Expected response properties.");
        var properties = new TreeMap<String, ScalarSchema>();
        for (var property : definitions.properties()) {
            properties.put(property.getKey(), scalar(property.getValue()));
        }
        var required = new TreeSet<String>();
        if (schema.has("required")) {
            var names = schema.path("required");
            require(names.isArray() && !names.isEmpty(), "Expected nonempty required property array.");
            for (var name : names) {
                require(name.isTextual() && properties.containsKey(name.textValue()) && required.add(name.textValue()),
                        "Invalid required property.");
            }
        }
        return new Response(200, "application/json", text(ok, "description"),
                new ObjectSchema("object", properties, new ArrayList<>(required)));
    }

    private ScalarSchema scalar(JsonNode schema) throws InvalidOpenApiException {
        fields(schema, "type");
        require(text(schema, "type").equals("string"), "Only inline string fields are supported.");
        return new ScalarSchema("string");
    }

    private static Map.Entry<String, JsonNode> onlyEntry(JsonNode object) throws InvalidOpenApiException {
        require(object.isObject() && object.size() == 1, "Expected exactly one path.");
        return object.properties().iterator().next();
    }

    private static String text(JsonNode node, String key) throws InvalidOpenApiException {
        var value = node.path(key);
        require(value.isTextual() && !value.textValue().isBlank(), "Expected a nonempty string for " + key + ".");
        return value.textValue();
    }

    private static void fields(JsonNode node, String... allowed) throws InvalidOpenApiException {
        require(node != null && node.isObject(), "Expected an object.");
        var names = Set.of(allowed);
        for (var field : node.properties()) {
            require(names.contains(field.getKey()), "Document includes an unsupported field or reference.");
        }
    }

    private static void require(boolean condition, String reason) throws InvalidOpenApiException {
        if (!condition) {
            throw new InvalidOpenApiException(reason);
        }
    }
}
