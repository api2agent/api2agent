package io.api2agent.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.HashSet;
import io.api2agent.core.OperationCatalog.Schema;
import java.util.Set;
import java.util.TreeSet;
import static io.api2agent.openapi.OpenApiFields.*;

final class CatalogSchemas {
    private static final Set<String> TYPES = Set.of("object", "array", "string", "integer", "number", "boolean", "null");
    private static final Set<String> SCALARS = Set.of("string", "integer", "number", "boolean");
    private final boolean openApi30;
    private final String dialect;
    private final CatalogNormalizer.Mode mode;

    CatalogSchemas(String revision, CatalogNormalizer.Mode mode) {
        openApi30 = revision.startsWith("3.0.");
        dialect = openApi30 ? "openapi-3.0" : "https://spec.openapis.org/oas/3.1/dialect/base";
        this.mode = mode;
    }

    Schema read(JsonNode schema) throws InvalidOpenApiException {
        return new Schema(dialect, canonical(normalize(schema)).toString());
    }

    static boolean serializable(JsonNode schema, boolean allowArray) {
        String type = schema.path("type").asText("");
        if (schema.path("nullable").asBoolean()) {
            return false;
        }
        if (SCALARS.contains(type)) {
            return true;
        }
        return allowArray && type.equals("array") && serializable(schema.path("items"), false);
    }

    private JsonNode normalize(JsonNode schema) throws InvalidOpenApiException {
        if ((mode == CatalogNormalizer.Mode.QUICK_EXAMPLES || mode == CatalogNormalizer.Mode.STUDIO_IMPORT) && schema.has("xml")) {
            object(schema.get("xml"));
            var json = (ObjectNode) schema.deepCopy();
            json.remove("xml");
            schema = json;
        }
        fields(schema, "type", "properties", "required", "additionalProperties", "items", "enum", "default", "format", "const",
                "nullable", "readOnly", "writeOnly", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum",
                "minLength", "maxLength", "minItems", "maxItems", "minProperties", "maxProperties", "uniqueItems",
                "title", "description", "example", "examples", "deprecated");
        var result = JsonNodeFactory.instance.objectNode();
        if (!openApi30 && schema.isEmpty()) {
            return result;
        }
        var typeNode = schema.path("type");
        require(!typeNode.isMissingNode(), "The schema must declare an explicit type.");
        String type = typeNode.asText("");
        if (!openApi30 && typeNode.isArray() && typeNode.size() == 2) {
            var types = textSet(typeNode);
            require(types.contains("null") && types.size() == 2, "Unsupported schema type union.");
            type = types.stream().filter(value -> !value.equals("null")).findFirst().orElseThrow();
            result.putArray("type").add(type).add("null");
        } else {
            result.put("type", type);
        }
        require(TYPES.contains(type) && (!openApi30 || !type.equals("null")), "Unsupported schema type.");
        if (schema.has("format")) {
            var format = string(schema, "format");
            require(type.equals("string") && Schema.STRING_FORMATS.contains(format)
                    || mode != CatalogNormalizer.Mode.STUDIO && type.equals("integer") && Set.of("int32", "int64").contains(format),
                    "Only uri, date, and date-time formats on strings are supported.");
            result.put("format", format);
        }
        if (schema.has("const")) {
            require(!openApi30, "The const keyword requires OpenAPI 3.1.");
            result.set("const", schema.get("const"));
        }
        copyFlags(schema, result);
        if (type.equals("object")) {
            readObject(schema, result);
        } else {
            require(!schema.has("properties") && !schema.has("required") && !schema.has("additionalProperties"),
                    "Object keywords require the object type.");
        }
        if (type.equals("array")) {
            var items = schema.path("items");
            require(!openApi30 || !items.isMissingNode(), "The array schema must declare items.");
            result.set("items", items.isMissingNode() ? JsonNodeFactory.instance.objectNode() : normalize(items));
        } else {
            require(!schema.has("items"), "Items requires the array type.");
        }
        readConstraints(schema, result, type);
        if (schema.has("enum")) {
            var values = schema.path("enum");
            require(values.isArray() && !values.isEmpty(), "Expected a nonempty enum array.");
            var unique = new HashSet<JsonNode>();
            for (var value : values) {
                require(unique.add(value), "Duplicate enum value.");
            }
            result.set("enum", values);
        }
        if (schema.has("default")) {
            result.set("default", schema.get("default"));
        }
        return result;
    }

    private void copyFlags(JsonNode schema, ObjectNode result)
            throws InvalidOpenApiException {
        for (var flag : Set.of("nullable", "readOnly", "writeOnly", "uniqueItems")) {
            if (schema.has(flag)) {
                require(!flag.equals("nullable") || openApi30, "Nullable is an OpenAPI 3.0 keyword.");
                result.put(flag, flag(schema, flag, false));
            }
        }
        require(!(result.path("readOnly").asBoolean() && result.path("writeOnly").asBoolean()),
                "Schema cannot be both read-only and write-only.");
    }

    private void readObject(JsonNode schema, ObjectNode result)
            throws InvalidOpenApiException {
        if (schema.has("properties")) {
            var properties = schema.get("properties");
            object(properties);
            var target = result.putObject("properties");
            for (var field : properties.properties()) {
                target.set(field.getKey(), normalize(field.getValue()));
            }
        }
        if (schema.has("required")) {
            var names = textSet(schema.get("required"));
            require(!openApi30 || !names.isEmpty(), "Expected a nonempty required property list.");
            var required = result.putArray("required");
            names.forEach(required::add);
        }
        if (schema.has("additionalProperties")) {
            var additional = schema.get("additionalProperties");
            result.set("additionalProperties", additional.isBoolean() ? additional : normalize(additional));
        }
    }

    private void readConstraints(JsonNode schema, ObjectNode result, String type)
            throws InvalidOpenApiException {
        for (var key : Set.of("minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum")) {
            if (schema.has(key)) {
                var value = schema.get(key);
                boolean exclusive = key.startsWith("exclusive");
                require(Set.of("number", "integer").contains(type)
                        && (openApi30 && exclusive ? value.isBoolean() : value.isNumber()),
                        "Invalid numeric constraint.");
                if (openApi30 && exclusive && value.booleanValue()) {
                    String bound = key.equals("exclusiveMinimum") ? "minimum" : "maximum";
                    require(schema.has(bound), "Exclusive bound requires a numeric boundary.");
                }
                result.set(key, value);
            }
        }
        for (var key : Set.of("minLength", "maxLength", "minItems", "maxItems", "minProperties", "maxProperties")) {
            if (schema.has(key)) {
                String applicableType = key.endsWith("Length") ? "string" : key.endsWith("Items") ? "array" : "object";
                var value = schema.get(key);
                require(type.equals(applicableType) && value.isIntegralNumber() && value.canConvertToInt()
                        && value.intValue() >= 0, "Invalid size constraint.");
                result.set(key, value);
            }
        }
        require(!schema.has("uniqueItems") || type.equals("array"), "Unique items requires the array type.");
    }

    static TreeSet<String> textSet(JsonNode list) throws InvalidOpenApiException {
        require(list.isArray(), "Expected an array of strings.");
        var result = new TreeSet<String>();
        for (var item : list) {
            require(item.isTextual() && result.add(item.textValue()), "Expected unique string values.");
        }
        return result;
    }
}
