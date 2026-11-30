package io.api2agent.rest;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import java.util.stream.Collectors;

final class Projection {
    private final JsonNode source;
    private final Set<JsonPointer> pointers;
    private final boolean opaque;

    static Projection create(JsonNode source, Set<String> pointers) {
        return new Projection(source, pointers.stream().map(Projection::pointer).collect(Collectors.toUnmodifiableSet()));
    }

    private Projection(JsonNode source, Set<JsonPointer> pointers) {
        this.source = source;
        this.pointers = pointers;
        opaque = opaque(source);
    }

    private static boolean opaque(JsonNode source) {
        while (source.has("items")) {
            source = source.path("items");
        }
        return source.isObject() && source.isEmpty();
    }

    private static JsonPointer pointer(String value) {
        if (value.matches(".*~(?![01]).*")) {
            throw new IllegalArgumentException("Invalid output pointer.");
        }
        return JsonPointer.compile(value);
    }

    JsonNode project(JsonNode value) {
        if (opaque) {
            return null;
        }
        if (!visible()) {
            return ReviewedOperation.JSON.nullNode();
        }
        if (value.isObject()) {
            var result = ReviewedOperation.JSON.createObjectNode();
            for (var field : source.path("properties").properties()) {
                var child = child(field.getKey(), field.getValue());
                if (child.visible() && value.has(field.getKey())) {
                    result.set(field.getKey(), child.project(value.get(field.getKey())));
                }
            }
            return result;
        }
        if (value.isArray()) {
            var result = ReviewedOperation.JSON.createArrayNode();
            var child = new Projection(source.path("items"), pointers);
            value.forEach(item -> result.add(child.project(item)));
            return result;
        }
        return whole() ? value : ReviewedOperation.JSON.nullNode();
    }

    JsonNode schema() {
        if (opaque) {
            return null;
        }
        if (!visible()) {
            return ReviewedOperation.JSON.createObjectNode().put("type", "null");
        }
        var result = ((ObjectNode) source).deepCopy();
        result.remove(Set.of("readOnly", "writeOnly"));
        if (objectType(source.path("type"))) {
            var fields = result.putObject("properties");
            source.path("properties").properties().forEach(field -> {
                var child = child(field.getKey(), field.getValue());
                if (child.visible()) {
                    fields.set(field.getKey(), child.schema());
                }
            });
            var required = result.putArray("required");
            source.path("required").forEach(value -> {
                if (fields.has(value.textValue())) {
                    required.add(value);
                }
            });
            result.put("additionalProperties", false);
            result.remove(Set.of("minProperties", "maxProperties", "enum", "const"));
        }
        if (source.has("items")) {
            result.set("items", new Projection(source.path("items"), pointers).schema());
            result.remove(Set.of("uniqueItems", "enum", "const"));
        }
        return result;
    }

    private static boolean objectType(JsonNode types) {
        return "object".equals(types.textValue())
                || types.isArray() && "object".equals(types.path(0).textValue());
    }

    private boolean whole() {
        return pointers.stream().anyMatch(JsonPointer::matches);
    }

    private boolean visible() {
        return !opaque && !pointers.isEmpty() && source.isObject() && !source.path("writeOnly").asBoolean()
                && (whole() || source.has("items") || objectType(source.path("type")));
    }

    private Projection child(String name, JsonNode schema) {
        var matching = pointers.stream().filter(pointer -> pointer.matches() || pointer.matchesProperty(name))
                .map(pointer -> pointer.matches() ? pointer : pointer.tail()).collect(Collectors.toUnmodifiableSet());
        return new Projection(schema, matching);
    }
}
