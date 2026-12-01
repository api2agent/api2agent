package io.api2agent.rest;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.core.OperationCatalog.Parameter;
import io.api2agent.core.ReservedHeaders;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Arguments {
    private static final Set<String> GROUPS = Set.of("path", "query", "headers", "cookies");
    private static final String HEX = "0123456789ABCDEF";

    record Mapping(Parameter parameter, Shapes shape) {}
    record Request(String method, URI server, String path, List<String> query, Map<String, String> headers,
                   List<String> cookies, byte[] body) {
        URI target() {
            return URI.create(server.getScheme() + "://" + server.getRawAuthority() + path
                    + (query.isEmpty() ? "" : "?" + String.join("&", query)));
        }

        boolean fitsWireLimits() {
            int cookieLength = cookies.stream().mapToInt(String::length).sum() + Math.max(0, cookies.size() - 1) * 2;
            int headerLength = headers.entrySet().stream()
                    .mapToInt(field -> field.getKey().length() + field.getValue().length() + 4).sum();
            return target().toASCIIString().length() <= 8192 && cookieLength <= 8182
                    && headers.size() <= 56 && headerLength + cookieLength <= 32_768
                    && headers.entrySet().stream().allMatch(field -> field.getKey().length() + field.getValue().length() <= 8188);
        }

        @Override
        public String toString() {
            return "REST request";
        }
    }

    static Request serialize(ReviewedOperation.Prepared prepared, JsonNode envelope, int maxBytes) throws Failure {
        return serialize(prepared, envelope, maxBytes, true);
    }

    static Request serializeGrant(ReviewedOperation.Prepared prepared, JsonNode envelope, int maxBytes) throws Failure {
        return serialize(prepared, envelope, maxBytes, false);
    }

    private static Request serialize(ReviewedOperation.Prepared prepared, JsonNode envelope, int maxBytes,
                                     boolean includeBody) throws Failure {
        require(envelope != null && envelope.isObject());
        only(envelope, includeBody ? Set.of("parameters", "body") : Set.of("parameters"));
        var parameters = envelope.path("parameters");
        require(parameters.isMissingNode() || parameters.isObject());
        only(parameters, GROUPS);
        var available = new HashMap<String, Set<String>>();
        for (String group : GROUPS) {
            var values = parameters.path(group);
            require(values.isMissingNode() || values.isObject());
            available.put(group, new HashSet<>());
        }
        var operation = prepared.operation();
        String path = operation.pathTemplate();
        var query = new ArrayList<String>();
        var headers = new LinkedHashMap<String, String>();
        var cookies = new ArrayList<String>();
        for (var mapping : prepared.mappings()) {
            var parameter = mapping.parameter();
            String group = switch (parameter.location()) {
                case "path", "query" -> parameter.location();
                case "header" -> "headers";
                case "cookie" -> "cookies";
                default -> throw new Failure(RestExecutor.Code.UNSUPPORTED_OPERATION);
            };
            String name = parameter.name();
            if (!available.get(group).add(name) || group.equals("headers") && ReservedHeaders.contains(name)) {
                throw new Failure(RestExecutor.Code.UNSUPPORTED_OPERATION);
            }
            JsonNode value = parameters.path(group).path(name);
            if (value.isMissingNode()) {
                require(!parameter.required());
                continue;
            }
            require(mapping.shape().accepts(value));
            var values = scalarValues(value);
            switch (group) {
                case "path" -> {
                    require(values.stream().noneMatch(Arguments::ambiguousSegment));
                    path = path.replace("{" + name + "}", joinEncoded(values));
                }
                case "query" -> {
                    if (value.isArray() && parameter.explode()) {
                        for (var item : values) {
                            query.add(name + "=" + encode(item));
                        }
                    } else {
                        query.add(name + "=" + joinEncoded(values));
                    }
                }
                case "headers" -> {
                    require(values.stream().allMatch(Arguments::headerValue));
                    require(!value.isArray() || values.stream().noneMatch(item -> item.contains(",")));
                    headers.put(name, String.join(",", values));
                }
                case "cookies" -> {
                    require(!value.isArray());
                    cookies.add(name + "=" + encode(values.getFirst()));
                }
                default -> throw new Failure(RestExecutor.Code.UNSUPPORTED_OPERATION);
            }
        }
        for (String group : GROUPS) {
            only(parameters.path(group), available.get(group));
        }
        byte[] data = includeBody ? body(prepared, envelope.get("body")) : null;
        var request = new Request(operation.method(), operation.serverUrl(), absolutePath(operation, path),
                query, headers, cookies, data);
        require(request.fitsWireLimits() && request.target().toASCIIString().length() <= maxBytes);
        return request;
    }

    private static byte[] body(ReviewedOperation.Prepared prepared, JsonNode body) throws Failure {
        var model = prepared.operation().requestBody();
        require(body == null ? model == null || !model.required()
                : model != null && "application/json".equals(model.mediaType()) && prepared.body().accepts(body));
        return body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String absolutePath(ReviewedOperation operation, String path) {
        return operation.serverUrl().getRawPath().replaceFirst("/$", "") + path;
    }

    private static void only(JsonNode object, Set<String> keys) throws Failure {
        for (var field : object.properties()) {
            require(keys.contains(field.getKey()));
        }
    }

    private static List<String> scalarValues(JsonNode value) throws Failure {
        if (!value.isArray()) {
            return List.of(scalar(value));
        }
        require(!value.isEmpty());
        var values = new ArrayList<String>();
        for (var item : value) {
            values.add(scalar(item));
        }
        return values;
    }

    private static String scalar(JsonNode value) throws Failure {
        require(value.isTextual() || value.isNumber() || value.isBoolean());
        return value.asText();
    }

    private static boolean ambiguousSegment(String value) {
        return value.isEmpty() || value.equals(".") || value.equals("..") || value.indexOf('/') >= 0
                || value.indexOf('\\') >= 0 || value.indexOf('%') >= 0
                || value.codePoints().anyMatch(Character::isISOControl);
    }

    static boolean headerValue(String value) {
        return value.length() <= 8192 && value.chars().allMatch(character -> character >= 0x20 && character < 0x7f)
                && value.equals(value.strip());
    }

    private static String joinEncoded(List<String> values) throws Failure {
        var escaped = new ArrayList<String>();
        for (String value : values) {
            escaped.add(encode(value));
        }
        return String.join(",", escaped);
    }

    static String encode(String value) throws Failure {
        ByteBuffer bytes;
        try {
            bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value));
        } catch (CharacterCodingException invalid) {
            throw new Failure(RestExecutor.Code.INVALID_ARGUMENTS);
        }
        var result = new StringBuilder();
        while (bytes.hasRemaining()) {
            int b = bytes.get() & 0xff;
            if (b >= 'a' && b <= 'z' || b >= 'A' && b <= 'Z' || b >= '0' && b <= '9'
                    || b == '-' || b == '.' || b == '_' || b == '~') {
                result.append((char) b);
            } else {
                result.append('%').append(HEX.charAt(b >> 4)).append(HEX.charAt(b & 15));
            }
        }
        return result.toString();
    }

    private static void require(boolean accepted) throws Failure {
        if (!accepted) {
            throw new Failure(RestExecutor.Code.INVALID_ARGUMENTS);
        }
    }
}
