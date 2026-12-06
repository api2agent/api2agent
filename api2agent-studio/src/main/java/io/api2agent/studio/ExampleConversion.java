package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.Status;
import io.api2agent.openapi.LocalOpenApiConverter;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static io.api2agent.studio.StudioJson.JSON;

final class ExampleConversion {
    private static final Set<String> READS = Set.of("GET", "HEAD");
    private static final Set<String> INTEGER_FIELDS = Set.of("type", "format", "title", "description", "example", "examples");
    private static final Set<String> SCALAR_TYPES = Set.of("string", "integer", "number", "boolean", "null");

    private ExampleConversion() {}

    static ObjectNode preview(String filename, String source, String protocol, String language, String requested)
            throws IOException {
        boolean legacy = language == null;
        var target = ExampleProject.target(legacy ? "java" : language, protocol);
        if (filename.length() > 255 || filename.codePoints().anyMatch(Character::isISOControl)
                || filename.contains("/") || filename.contains("\\")) {
            throw new IllegalArgumentException("Expected a local filename.");
        }
        var catalog = new LocalOpenApiConverter().inspectNativeJavaUpload(filename, source.getBytes(StandardCharsets.UTF_8));
        String title = readable(catalog.title(), "REST agent", 120);
        var result = JSON.createObjectNode().put("title", title).put("protocol", protocol);
        var mappings = result.putArray("mappings");
        var excluded = result.putArray("excluded");
        var selected = new ArrayList<Route>();
        String server = null;
        for (var operation : catalog.operations()) {
            String upstream = operation.serverOptions().size() == 1 ? operation.serverOptions().getFirst() : null;
            String reason = exclusion(operation, upstream, legacy ? server : null, legacy ? selected.size() : 0);
            if (reason != null) {
                excluded.addObject().put("operation", operation.operationId()).put("reason", reason);
                continue;
            }
            server = upstream;
            var path = URI.create(server).getRawPath().replaceFirst("/$", "") + operation.pathTemplate();
            selected.add(new Route(operation, path));
            mappings.addObject().put("operation", operation.operationId()).put("method", operation.method()).put("path", path);
        }
        if (requested != null) {
            selected.removeIf(route -> !route.operation().operationId().equals(requested));
            if (selected.isEmpty()) throw new IllegalArgumentException("Choose an eligible operation.");
        }
        if (selected.isEmpty()) return result;
        var first = selected.getFirst();
        String base = first.operation().serverOptions().getFirst();
        String version = readable(catalog.version(), "1.0.0", 40);
        var values = parameters(title, version, base, first);
        if (target.language().equals("java")) addJava(values, legacy ? selected : List.of(first));
        target.attach(result, values, first.operation(), base);
        if (legacy) result.put("javaSource", result.path("code").asText());
        return result;
    }

    private static String exclusion(Operation operation, String upstream, String selected, int count) throws IOException {
        if (!READS.contains(operation.method())) return "Write operation";
        if (operation.status() == Status.UNSUPPORTED) {
            return operation.diagnostics().stream().filter(diagnostic -> diagnostic.code().equals("UNSUPPORTED_OPERATION"))
                    .map(diagnostic -> diagnostic.message()).findFirst().orElse("Unsupported OpenAPI mapping");
        }
        if (!QuickConversion.allowsAnonymous(operation)) return "Credentials required";
        if (upstream == null || !supportedHost(URI.create(upstream))) return "Choose one HTTPS DNS or local HTTP destination";
        if (selected != null && !selected.equals(upstream)) return "Different upstream destination";
        if (count >= 24) return "Quick conversion limit reached";
        if (operation.requestBody() != null) return "Request bodies require review";
        for (var parameter : operation.parameters()) {
            if (parameter.name().equals("__proto__")) return "Unsupported path argument name";
            var schema = JSON.readTree(parameter.schema().json());
            if (!parameter.location().equals("path") || !"integer".equals(schema.path("type").textValue())
                    || schema.properties().stream().anyMatch(field -> !INTEGER_FIELDS.contains(field.getKey()))) {
                return "Only unconstrained integer path arguments are supported";
            }
        }
        return null;
    }

    private static boolean supportedHost(URI upstream) {
        return "http".equals(upstream.getScheme())
                || upstream.getHost().matches("(?i)[a-z0-9][a-z0-9.-]*\\.[a-z][a-z0-9-]*");
    }

    private static Map<String, String> parameters(String title, String version, String base, Route route) throws IOException {
        var operation = route.operation();
        var uri = URI.create(base);
        var values = new LinkedHashMap<String, String>();
        values.put("TITLE", JSON.writeValueAsString(title));
        values.put("VERSION", JSON.writeValueAsString(version));
        values.put("SERVER", JSON.writeValueAsString(uri.getScheme() + "://" + uri.getRawAuthority()));
        values.put("ID", JSON.writeValueAsString(operation.operationId()));
        values.put("SUMMARY", JSON.writeValueAsString(readable(operation.summary(), operation.operationId(), 180)));
        values.put("PATH", JSON.writeValueAsString(route.path()));
        values.put("METHOD", JSON.writeValueAsString(operation.method()));
        values.put("VERB", operation.method().toLowerCase(Locale.ROOT));
        var rules = JSON.createObjectNode();
        var schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        var properties = schema.putObject("properties");
        var required = schema.putArray("required");
        for (var parameter : operation.parameters()) {
            boolean int32 = "int32".equals(JSON.readTree(parameter.schema().json()).path("format").textValue());
            rules.put(parameter.name(), int32 ? "int32" : "int64");
            required.add(parameter.name());
            properties.putObject(parameter.name()).put("type", "integer")
                    .put("minimum", int32 ? Integer.MIN_VALUE : -9_007_199_254_740_991L)
                    .put("maximum", int32 ? Integer.MAX_VALUE : 9_007_199_254_740_991L);
        }
        var outputs = JSON.createObjectNode();
        for (var response : operation.responses()) {
            if (response.status() >= 300) continue;
            String status = Integer.toString(response.status());
            if (response.mediaType() != null && response.schema() == null) {
                outputs.put(status, "undeclared");
            } else {
                fields(response).forEach(outputs.putObject(status)::put);
            }
        }
        values.put("RULES", rules.toString());
        values.put("OUTPUTS", outputs.toString());
        values.put("RULES_TEXT", JSON.writeValueAsString(rules.toString()));
        values.put("OUTPUTS_TEXT", JSON.writeValueAsString(outputs.toString()));
        values.put("SCHEMA_TEXT", JSON.writeValueAsString(schema.toString()));
        return values;
    }

    private static void addJava(Map<String, String> values, List<Route> routes) throws IOException {
        var arguments = new ArrayList<String>();
        var responses = new ArrayList<String>();
        for (var route : routes) {
            var rules = argumentRules(route);
            values.put("JAVA_RULES", rules);
            arguments.add("            case " + literal(route.operation().operationId()) + " -> " + rules + ";");
            responses.add(responseCases(route.operation()));
        }
        values.put("DEFAULT_OPERATION", literal(routes.size() == 1 ? routes.getFirst().operation().operationId() : ""));
        values.put("SKILLS", lines(routes, route -> ".addSkills(skill(" + literal(route.operation().operationId())
                + ", " + literal(readable(route.operation().summary(), route.operation().operationId(), 180))
                + ", " + literal(readable(route.operation().description(), route.operation().method() + " " + route.path(), 600)) + "))", 16));
        values.put("ARGUMENTS", String.join("\n", arguments));
        values.put("REQUESTS", lines(routes, route -> "case " + literal(route.operation().operationId())
                + " -> client." + route.operation().method().toLowerCase(Locale.ROOT) + "().uri("
                + literal(route.path()) + ", arguments);", 12));
        values.put("JAVA_OUTPUTS", String.join("\n", responses));
    }

    private static String argumentRules(Route route) throws IOException {
        var rules = new ArrayList<String>();
        for (var parameter : route.operation().parameters()) {
            boolean int32 = "int32".equals(JSON.readTree(parameter.schema().json()).path("format").textValue());
            rules.add("Map.entry(" + literal(parameter.name()) + ", " + int32 + ")");
        }
        return "Map.ofEntries(" + String.join(", ", rules) + ")";
    }

    private static String responseCases(Operation operation) throws IOException {
        var result = new StringBuilder("            case ").append(literal(operation.operationId())).append(" -> switch (status) {\n");
        for (var response : operation.responses()) {
            if (response.status() >= 300) continue;
            var fields = new ArrayList<String>();
            fields(response).forEach((name, type) -> fields.add("Map.entry(" + literal(name) + ", " + literal(type) + ")"));
            result.append("                case ").append(response.status()).append(" -> new Output(")
                    .append(response.mediaType() != null && response.schema() == null)
                    .append(", Map.ofEntries(").append(String.join(", ", fields)).append("));\n");
        }
        return result.append("                default -> throw new IOException();\n            };").toString();
    }

    private static String lines(List<Route> routes, Function<Route, String> line, int spaces) {
        return routes.stream().map(route -> " ".repeat(spaces) + line.apply(route)).collect(Collectors.joining("\n"));
    }

    private static Map<String, String> fields(io.api2agent.core.OperationCatalog.Response response) throws IOException {
        if (response.schema() == null) return Map.of();
        var properties = JSON.readTree(response.schema().json()).path("properties");
        var fields = new LinkedHashMap<String, String>();
        for (String pointer : QuickConversion.projectedFields(List.of(response))) {
            if (!pointer.startsWith("/") || pointer.indexOf('/', 1) >= 0) continue;
            String name = pointer.substring(1).replace("~1", "/").replace("~0", "~");
            String type = properties.path(name).path("type").asText("");
            if (SCALAR_TYPES.contains(type)) fields.put(name, type);
        }
        return fields;
    }

    private static String readable(String value, String fallback, int limit) {
        if (value == null || value.isBlank()) return fallback;
        return value.codePoints().map(character -> Character.isISOControl(character) || character == 0x2028 || character == 0x2029 ? ' ' : character)
                .limit(limit).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString().strip();
    }

    private static String literal(String value) {
        var literal = new StringBuilder("\"");
        value.codePoints().forEach(character -> {
            if (character == '\\' || character == '"') literal.append('\\');
            if (Character.isISOControl(character)) literal.append("\\%03o".formatted(character));
            else literal.appendCodePoint(character);
        });
        return literal.append('"').toString();
    }

    private record Route(Operation operation, String path) {}
}
