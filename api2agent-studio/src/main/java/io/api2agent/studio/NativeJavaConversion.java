package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.Status;
import io.api2agent.openapi.LocalOpenApiConverter;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static io.api2agent.studio.StudioJson.JSON;

final class NativeJavaConversion {
    private static final String RESOURCES = "/native-java/";
    private static final Pattern SLOT = Pattern.compile("@@([A-Z_]+)@@");
    private static final Set<String> READS = Set.of("GET", "HEAD");
    private static final Set<String> INTEGER_FIELDS = Set.of("type", "format", "title", "description", "example", "examples");
    private static final Set<String> SCALAR_TYPES = Set.of("string", "integer", "number", "boolean", "null");

    private NativeJavaConversion() {}

    static ObjectNode preview(String filename, String source) throws IOException {
        if (filename.length() > 255 || filename.codePoints().anyMatch(Character::isISOControl)
                || filename.contains("/") || filename.contains("\\")) {
            throw new IllegalArgumentException("Expected a local filename.");
        }
        var catalog = new LocalOpenApiConverter().inspectNativeJavaUpload(filename, source.getBytes(StandardCharsets.UTF_8));
        String title = readable(catalog.title(), "REST agent", 120);
        var result = JSON.createObjectNode().put("title", title).put("protocol", "A2A");
        var mappings = result.putArray("mappings");
        var excluded = result.putArray("excluded");
        var selected = new ArrayList<Route>();
        String server = null;
        for (var operation : catalog.operations()) {
            String upstream = operation.serverOptions().size() == 1 ? operation.serverOptions().getFirst() : null;
            String reason = exclusion(operation, upstream, server, selected.size());
            if (reason != null) {
                excluded.addObject().put("operation", operation.operationId()).put("reason", reason);
                continue;
            }
            server = upstream;
            var path = URI.create(server).getRawPath().replaceFirst("/$", "") + operation.pathTemplate();
            selected.add(new Route(operation, path));
            mappings.addObject().put("operation", operation.operationId()).put("method", operation.method()).put("path", path);
        }
        if (server != null) {
            String code = renderSource(title, readable(catalog.version(), "1.0.0", 40), server, selected);
            result.put("server", server).put("javaSource", code).put("project", archive(code, server, selected.getFirst()));
        }
        return result;
    }

    private static String exclusion(Operation operation, String upstream, String selected, int count) throws IOException {
        if (!READS.contains(operation.method())) return "Write operation";
        if (operation.status() == Status.UNSUPPORTED) return "Unsupported OpenAPI mapping";
        if (!QuickConversion.allowsAnonymous(operation)) return "Credentials required";
        if (upstream == null || !supportedHost(URI.create(upstream))) return "Choose one HTTPS DNS or local HTTP destination";
        if (selected != null && !selected.equals(upstream)) return "Different upstream destination";
        if (count >= 24) return "Quick conversion limit reached";
        for (var parameter : operation.parameters()) {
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

    private static String renderSource(String title, String version, String server, List<Route> routes) throws IOException {
        var arguments = new ArrayList<String>();
        var responses = new ArrayList<String>();
        for (var route : routes) {
            arguments.add(argumentCase(route));
            responses.add(responseCases(route.operation()));
        }
        return render(resource("Agent.java.template"), Map.of(
                "SERVER", literal(server),
                "TITLE", literal(title),
                "VERSION", literal(version),
                "DEFAULT_OPERATION", literal(routes.size() == 1 ? routes.getFirst().operation().operationId() : ""),
                "SKILLS", lines(routes, route -> ".addSkills(skill(" + literal(route.operation().operationId())
                        + ", " + literal(readable(route.operation().summary(), route.operation().operationId(), 180))
                        + ", " + literal(readable(route.operation().description(), route.operation().method() + " " + route.path(), 600)) + "))", 16),
                "ARGUMENTS", String.join("\n", arguments),
                "REQUESTS", lines(routes, route -> "case " + literal(route.operation().operationId())
                        + " -> client." + route.operation().method().toLowerCase(java.util.Locale.ROOT) + "().uri("
                        + literal(route.path()) + ", arguments);", 12),
                "OUTPUTS", String.join("\n", responses)));
    }

    private static String argumentCase(Route route) throws IOException {
        var rules = new ArrayList<String>();
        for (var parameter : route.operation().parameters()) {
            boolean int32 = "int32".equals(JSON.readTree(parameter.schema().json()).path("format").textValue());
            rules.add("Map.entry(" + literal(parameter.name()) + ", " + int32 + ")");
        }
        return "            case " + literal(route.operation().operationId()) + " -> Map.ofEntries(" + String.join(", ", rules) + ");";
    }

    private static String responseCases(Operation operation) throws IOException {
        var result = new StringBuilder("            case ").append(literal(operation.operationId())).append(" -> switch (status) {\n");
        for (var response : operation.responses()) {
            if (response.status() >= 300) continue;
            var fields = new ArrayList<String>();
            if (response.schema() != null) {
                var schema = JSON.readTree(response.schema().json());
                for (String pointer : QuickConversion.projectedFields(List.of(response))) {
                    if (pointer.startsWith("/") && pointer.indexOf('/', 1) == -1) {
                        String name = pointer.substring(1).replace("~1", "/").replace("~0", "~");
                        String type = schema.path("properties").path(name).path("type").asText("");
                        if (SCALAR_TYPES.contains(type)) {
                            fields.add("Map.entry(" + literal(name) + ", " + literal(type) + ")");
                        }
                    }
                }
            }
            result.append("                case ").append(response.status()).append(" -> new Output(")
                    .append(response.mediaType() != null && response.schema() == null)
                    .append(", Map.ofEntries(").append(String.join(", ", fields)).append("));\n");
        }
        return result.append("                default -> throw new IOException();\n            };").toString();
    }

    private static String lines(List<Route> routes, Function<Route, String> line, int spaces) {
        return routes.stream().map(route -> " ".repeat(spaces) + line.apply(route)).collect(Collectors.joining("\n"));
    }

    private static String archive(String code, String server, Route first) throws IOException {
        var request = JSON.createObjectNode();
        var message = request.putObject("message").put("role", "ROLE_USER").put("messageId", "example-request");
        var data = message.putArray("parts").addObject().putObject("data");
        data.put("operation", first.operation().operationId());
        var arguments = data.putObject("arguments");
        first.operation().parameters().forEach(parameter -> arguments.put(parameter.name(), 1));
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            entry(zip, "pom.xml", resource("pom.xml"));
            entry(zip, "src/main/java/example/agent/Agent.java", code);
            entry(zip, "src/main/resources/application.properties", resource("application.properties"));
            entry(zip, "request.json", JSON.writerWithDefaultPrettyPrinter().writeValueAsString(request) + "\n");
            entry(zip, "README.md", render(resource("README.md"), Map.of("UPSTREAM_SETUP", server.startsWith("http://")
                    ? "Start the REST service at " + server + ". For a local response with no OpenAPI schema, set "
                            + "AGENT_ALLOW_UNDECLARED_RESPONSE=true to return its JSON body. By default only its status is returned."
                    : "Set AGENT_UPSTREAM_PEERS to the approved public IPv4 addresses for " + server + ", separated by commas.")));
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    private static void entry(ZipOutputStream zip, String path, String content) throws IOException {
        var entry = new ZipEntry(path);
        entry.setTimeLocal(LocalDateTime.of(2026, 1, 1, 0, 0));
        zip.putNextEntry(entry);
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String resource(String name) throws IOException {
        try (var input = NativeJavaConversion.class.getResourceAsStream(RESOURCES + name)) {
            if (input == null) throw new IOException("Missing native Java project resource.");
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static String render(String template, Map<String, String> values) {
        return SLOT.matcher(template).replaceAll(match -> Matcher.quoteReplacement(values.get(match.group(1))));
    }

    private static String readable(String value, String fallback, int limit) {
        if (value == null || value.isBlank()) return fallback;
        return value.codePoints().map(character -> Character.isISOControl(character) ? ' ' : character)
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
