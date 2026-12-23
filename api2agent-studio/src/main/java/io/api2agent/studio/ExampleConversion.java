package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Diagnostic;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.Status;
import io.api2agent.openapi.LocalOpenApiConverter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.zip.ZipOutputStream;

import static io.api2agent.studio.StudioJson.JSON;

final class ExampleConversion {
    private static final Set<String> READS = Set.of("GET", "HEAD");
    private static final Set<String> INTEGER_FIELDS = Set.of("type", "format", "title", "description", "example", "examples");
    private static final Set<String> INTEGER_BOUNDS = Set.of("minimum", "maximum");
    private static final Set<String> EXCLUSIVE_BOUNDS = Set.of("exclusiveMinimum", "exclusiveMaximum");
    private static final Set<String> SCALAR_TYPES = Set.of("string", "integer", "number", "boolean", "null");
    static final long SAFE_INTEGER = 9_007_199_254_740_991L;

    private ExampleConversion() {}

    static ObjectNode preview(String filename, String source, String protocol, String language, String requested, String sourceOrigin)
            throws IOException {
        boolean legacy = language == null;
        var target = ExampleProject.target(legacy ? "java" : language, protocol);
        var conversion = prepare(filename, source, protocol, legacy, sourceOrigin);
        return preview(conversion, target, requested, legacy);
    }

    static ObjectNode allProjects(String filename, String source, String protocol, String language) throws IOException {
        var target = ExampleProject.target(language, protocol);
        var conversion = prepare(filename, source, protocol, false, null);
        if (conversion.routes().size() <= 1) return preview(conversion, target, null, false);
        var digest = StudioWorkspace.digest(source.getBytes(StandardCharsets.UTF_8));
        var bytes = archive(conversion, target, conversion.routes(), digest);
        return conversion.report().put("project", Base64.getEncoder().encodeToString(bytes));
    }

    private static ObjectNode preview(Conversion conversion, ExampleProject target, String requested, boolean legacy)
            throws IOException {
        var routes = conversion.routes();
        if (requested != null) {
            routes = routes.stream().filter(route -> route.operation().operationId().equals(requested)).toList();
            if (routes.isEmpty()) throw new IllegalArgumentException("Choose an eligible operation.");
        }
        var result = conversion.report();
        if (routes.isEmpty()) return result;
        var first = routes.stream().filter(route -> !route.request().rules().path("callerProtected").asBoolean())
                .findFirst().orElse(routes.getFirst());
        var values = renderValues(conversion, first, target, legacy ? routes : List.of(first), legacy);
        target.attach(result, values, first.operation(), first.server(), sample(first), first.request());
        if (legacy) result.put("javaSource", result.path("code").asText());
        return result;
    }

    static ObjectNode coverage(String filename, String source, String sourceOrigin) throws IOException {
        return coverage(filename, source, "A2A", sourceOrigin);
    }

    static ObjectNode coverage(String filename, String source, String protocol, String sourceOrigin) throws IOException {
        return prepare(filename, source, protocol, false, sourceOrigin).report();
    }

    static byte[] archive(String filename, String source, String protocol, String language, String sourceOrigin,
                          Set<String> selected, String sourceSha256) throws IOException {
        var target = ExampleProject.target(language, protocol);
        var conversion = prepare(filename, source, protocol, false, sourceOrigin);
        var routes = conversion.routes().stream().filter(route -> selected.contains(route.operation().operationId())).toList();
        if (routes.isEmpty() || routes.size() != selected.size()) {
            throw new IllegalArgumentException("Some selected operations cannot be exported for this protocol.");
        }
        return archive(conversion, target, routes, sourceSha256);
    }

    private static byte[] archive(Conversion conversion, ExampleProject target, List<Route> routes, String sourceSha256)
            throws IOException {
        var readme = new StringBuilder("""
                # Exported OpenAPI operations

                This bundle contains only the selected operations. Use operations.json to look up
                an operation's method, path, project folder and configuration requirements.

                Each folder contains one standalone project. Open its README.md for the run command.
                Replace the REPLACE_ME values in its .env.example and supply them through the process
                environment before running the project. Keep the real values outside version control.
                For operations that change data or manage sessions, use a test API and explicitly enable the operation.

                ## Operations

                """);
        var manifest = JSON.createObjectNode().put("openApiSha256", sourceSha256)
                .put("protocol", target.protocol()).put("language", target.language());
        var operations = manifest.putArray("operations");
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            int number = 0;
            for (var route : routes) {
                String folder = "operations/" + ++number + "-" + route.operation().operationId().replace('.', '-');
                readme.append("- [").append(route.operation().method()).append(" `").append(route.path())
                        .append("`](").append(folder).append("/README.md)\n");
                var operation = operations.addObject().put("operationId", route.operation().operationId())
                        .put("method", route.operation().method()).put("path", route.path()).put("project", folder)
                        .put("sensitive", route.request().rules().path("sensitive").asBoolean());
                var settings = operation.putArray("environment");
                target.environment(route.server(), route.request()).keySet().forEach(settings::add);
                var values = renderValues(conversion, route, target, List.of(route), false);
                target.write(zip, folder + "/", null, values, route.operation(), route.server(), sample(route), route.request());
                if (bytes.size() > 16 * 1024 * 1024) throw new IllegalArgumentException("The project archive exceeds 16 MiB.");
            }
            ExampleProject.entry(zip, "operations.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsString(manifest) + "\n");
            ExampleProject.entry(zip, "README.md", readme.toString());
        }
        return bytes.toByteArray();
    }

    private record Conversion(ObjectNode report, List<Route> routes, String title, String version) {}

    private static Conversion prepare(String filename, String source, String protocol, boolean legacy, String sourceOrigin)
            throws IOException {
        if (filename.length() > 255 || filename.codePoints().anyMatch(Character::isISOControl)
                || filename.contains("/") || filename.contains("\\")) {
            throw new IllegalArgumentException("Expected a local filename.");
        }
        var converter = new LocalOpenApiConverter();
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var catalog = legacy ? converter.inspectNativeJavaUpload(filename, bytes) : converter.inspectQuickExampleUpload(filename, bytes);
        String title = readable(catalog.title(), "REST agent", 120);
        var result = JSON.createObjectNode().put("title", title).put("protocol", protocol);
        var mappings = result.putArray("mappings");
        var excluded = result.putArray("excluded");
        var selected = new ArrayList<Route>();
        String origin = validatedOrigin(sourceOrigin);
        String server = null;
        for (var operation : catalog.operations()) {
            String upstream = operation.serverOptions().size() == 1 ? operation.serverOptions().getFirst() : null;
            String reason = exclusion(operation, upstream, legacy ? server : null, legacy ? selected.size() : 0, legacy, protocol);
            ExampleRequest request = null;
            if (reason == null) {
                try {
                    request = ExampleRequest.forOperation(operation, legacy);
                } catch (IllegalArgumentException ineligible) {
                    reason = ineligible.getMessage();
                }
            }
            if (reason == null && upstream.startsWith("/")) {
                if (!result.has("relativeServer")) result.put("relativeServer", upstream);
                if (origin == null && sourceOrigin != null) {
                    result.put("originError", "Enter an HTTP or HTTPS origin with no path, query, credentials or fragment.");
                    reason = "The API origin is invalid.";
                } else if (origin != null && origin.length() + upstream.length() > 2048) {
                    reason = "The resolved server URL is too long.";
                } else if (origin != null) {
                    upstream = origin + upstream;
                }
            }
            if (reason == null && upstream.startsWith("http://")) {
                if (request.rules().path("requiresHttps").asBoolean()) {
                    reason = "Upstream credentials require HTTPS.";
                } else if (request.rules().path("sensitive").asBoolean() && !loopback(URI.create(upstream))) {
                    reason = "Remote sensitive operations require HTTPS.";
                }
            }
            if (reason != null) {
                var entry = excluded.addObject().put("operation", operation.operationId()).put("reason", reason);
                if (!legacy) entry.put("method", operation.method()).put("path", operation.pathTemplate());
                continue;
            }
            server = upstream;
            var path = URI.create(server).getRawPath().replaceFirst("/$", "") + operation.pathTemplate();
            selected.add(new Route(operation, path, server, ranges(operation), request));
            var entry = mappings.addObject().put("operation", operation.operationId()).put("method", operation.method()).put("path", path);
            if (!request.keyHeader().isEmpty()) entry.put("requiresApiKey", true);
            if (!legacy && (request.rules().path("callerProtected").asBoolean()
                    || !(upstream.startsWith("http://") && loopback(URI.create(upstream))))) {
                entry.put("requiresSetup", true);
            }
        }
        return new Conversion(result, selected, title, readable(catalog.version(), "1.0.0", 40));
    }

    private static Map<String, String> renderValues(Conversion conversion, Route route, ExampleProject target,
                                                   List<Route> routes, boolean legacy) throws IOException {
        var values = parameters(conversion.title(), conversion.version(), route.server(), route, !legacy);
        if (target.language().equals("java")) addJava(values, routes, !legacy);
        return values;
    }

    private static Map<String, Object> sample(Route first) {
        var sample = new LinkedHashMap<String, Object>();
        first.ranges().forEach((name, range) -> sample.put(name, Math.clamp(1L, range.minimum(), range.maximum())));
        pathParameters(first.operation()).stream().filter(parameter -> !first.ranges().containsKey(parameter.name()))
                .forEach(parameter -> sample.put(parameter.name(), "example"));
        sample.putAll(first.request().sample());
        return sample;
    }

    private static String exclusion(Operation operation, String upstream, String selected, int count, boolean legacy,
                                    String protocol) throws IOException {
        if (legacy && !READS.contains(operation.method())) return "Write operation";
        if (!legacy && !Set.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH").contains(operation.method())) {
            return "Unsupported HTTP method.";
        }
        if (operation.status() == Status.UNSUPPORTED) {
            return operation.diagnostics().stream().filter(diagnostic -> diagnostic.code().equals("UNSUPPORTED_OPERATION"))
                    .map(Diagnostic::message).findFirst().orElse("Unsupported OpenAPI mapping");
        }
        if (legacy && !QuickConversion.allowsAnonymous(operation)) return "Credentials required";
        if (upstream == null || !upstream.startsWith("/") && !supportedHost(URI.create(upstream))) {
            return "Choose one HTTP or HTTPS server";
        }
        if (selected != null && !selected.equals(upstream)) return "Different upstream destination";
        if (count >= 24) return "Quick conversion limit reached";
        if (legacy && operation.requestBody() != null) return "Request bodies require review";
        if (legacy && pathParameters(operation).size() != operation.parameters().size()) {
            return "This parameter location is not supported in quick conversion.";
        }
        for (var parameter : pathParameters(operation)) {
            if (parameter.name().equals("__proto__")) return "Unsupported path argument name";
            var schema = JSON.readTree(parameter.schema().json());
            if (!legacy && "string".equals(schema.path("type").textValue())
                    && schema.properties().stream().allMatch(field -> Set.of("type", "title", "description", "example", "examples")
                        .contains(field.getKey()))) {
                continue;
            }
            if (!"integer".equals(schema.path("type").textValue())) return "Unsupported path parameter schema.";
            if (schema.properties().stream().anyMatch(field -> !supportedIntegerField(field, legacy))) {
                return "Unsupported integer path constraints";
            }
            var range = range(schema);
            if (range == null) return "Unsupported integer path range";
            if (protocol.equals("MCP") && (range.minimum() > SAFE_INTEGER || range.maximum() < -SAFE_INTEGER)) {
                return "MCP requires a safe JSON integer in the path range";
            }
        }
        return null;
    }

    private static List<io.api2agent.core.OperationCatalog.Parameter> pathParameters(Operation operation) {
        return operation.parameters().stream().filter(parameter -> parameter.location().equals("path")).toList();
    }

    private static boolean loopback(URI origin) {
        return "localhost".equalsIgnoreCase(origin.getHost()) || "127.0.0.1".equals(origin.getHost());
    }

    private static boolean supportedIntegerField(Map.Entry<String, JsonNode> field, boolean legacy) {
        String key = field.getKey();
        return INTEGER_FIELDS.contains(key) || !legacy && (INTEGER_BOUNDS.contains(key)
                || EXCLUSIVE_BOUNDS.contains(key) && field.getValue().isBoolean() && !field.getValue().booleanValue());
    }

    private static boolean supportedHost(URI upstream) {
        return "http".equals(upstream.getScheme())
                && loopback(upstream)
                || upstream.getHost().matches("(?i)[a-z0-9][a-z0-9.-]*\\.[a-z][a-z0-9-]*");
    }

    private static String validatedOrigin(String input) {
        if (input == null || input.length() > 512) return null;
        try {
            var origin = URI.create(input.strip());
            String scheme = origin.getScheme();
            String host = origin.getHost();
            int port = origin.getPort();
            if (!("http".equals(scheme) || "https".equals(scheme)) || host == null || !supportedHost(origin)
                    || origin.getRawQuery() != null || origin.getRawFragment() != null || origin.getRawUserInfo() != null
                    || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))
                    || (port != -1 && (port < 1 || port > 65535))) return null;
            String authority = host + (port == -1 ? "" : ":" + port);
            if (!authority.equals(origin.getRawAuthority())) return null;
            return scheme + "://" + authority;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static Map<String, IntegerRange> ranges(Operation operation) throws IOException {
        var ranges = new LinkedHashMap<String, IntegerRange>();
        for (var parameter : pathParameters(operation)) {
            var schema = JSON.readTree(parameter.schema().json());
            if ("integer".equals(schema.path("type").textValue())) ranges.put(parameter.name(), range(schema));
        }
        return ranges;
    }

    private static IntegerRange range(JsonNode schema) {
        boolean int32 = "int32".equals(schema.path("format").textValue());
        try {
            long minimum = Math.max(int32 ? Integer.MIN_VALUE : Long.MIN_VALUE,
                    integerLimit(schema.path("minimum"), Long.MIN_VALUE));
            long maximum = Math.min(int32 ? Integer.MAX_VALUE : Long.MAX_VALUE,
                    integerLimit(schema.path("maximum"), Long.MAX_VALUE));
            return minimum <= maximum ? new IntegerRange(minimum, maximum) : null;
        } catch (ArithmeticException invalid) {
            return null;
        }
    }

    private static long integerLimit(JsonNode bound, long fallback) {
        if (bound.isMissingNode()) return fallback;
        var value = bound.decimalValue().stripTrailingZeros();
        if (value.scale() > 0) throw new ArithmeticException();
        return value.longValueExact();
    }

    private static Map<String, String> parameters(String title, String version, String base, Route route,
                                                   boolean expanded) throws IOException {
        var operation = route.operation();
        var uri = URI.create(base);
        var values = new LinkedHashMap<String, String>();
        values.put("TITLE", JSON.writeValueAsString(title));
        values.put("VERSION", JSON.writeValueAsString(version));
        String origin = uri.isAbsolute() ? uri.getScheme() + "://" + uri.getRawAuthority().toLowerCase(Locale.ROOT) : "";
        values.put("SERVER", JSON.writeValueAsString(origin));
        values.put("JAVA_SERVER", origin.isEmpty() ? "RestAccess.runtimeOrigin()" : values.get("SERVER"));
        values.put("ID", JSON.writeValueAsString(operation.operationId()));
        values.put("SUMMARY", JSON.writeValueAsString(readable(operation.summary(), operation.operationId(), 180)));
        values.put("PATH", JSON.writeValueAsString(route.path()));
        values.put("METHOD", JSON.writeValueAsString(operation.method()));
        values.put("VERB", operation.method().toLowerCase(Locale.ROOT));
        values.put("KEY_HEADER", JSON.writeValueAsString(route.request().keyHeader()));
        values.put("REQUEST_TEXT", JSON.writeValueAsString(route.request().rules().toString()));
        var rules = JSON.createObjectNode();
        var schema = JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        var properties = route.request().properties().deepCopy();
        schema.set("properties", properties);
        var required = schema.putArray("required");
        route.ranges().forEach((name, range) -> {
            rules.putObject(name).put("minimum", Long.toString(range.minimum())).put("maximum", Long.toString(range.maximum()));
            required.add(name);
            properties.putObject(name).put("type", "integer")
                    .put("minimum", Math.max(range.minimum(), -SAFE_INTEGER)).put("maximum", Math.min(range.maximum(), SAFE_INTEGER));
        });
        pathParameters(operation).stream().filter(parameter -> !route.ranges().containsKey(parameter.name())).forEach(parameter -> {
            String name = parameter.name();
            required.add(name);
            rules.putObject(name).put("type", "string");
            properties.putObject(name).put("type", "string").put("minLength", 1).put("maxLength", 128)
                    .put("pattern", "^(?!\\.{1,2}$)[A-Za-z0-9._~-]+$");
        });
        route.request().required().forEach(required::add);
        var outputs = JSON.createObjectNode();
        for (var response : operation.responses()) {
            if (response.status() >= 300) continue;
            String status = Integer.toString(response.status());
            if (route.request().session()) {
                outputs.putObject(status);
            } else if (response.mediaType() != null && response.schema() == null) {
                outputs.put(status, "undeclared");
            } else if (expanded && int32Map(response)) {
                outputs.put(status, "int32-map");
            } else {
                var projection = outputs.putObject(status);
                if (expanded && arrayOutput(response)) projection = projection.putObject("$array");
                fields(response).forEach(projection::put);
            }
        }
        values.put("RULES", rules.toString());
        values.put("OUTPUTS", outputs.toString());
        values.put("RULES_TEXT", JSON.writeValueAsString(rules.toString()));
        values.put("OUTPUTS_TEXT", JSON.writeValueAsString(outputs.toString()));
        values.put("SCHEMA_TEXT", JSON.writeValueAsString(schema.toString()));
        return values;
    }

    private static void addJava(Map<String, String> values, List<Route> routes, boolean expanded) throws IOException {
        var arguments = new ArrayList<String>();
        var responses = new ArrayList<String>();
        for (var route : routes) {
            var rules = argumentRules(route);
            values.put("JAVA_RULES", rules);
            arguments.add("            case " + literal(route.operation().operationId()) + " -> " + rules + ";");
            responses.add(responseCases(route, expanded));
        }
        values.put("DEFAULT_OPERATION", literal(routes.size() == 1 ? routes.getFirst().operation().operationId() : ""));
        values.put("SKILLS", lines(routes, route -> ".addSkills(skill(" + literal(route.operation().operationId())
                + ", " + literal(readable(route.operation().summary(), route.operation().operationId(), 180))
                + ", " + literal(readable(route.operation().description(), route.operation().method() + " " + route.path(), 600)) + "))", 16));
        values.put("ARGUMENTS", String.join("\n", arguments));
        values.put("REQUESTS", lines(routes, route -> "case " + literal(route.operation().operationId())
                + " -> " + javaRequest(route) + ";", 12));
        values.put("JAVA_REQUEST", javaRequest(routes.getFirst()));
        values.put("JAVA_OUTPUTS", String.join("\n", responses));
    }

    private static String javaRequest(Route route) {
        var path = literal(route.path());
        return route.request().rules().isEmpty()
                ? "client." + route.operation().method().toLowerCase(Locale.ROOT) + "().uri(" + path + ", arguments.path())"
                : "api.request(" + literal(route.operation().method()) + ", " + path + ", arguments)";
    }

    private static String argumentRules(Route route) {
        var rules = new ArrayList<String>();
        route.ranges().forEach((name, range) -> rules.add("Map.entry(" + literal(name) + ", new RestAccess.IntegerRange("
                + range.minimum() + "L, " + range.maximum() + "L))"));
        pathParameters(route.operation()).stream().filter(parameter -> !route.ranges().containsKey(parameter.name()))
                .forEach(parameter -> rules.add("Map.entry(" + literal(parameter.name()) + ", RestAccess.TextSegment.VALUE)"));
        return "Map.ofEntries(" + String.join(", ", rules) + ")";
    }

    private static String responseCases(Route route, boolean expanded) throws IOException {
        var operation = route.operation();
        var result = new StringBuilder("            case ").append(literal(operation.operationId())).append(" -> switch (status) {\n");
        for (var response : operation.responses()) {
            if (response.status() >= 300) continue;
            var fields = new ArrayList<String>();
            if (!route.request().session()) {
                fields(response).forEach((name, type) -> fields.add("Map.entry(" + literal(name) + ", " + literal(type) + ")"));
            }
            result.append("                case ").append(response.status()).append(" -> new Output(")
                    .append(!route.request().session() && response.mediaType() != null && response.schema() == null)
                    .append(", Map.ofEntries(").append(String.join(", ", fields)).append("), ")
                    .append(expanded && !route.request().session() && int32Map(response)).append(", ")
                    .append(expanded && !route.request().session() && arrayOutput(response)).append(");\n");
        }
        return result.append("                default -> throw new IOException();\n            };").toString();
    }

    private static String lines(List<Route> routes, Function<Route, String> line, int spaces) {
        return routes.stream().map(route -> " ".repeat(spaces) + line.apply(route)).collect(Collectors.joining("\n"));
    }

    private static Map<String, String> fields(io.api2agent.core.OperationCatalog.Response response) throws IOException {
        if (response.schema() == null) return Map.of();
        var schema = JSON.readTree(response.schema().json());
        var properties = ("array".equals(schema.path("type").asText()) ? schema.path("items") : schema).path("properties");
        var fields = new LinkedHashMap<String, String>();
        for (String pointer : QuickConversion.projectedFields(List.of(response))) {
            if (!pointer.startsWith("/") || pointer.indexOf('/', 1) >= 0) continue;
            String name = pointer.substring(1).replace("~1", "/").replace("~0", "~");
            String type = properties.path(name).path("type").asText("");
            if (SCALAR_TYPES.contains(type)) fields.put(name, type);
        }
        return fields;
    }

    private static boolean arrayOutput(io.api2agent.core.OperationCatalog.Response response) throws IOException {
        if (response.schema() == null) return false;
        var schema = JSON.readTree(response.schema().json());
        return "array".equals(schema.path("type").asText()) && "object".equals(schema.path("items").path("type").asText());
    }

    private static boolean int32Map(io.api2agent.core.OperationCatalog.Response response) throws IOException {
        if (response.schema() == null) return false;
        var schema = JSON.readTree(response.schema().json());
        var values = schema.path("additionalProperties");
        return "object".equals(schema.path("type").textValue()) && !schema.has("properties")
                && values.size() == 2 && "integer".equals(values.path("type").textValue())
                && "int32".equals(values.path("format").textValue());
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

    private record Route(Operation operation, String path, String server, Map<String, IntegerRange> ranges, ExampleRequest request) {}
    private record IntegerRange(long minimum, long maximum) {}
}
