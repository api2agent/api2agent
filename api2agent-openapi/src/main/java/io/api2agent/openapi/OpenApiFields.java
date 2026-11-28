package io.api2agent.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.Set;
import java.util.TreeMap;

final class OpenApiFields {
    private OpenApiFields() {}

    static void require(boolean condition, String message) throws InvalidOpenApiException {
        if (!condition) {
            throw new InvalidOpenApiException(message);
        }
    }

    static void object(JsonNode value) throws InvalidOpenApiException {
        require(value != null && value.isObject(), "Expected an object.");
    }

    static void fields(JsonNode value, String... allowed) throws InvalidOpenApiException {
        object(value);
        var names = Set.of(allowed);
        for (var field : value.properties()) {
            require(names.contains(field.getKey()), "The object contains an unsupported field.");
        }
    }

    static String string(JsonNode value, String key) throws InvalidOpenApiException {
        var field = value.path(key);
        require(field.isTextual() && !field.textValue().isBlank(), "Expected a nonempty string for " + key + ".");
        return field.textValue();
    }

    static String optionalString(JsonNode value, String key) throws InvalidOpenApiException {
        if (!value.has(key)) {
            return null;
        }
        var field = value.get(key);
        require(field.isTextual(), "Expected a string for " + key + ".");
        return field.textValue();
    }

    static boolean flag(JsonNode value, String name, boolean fallback) throws InvalidOpenApiException {
        if (!value.has(name)) {
            return fallback;
        }
        var flag = value.get(name);
        require(flag.isBoolean(), "Expected a boolean for " + name + ".");
        return flag.booleanValue();
    }

    static JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            var sorted = new TreeMap<String, JsonNode>();
            value.properties().forEach(field -> sorted.put(field.getKey(), canonical(field.getValue())));
            return JsonNodeFactory.instance.objectNode().setAll(sorted);
        }
        if (value.isArray()) {
            var array = JsonNodeFactory.instance.arrayNode();
            value.forEach(item -> array.add(canonical(item)));
            return array;
        }
        return value;
    }
}
