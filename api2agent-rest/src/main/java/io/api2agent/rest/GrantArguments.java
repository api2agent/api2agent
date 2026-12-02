package io.api2agent.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;

final class GrantArguments {
    private GrantArguments() {}

    static ObjectNode resolve(ReviewedOperation.Prepared prepared, String grantedPath, JsonNode profile, int limit,
                              boolean parametersOnly) {
        var operation = prepared.operation();
        var template = Arguments.absolutePath(operation, operation.pathTemplate()).split("/", -1);
        var segments = grantedPath.split("/", -1);
        if (template.length != segments.length || !(profile instanceof ObjectNode nonPath)) {
            return null;
        }
        var values = new HashMap<String, String>();
        for (int index = 0; index < template.length; index++) {
            var segment = template[index];
            if (segment.startsWith("{") && segment.endsWith("}")) {
                values.put(segment.substring(1, segment.length() - 1), segments[index]);
            } else if (!segment.equals(segments[index])) {
                return null;
            }
        }

        try {
            var envelope = ReviewedOperation.JSON.createObjectNode();
            var parameters = nonPath.deepCopy();
            if (!values.isEmpty()) {
                var path = parameters.putObject("path");
                for (var mapping : prepared.mappings()) {
                    var parameter = mapping.parameter();
                    if (parameter.location().equals("path")) {
                        var raw = values.remove(parameter.name());
                        if (raw == null) {
                            return null;
                        }
                        path.set(parameter.name(), parse(raw, mapping.shape().document()));
                    }
                }
            }
            if (!values.isEmpty()) {
                return null;
            }
            if (!parameters.isEmpty()) {
                envelope.set("parameters", parameters);
            }
            var snapshot = ReviewedOperation.JSON.readTree(ReviewedOperation.boundedJson(envelope, limit));
            var normalized = snapshot.path("parameters");
            boolean matches = nonPath.properties().stream().allMatch(group -> group.getValue().equals(normalized.get(group.getKey())))
                    && (parametersOnly ? Arguments.serializeGrant(prepared, snapshot, limit)
                            : Arguments.serialize(prepared, snapshot, limit)).path().equals(grantedPath);
            return matches ? envelope : null;
        } catch (Failure | IOException | IllegalArgumentException invalid) {
            return null;
        }
    }

    private static JsonNode parse(String raw, JsonNode shape) {
        String type = shape.path("type").textValue();
        if ("array".equals(type)) {
            var items = ReviewedOperation.JSON.createArrayNode();
            var itemType = shape.path("items").path("type").textValue();
            for (String item : raw.split(",", -1)) {
                items.add(scalar(item, itemType));
            }
            return items;
        }
        return scalar(raw, type);
    }

    private static JsonNode scalar(String raw, String type) {
        String value = URLDecoder.decode(raw, StandardCharsets.UTF_8);
        var nodes = ReviewedOperation.JSON.getNodeFactory();
        return switch (type) {
            case "string" -> nodes.textNode(value);
            case "integer" -> nodes.numberNode(new BigInteger(value));
            case "number" -> nodes.numberNode(new BigDecimal(value));
            case "boolean" -> nodes.booleanNode(Boolean.parseBoolean(value));
            default -> throw new IllegalArgumentException("Unsupported resource path parameter.");
        };
    }
}
