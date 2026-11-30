package io.api2agent.studio;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

final class StudioJson {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    static final Set<String> PROTOCOLS = Set.of("MCP", "A2A");
    static final Set<String> MODES = Set.of("MOCK", "LIVE");

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(40).maxStringLength(65_536).maxNumberLength(128).build());
    }

    private StudioJson() {}

    static ObjectNode request(byte[] bytes) throws IOException {
        if (bytes.length == 0) {
            return JSON.createObjectNode();
        }
        var node = JSON.readTree(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        if (node instanceof ObjectNode object) {
            return object;
        }
        throw new IllegalArgumentException("Expected a JSON request object.");
    }

    static void fields(JsonNode node, String... names) {
        var allowed = Set.of(names);
        if (!node.isObject() || node.properties().stream().anyMatch(field -> !allowed.contains(field.getKey()))) {
            throw new IllegalArgumentException("Unexpected configuration field.");
        }
    }

    static String text(JsonNode object, String field) {
        var value = object.path(field);
        if (!value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalArgumentException("A text field is missing or invalid.");
        }
        return value.textValue();
    }

    static boolean flag(JsonNode object, String field) {
        var value = object.path(field);
        if (!value.isMissingNode() && !value.isBoolean()) {
            throw new IllegalArgumentException("Expected a boolean option.");
        }
        return value.asBoolean();
    }

    static ObjectNode object(JsonNode node, String field) {
        if (!(node.get(field) instanceof ObjectNode value)) {
            throw new IllegalArgumentException("Expected a configuration object.");
        }
        return value;
    }

    static List<String> strings(JsonNode object, String field, int maximum) {
        var values = object.path(field);
        if (!values.isArray() || values.size() > maximum) {
            throw new IllegalArgumentException("Expected a bounded list.");
        }
        return values.valueStream().map(value -> {
            if (!value.isTextual() || value.textValue().length() > 2048) {
                throw new IllegalArgumentException("Expected a bounded text value.");
            }
            return value.textValue();
        }).distinct().sorted().toList();
    }
}
