package io.api2agent.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.InputFormat;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.dialect.Dialects;
import io.api2agent.core.OperationCatalog.Schema;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Set;

final class Shapes {
    private static final Set<String> KEYWORDS = Set.of("type", "properties", "additionalProperties", "required",
            "items", "enum", "const", "format", "nullable", "readOnly", "writeOnly", "minimum", "maximum", "exclusiveMinimum",
            "exclusiveMaximum", "minLength", "maxLength", "minItems", "maxItems", "minProperties",
            "maxProperties", "uniqueItems");
    private static final SchemaRegistryConfig VALIDATION = SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build();
    private final ObjectNode document;
    private final com.networknt.schema.Schema validator;

    Shapes(Schema input, boolean response) throws IOException {
        var dialect = switch (input.dialect()) {
            case "openapi-3.0" -> Dialects.getOpenApi30();
            case "https://spec.openapis.org/oas/3.1/dialect/base" -> Dialects.getOpenApi31();
            default -> throw new IllegalArgumentException("Unsupported schema dialect.");
        };
        var node = ReviewedOperation.JSON.readTree(input.json());
        if (!(node instanceof ObjectNode object)) {
            throw new IllegalArgumentException("Unsupported schema.");
        }
        document = object;
        var directional = document.deepCopy();
        prepare(directional, response, "openapi-3.0".equals(input.dialect()));
        validator = SchemaRegistry.withDialect(dialect, builder -> builder.schemaRegistryConfig(VALIDATION))
                .getSchema(directional.toString(), InputFormat.JSON);
        validator.initializeValidators();
    }

    ObjectNode document() {
        return document;
    }

    boolean accepts(JsonNode value) {
        return Boolean.TRUE.equals(validator.validate(value.toString(), InputFormat.JSON, OutputFormat.BOOLEAN));
    }

    private static void prepare(ObjectNode schema, boolean response, boolean openApi30) {
        for (var property : schema.properties()) {
            if (!KEYWORDS.contains(property.getKey())) {
                throw new IllegalArgumentException("Unsupported schema keyword.");
            }
        }
        var type = schema.path("type");
        if (type.isMissingNode() && (openApi30 || !schema.isEmpty())) {
            throw new IllegalArgumentException("The schema must declare an explicit type.");
        }
        boolean array = "array".equals(type.textValue()) || type.isArray() && "array".equals(type.path(0).textValue());
        if (array ? !schema.path("items").isObject() : schema.has("items")) {
            throw new IllegalArgumentException("Unsupported array items schema.");
        }
        if (schema.has("const") && openApi30) {
            throw new IllegalArgumentException("The const keyword requires OpenAPI 3.1.");
        }
        if (schema.has("format")) {
            boolean nullableString = !openApi30 && type.isArray() && type.size() == 2
                    && "string".equals(type.path(0).textValue()) && "null".equals(type.path(1).textValue());
            if (!Schema.STRING_FORMATS.contains(schema.path("format").asText(""))
                    || !("string".equals(type.textValue()) || nullableString)) {
                throw new IllegalArgumentException("Unsupported string format.");
            }
        }
        if (schema.path("properties") instanceof ObjectNode properties) {
            var ignored = new ArrayList<String>();
            for (var field : properties.properties()) {
                if (!(field.getValue() instanceof ObjectNode child)) {
                    throw new IllegalArgumentException("Unsupported property schema.");
                }
                prepare(child, response, openApi30);
                if (child.path(response ? "writeOnly" : "readOnly").asBoolean()) {
                    ignored.add(field.getKey());
                }
            }
            if (schema.has("required")) {
                var original = schema.get("required");
                var required = schema.putArray("required");
                original.forEach(field -> {
                    if (!ignored.contains(field.textValue())) {
                        required.add(field);
                    }
                });
            }
            if (!response) {
                ignored.forEach(name -> properties.putObject(name).putObject("not"));
            }
        }
        for (String keyword : Set.of("items", "additionalProperties")) {
            if (schema.path(keyword) instanceof ObjectNode child) {
                prepare(child, response, openApi30);
            }
        }
    }
}
