package io.api2agent.transport;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.networknt.schema.InputFormat;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.dialect.Dialects;
import io.api2agent.rest.RestExecutor;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

public final class ReadSchemas {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDialect(Dialects.getDraft202012(), builder ->
            builder.schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));

    private ReadSchemas() {}

    public static Schema compile(ObjectNode document) {
        var schema = SCHEMAS.getSchema(document.toString(), InputFormat.JSON);
        schema.initializeValidators();
        return schema;
    }

    public static boolean accepts(Schema schema, JsonNode value) {
        return Boolean.TRUE.equals(schema.validate(value.toString(), InputFormat.JSON, OutputFormat.BOOLEAN));
    }

    public static ObjectNode input(RestExecutor.ToolOperation operation) throws IOException {
        var root = closedObject();
        var parameters = closedObject();
        var groups = new TreeMap<String, ObjectNode>();
        for (var parameter : operation.parameters().stream()
                .sorted(java.util.Comparator.comparing(io.api2agent.core.OperationCatalog.Parameter::name)).toList()) {
            String name = switch (parameter.location()) {
                case "path", "query" -> parameter.location();
                case "header" -> "headers";
                case "cookie" -> "cookies";
                default -> throw new IllegalArgumentException("Unsupported read parameter location.");
            };
            var group = groups.computeIfAbsent(name, ignored -> closedObject());
            var shape = convert(parameter.schema().dialect(), parameter.schema().json());
            property(group, parameter.name(), shape, parameter.required());
        }
        groups.forEach((name, group) -> property(parameters, name, group, group.has("required")));
        if (!groups.isEmpty()) {
            property(root, "parameters", parameters, parameters.has("required"));
        }
        var body = operation.requestBody();
        if ("POST".equals(operation.method()) && body != null) {
            var shape = convert(body.schema().dialect(), body.schema().json());
            forRequest(shape);
            property(root, "body", shape, body.required());
        }
        return root;
    }

    public static ObjectNode output(RestExecutor.ToolOperation operation) throws IOException {
        var root = JSON.createObjectNode().put("type", "object");
        var branches = root.putArray("oneOf");
        for (var response : operation.responses()) {
            var branch = closedObject();
            property(branch, "status", JSON.createObjectNode().put("const", response.status()), true);
            if (response.projectedSchema() != null) {
                property(branch, "body", convert(response.dialect(), response.projectedSchema()), true);
            }
            branches.add(branch);
        }
        return root;
    }

    private static ObjectNode closedObject() {
        var shape = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        shape.putObject("properties");
        return shape;
    }

    private static void property(ObjectNode object, String name, JsonNode value, boolean required) {
        ((ObjectNode) object.get("properties")).set(name, value);
        if (required) {
            object.withArray("required").add(name);
        }
    }

    private static ObjectNode convert(String dialect, String encoded) throws IOException {
        var shape = (ObjectNode) JSON.readTree(encoded);
        switch (dialect) {
            case "openapi-3.0" -> convert30(shape);
            case "https://spec.openapis.org/oas/3.1/dialect/base" -> { }
            default -> throw new IllegalArgumentException("Unsupported read schema dialect.");
        }
        return shape;
    }

    private static void convert30(ObjectNode shape) {
        var nullable = shape.remove("nullable");
        if (nullable != null && nullable.booleanValue()) {
            String type = shape.path("type").textValue();
            if (type == null) {
                throw new IllegalArgumentException("Nullable read schema requires an explicit type.");
            }
            shape.putArray("type").add(type).add("null");
        }
        for (String bound : List.of("Minimum", "Maximum")) {
            String keyword = "exclusive" + bound;
            var exclusive = shape.remove(keyword);
            if (exclusive != null && exclusive.booleanValue()) {
                var limit = shape.remove(bound.toLowerCase(java.util.Locale.ROOT));
                if (limit == null || !limit.isNumber()) {
                    throw new IllegalArgumentException("Exclusive read schema bound requires a number.");
                }
                shape.set(keyword, limit);
            }
        }
        for (String keyword : Set.of("items", "additionalProperties")) {
            if (shape.get(keyword) instanceof ObjectNode nested) {
                convert30(nested);
            }
        }
        shape.path("properties").forEach(property -> convert30((ObjectNode) property));
    }

    private static void forRequest(ObjectNode shape) {
        if (shape.path("properties") instanceof ObjectNode properties) {
            var readOnly = new HashSet<String>();
            for (var field : properties.properties()) {
                var child = (ObjectNode) field.getValue();
                if (child.path("readOnly").asBoolean()) {
                    readOnly.add(field.getKey());
                } else {
                    forRequest(child);
                }
            }
            readOnly.forEach(name -> properties.putObject(name).putObject("not"));
            if (!readOnly.isEmpty() && shape.has("required")) {
                var original = shape.get("required");
                var required = shape.putArray("required");
                original.forEach(name -> {
                    if (!readOnly.contains(name.textValue())) {
                        required.add(name);
                    }
                });
            }
        }
        for (String keyword : Set.of("items", "additionalProperties")) {
            if (shape.get(keyword) instanceof ObjectNode nested) {
                forRequest(nested);
            }
        }
    }
}
