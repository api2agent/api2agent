package io.api2agent.cli;

import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static io.api2agent.studio.StudioDeployment.Problem.IMAGE_DIGEST_REQUIRED;

final class PackageJson {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();
    private static final int MAX_DOCUMENT = 2 * 1024 * 1024;
    private static final Pattern DIGEST = Pattern.compile("[a-f0-9]{64}");
    private static final Pattern IMAGE = Pattern.compile("[a-z0-9][a-z0-9.-]*(?::[0-9]{1,5})?/[a-z0-9]+(?:[._/-][a-z0-9]+)*(?::[a-zA-Z0-9][a-zA-Z0-9._-]{0,127})?@sha256:[a-f0-9]{64}");

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(64).maxStringLength(262_144).maxNumberLength(128).build());
    }

    private PackageJson() {}

    static byte[] readFile(Path path) throws IOException {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected a regular input file.");
        }
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            var bytes = input.readNBytes(MAX_DOCUMENT + 1);
            if (bytes.length == 0 || bytes.length > MAX_DOCUMENT) {
                throw new IOException("File exceeds the supported size.");
            }
            return bytes;
        }
    }

    static ObjectNode object(byte[] value) throws IOException {
        return object(JSON.readTree(value));
    }

    static ObjectNode object(JsonNode value) {
        if (!(value instanceof ObjectNode result)) {
            throw invalid();
        }
        return result;
    }

    static void fields(JsonNode value, String... names) {
        var allowed = Set.of(names);
        if (!value.isObject() || value.properties().stream().anyMatch(field -> !allowed.contains(field.getKey()))) {
            throw invalid();
        }
    }

    static void version(JsonNode root, String field, int supported) {
        var value = root.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() != supported) {
            throw new CliProblem("UNSUPPORTED_VERSION", "This document version is not supported.");
        }
    }

    static String text(JsonNode root, String field) {
        var value = root.path(field).textValue();
        if (value == null || value.isBlank()) {
            throw invalid();
        }
        return value;
    }

    static List<String> strings(JsonNode root, String field, int max) {
        var list = root.path(field);
        if (!list.isArray() || list.size() > max || list.valueStream().anyMatch(value ->
                !value.isTextual() || value.textValue().length() > 2048)) {
            throw invalid();
        }
        var values = list.valueStream().map(JsonNode::textValue).toList();
        if (new HashSet<>(values).size() != values.size()) {
            throw invalid();
        }
        return values;
    }

    static boolean flag(JsonNode root, String field) {
        var value = root.path(field);
        if (!value.isBoolean()) {
            throw invalid();
        }
        return value.booleanValue();
    }

    static String digest(JsonNode root, String field) {
        var value = text(root, field);
        if (!DIGEST.matcher(value).matches()) {
            throw invalid();
        }
        return value;
    }

    static String image(JsonNode root) {
        var value = root.path("runtimeImage").textValue();
        if (value == null || value.length() > 512 || !IMAGE.matcher(value).matches()) {
            throw new CliProblem(IMAGE_DIGEST_REQUIRED);
        }
        return value;
    }

    static byte[] bytes(JsonNode value) throws IOException {
        return JSON.writeValueAsBytes(canonical(value));
    }

    private static JsonNode canonical(JsonNode value) {
        if (value.isObject()) {
            var ordered = JSON.createObjectNode();
            value.properties().stream().sorted(Map.Entry.comparingByKey())
                    .forEach(field -> ordered.set(field.getKey(), canonical(field.getValue())));
            return ordered;
        }
        if (value.isArray()) {
            var items = JSON.createArrayNode();
            value.forEach(item -> items.add(canonical(item)));
            return items;
        }
        return value;
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable.", failure);
        }
    }

    static CliProblem invalid() {
        return new CliProblem("INVALID_CONFIGURATION", "Review the required fields, operation permissions and deployment settings.");
    }
}
