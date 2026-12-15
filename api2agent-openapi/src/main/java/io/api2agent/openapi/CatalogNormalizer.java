package io.api2agent.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.core.OperationCatalog;
import io.api2agent.core.OperationCatalog.Diagnostic;
import io.api2agent.core.OperationCatalog.Operation;
import io.api2agent.core.OperationCatalog.Parameter;
import io.api2agent.core.OperationCatalog.RequestBody;
import io.api2agent.core.OperationCatalog.Response;
import io.api2agent.core.OperationCatalog.Status;
import io.api2agent.core.ReservedHeaders;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;
import static io.api2agent.openapi.OpenApiFields.*;

final class CatalogNormalizer {
    enum Mode { STUDIO, STUDIO_IMPORT, NATIVE_JAVA, QUICK_EXAMPLES }

    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "options", "head", "patch", "trace");
    private static final Set<String> PATH_FIELDS = Set.of("summary", "description", "parameters", "servers");
    private static final String TEMPLATE = "/(?:(?:[A-Za-z0-9_-][A-Za-z0-9._-]*|\\{[A-Za-z_][A-Za-z0-9_.-]*\\})"
            + "(?:/(?:[A-Za-z0-9_-][A-Za-z0-9._-]*|\\{[A-Za-z_][A-Za-z0-9_.-]*\\}))*/?)?";
    private static final java.util.regex.Pattern PLACEHOLDER = java.util.regex.Pattern.compile("\\{([^{}]+)\\}");
    private final Mode mode;
    private final String sourceOrigin;

    CatalogNormalizer(Mode mode) {
        this(mode, null);
    }

    CatalogNormalizer(Mode mode, String sourceOrigin) {
        this.mode = mode;
        this.sourceOrigin = sourceOrigin;
    }

    OperationCatalog normalize(JsonNode doc) throws InvalidOpenApiException {
        fields(doc, "openapi", "info", "paths", "servers", "security", "components", "tags", "externalDocs",
                "jsonSchemaDialect");
        String revision = string(doc, "openapi");
        if (!revision.matches("3\\.[01]\\.(0|[1-9][0-9]{0,2})")) {
            throw InvalidOpenApiException.unsupportedVersion();
        }
        if (doc.has("jsonSchemaDialect")) {
            require(revision.startsWith("3.1.") && string(doc, "jsonSchemaDialect")
                    .equals("https://spec.openapis.org/oas/3.1/dialect/base"), "Unsupported OpenAPI schema dialect.");
        }
        var info = doc.path("info");
        object(info);
        string(info, "title");
        string(info, "version");
        if (doc.has("components")) {
            object(doc.get("components"));
        }
        require(!doc.has("servers") || doc.get("servers").isArray(), "Expected a root server array.");
        require(!doc.has("security") || doc.get("security").isArray(), "Expected a root security array.");
        var paths = doc.path("paths");
        object(paths);
        var ids = new HashSet<String>();
        var shapes = new HashSet<String>();
        var operations = new ArrayList<Operation>();
        var schemas = new CatalogSchemas(revision, mode);
        var security = new CatalogSecurity(doc.path("components").path("securitySchemes"), mode == Mode.QUICK_EXAMPLES);
        for (var path : paths.properties()) {
            String template = path.getKey();
            require(template.startsWith("/"), "Invalid OpenAPI path key.");
            require(shapes.add(PLACEHOLDER.matcher(template).replaceAll("{}")), "Ambiguous OpenAPI path templates.");
            var item = path.getValue();
            object(item);
            var unexpected = item.properties().stream()
                    .anyMatch(field -> !METHODS.contains(field.getKey()) && !PATH_FIELDS.contains(field.getKey()));
            for (var field : item.properties()) {
                if (!METHODS.contains(field.getKey())) {
                    continue;
                }
                String method = field.getKey();
                var value = field.getValue();
                object(value);
                String id = value.has("operationId") ? string(value, "operationId") : fallbackId(method, template);
                require(id.matches("[A-Za-z0-9_.-]{1,128}"), "Unsupported operation identifier.");
                require(ids.add(id), "Duplicate or colliding operation identifier.");
                String pointer = "/paths/" + template.replace("~", "~0").replace("/", "~1") + "/" + method;
                var location = new OperationLocation(id, pointer, method.toUpperCase(Locale.ROOT), template);
                try {
                    require(!unexpected, "Unsupported path item field.");
                    operations.add(normalizeOperation(doc, item, value, location, schemas, security));
                } catch (InvalidOpenApiException unsupported) {
                    operations.add(location.result(null, null, List.of(), List.of(), null, List.of(), null,
                            Status.UNSUPPORTED, List.of(new Diagnostic("UNSUPPORTED_OPERATION", unsupported.getMessage()))));
                }
            }
        }
        require(!operations.isEmpty(), "Document contains no HTTP operations.");
        operations.sort(Comparator.comparing(Operation::operationId));
        return new OperationCatalog(2, revision, operations);
    }

    private Operation normalizeOperation(JsonNode doc, JsonNode path, JsonNode operation, OperationLocation location,
                                         CatalogSchemas schemas, CatalogSecurity security) throws InvalidOpenApiException {
        fields(operation, "operationId", "summary", "description", "parameters", "requestBody", "responses", "security",
                "servers", "tags", "deprecated", "externalDocs");
        require(!location.method().equals("TRACE"), "TRACE is unsupported.");
        require(location.template().length() <= 512 && location.template().matches(TEMPLATE),
                "Unsupported path template.");
        if (mode == Mode.STUDIO_IMPORT) {
            require(!location.template().matches("(?i).*/(?:log(?:in|out)|sign-?(?:in|out))/?"),
                    "Use generated code for session operations.");
        }
        var parameters = parameters(path, operation, location.template(), schemas);
        var servers = servers(effective(doc, path, operation, "servers"));
        var requirements = security.read(operation.has("security") ? operation.get("security") : doc.path("security"));
        validateCredentialParameters(parameters, requirements);
        var body = body(operation.path("requestBody"), location.method(), schemas);
        var responses = responses(operation.path("responses"), location.method(), schemas);
        var diagnostics = new ArrayList<Diagnostic>();
        if (servers.size() != 1) {
            diagnostics.add(new Diagnostic("SERVER_SELECTION_REQUIRED", "Select a reviewed HTTPS server."));
        }
        if (!requirements.declared() || !requirements.alternatives().isEmpty()) {
            diagnostics.add(new Diagnostic("SECURITY_REVIEW_REQUIRED", "Review the operation authentication requirements."));
        }
        return location.result(optionalString(operation, "summary"), optionalString(operation, "description"),
                servers, parameters, body, responses, requirements,
                diagnostics.isEmpty() ? Status.SUPPORTED : Status.REQUIRES_CONFIGURATION, diagnostics);
    }

    private static void validateCredentialParameters(List<Parameter> parameters, OperationCatalog.Security security)
            throws InvalidOpenApiException {
        for (var scheme : security.schemes().values()) {
            if (scheme.location() == null) {
                continue;
            }
            for (var parameter : parameters) {
                require(!parameterKey(scheme.location(), scheme.name())
                        .equals(parameterKey(parameter.location(), parameter.name())),
                        "Parameter overlaps an authentication field.");
            }
        }
        for (var alternative : security.alternatives()) {
            var fields = new HashSet<String>();
            for (var name : alternative.keySet()) {
                var scheme = security.schemes().get(name);
                String key = scheme.location() == null ? "header:authorization"
                        : parameterKey(scheme.location(), scheme.name());
                require(fields.add(key), "Combined authentication schemes overlap.");
            }
        }
    }

    private static List<Parameter> parameters(JsonNode path, JsonNode operation, String template, CatalogSchemas schemas)
            throws InvalidOpenApiException {
        var merged = readParameters(path.path("parameters"), schemas);
        merged.putAll(readParameters(operation.path("parameters"), schemas));
        var declared = new HashSet<String>();
        var placeholders = PLACEHOLDER.matcher(template);
        while (placeholders.find()) {
            require(declared.add(placeholders.group(1)), "Duplicate path placeholder.");
        }
        var mapped = new HashSet<String>();
        merged.values().stream().filter(p -> p.location().equals("path")).forEach(p -> mapped.add(p.name()));
        require(declared.equals(mapped), "Path placeholders must match required path parameters.");
        return List.copyOf(merged.values());
    }

    private static TreeMap<String, Parameter> readParameters(JsonNode definitions, CatalogSchemas schemas)
            throws InvalidOpenApiException {
        var result = new TreeMap<String, Parameter>();
        if (definitions.isMissingNode()) {
            return result;
        }
        require(definitions.isArray(), "Expected a parameter array.");
        for (var value : definitions) {
            fields(value, "name", "in", "required", "schema", "style", "explode", "description", "deprecated",
                    "example", "examples", "allowReserved", "allowEmptyValue");
            String name = string(value, "name");
            String location = string(value, "in");
            require(name.matches("[A-Za-z0-9_.-]{1,128}"), "Unsupported parameter name.");
            boolean required = flag(value, "required", false);
            boolean form = location.equals("query") || location.equals("cookie");
            String defaultStyle = form ? "form" : "simple";
            String style = value.has("style") ? string(value, "style") : defaultStyle;
            boolean explode = flag(value, "explode", form);
            require(Set.of("path", "query", "header", "cookie").contains(location) && style.equals(defaultStyle),
                    "Unsupported parameter location or serialization style.");
            require(!location.equals("path") || required, "Path parameters must be required.");
            require(!location.equals("header") || !protectedHeader(name), "Parameter uses a reserved header.");
            require(!flag(value, "allowEmptyValue", false) && !flag(value, "allowReserved", false),
                    "Unsupported allowEmptyValue or allowReserved behavior.");
            var schema = value.path("schema");
            boolean arraySupported = location.equals("query") || location.equals("path") || location.equals("header");
            require(CatalogSchemas.serializable(schema, arraySupported), "Unsupported parameter schema serialization.");
            require(!location.equals("cookie") || !name.toLowerCase(Locale.ROOT).matches(".*(session|token|auth).*"),
                    "Parameter uses a restricted cookie name.");
            var parameter = new Parameter(name, location, style, explode, required, schemas.read(schema));
            require(result.putIfAbsent(parameterKey(location, name), parameter) == null, "Duplicate parameter.");
        }
        return result;
    }

    static boolean protectedHeader(String name) {
        return ReservedHeaders.contains(name);
    }

    private static String parameterKey(String location, String name) {
        return location + ":" + (location.equals("header") ? name.toLowerCase(Locale.ROOT) : name);
    }

    private RequestBody body(JsonNode body, String method, CatalogSchemas schemas) throws InvalidOpenApiException {
        if (body.isMissingNode()) {
            return null;
        }
        require(Set.of("POST", "PUT", "PATCH").contains(method), "Request body is unsupported for this HTTP method.");
        fields(body, "description", "required", "content");
        boolean required = flag(body, "required", false);
        var content = body.path("content");
        if (mode == Mode.QUICK_EXAMPLES) {
            object(content);
            if (content.has("application/json")) {
                return new RequestBody(required, "application/json", jsonSchema(content.get("application/json"), schemas));
            }
            if (content.has("application/octet-stream")) {
                var binary = content.get("application/octet-stream");
                fields(binary, "schema", "example", "examples");
                var schema = binary.path("schema");
                fields(schema, "type", "format", "title", "description", "example", "examples");
                require("string".equals(string(schema, "type")) && "binary".equals(string(schema, "format")),
                        "Binary uploads must declare an octet-stream string with binary format.");
                return new RequestBody(required, "application/octet-stream", null);
            }
        }
        return new RequestBody(required, "application/json", media(content, schemas));
    }

    private List<Response> responses(JsonNode values, String method, CatalogSchemas schemas)
            throws InvalidOpenApiException {
        object(values);
        var responses = new ArrayList<Response>();
        boolean hasDefault = jsonProjection() && values.has("default");
        for (var field : values.properties()) {
            String key = field.getKey();
            if (hasDefault && key.equals("default")) {
                string(field.getValue(), "description");
                continue;
            }
            require(key.matches("[2-5][0-9]{2}"), "Unsupported response status mapping.");
            var value = field.getValue();
            if (jsonProjection()) {
                fields(value, "description", "content", "headers");
                if (value.has("headers")) object(value.get("headers"));
            } else {
                fields(value, "description", "content");
            }
            String description = string(value, "description");
            int status = Integer.parseInt(key);
            var content = value.path("content");
            if (jsonProjection() && status >= 300) {
                responses.add(new Response(status, null, description, null));
            } else if (method.equals("HEAD") || status == 204 || status == 205 || status == 304) {
                require(content.isMissingNode() || content.isObject() && content.isEmpty(),
                        "A bodyless HTTP response cannot declare content.");
                responses.add(new Response(status, null, description, null));
            } else if (hasDefault && content.isMissingNode()) {
                responses.add(new Response(status, null, description, null));
            } else {
                var schema = responseSchema(content, schemas);
                responses.add(new Response(status, "application/json", description, schema));
            }
        }
        require(responses.stream().anyMatch(response -> response.status() < 300), "Expected a success response.");
        responses.sort(Comparator.comparingInt(Response::status));
        return responses;
    }

    private OperationCatalog.Schema responseSchema(JsonNode content, CatalogSchemas schemas) throws InvalidOpenApiException {
        if (mode != Mode.STUDIO && content.isMissingNode()) return null;
        if (jsonProjection()) {
            require(content.has("application/json"), "Response content must offer application/json.");
            return jsonSchema(content.get("application/json"), schemas);
        }
        require(content.isObject() && content.size() == 1 && content.has("application/json"),
                "Response content must declare application/json as its only media type.");
        return media(content, schemas);
    }

    private boolean jsonProjection() {
        return mode == Mode.QUICK_EXAMPLES || mode == Mode.STUDIO_IMPORT;
    }

    private static OperationCatalog.Schema media(JsonNode content, CatalogSchemas schemas) throws InvalidOpenApiException {
        fields(content, "application/json");
        return jsonSchema(content.path("application/json"), schemas);
    }

    private static OperationCatalog.Schema jsonSchema(JsonNode json, CatalogSchemas schemas) throws InvalidOpenApiException {
        fields(json, "schema", "example", "examples");
        return schemas.read(json.path("schema"));
    }

    private List<String> servers(JsonNode values) throws InvalidOpenApiException {
        if (values.isMissingNode()) {
            return List.of();
        }
        require(values.isArray(), "Expected a server array.");
        var urls = new java.util.TreeSet<String>();
        for (var value : values) {
            fields(value, "url", "description");
            String url = string(value, "url");
            if (mode == Mode.STUDIO_IMPORT && url.startsWith("/")) {
                require(CatalogExporter.serverPath(url), "Unsupported relative server path.");
                if (sourceOrigin == null || !sourceOrigin.startsWith("https://")) continue;
                url = sourceOrigin + url;
            }
            if (!url.equals("/") || mode == Mode.QUICK_EXAMPLES) {
                urls.add(server(url));
            }
        }
        return List.copyOf(urls);
    }

    private String server(String url) throws InvalidOpenApiException {
        if (mode == Mode.QUICK_EXAMPLES) {
            if (url.startsWith("/")) {
                require(url.length() <= 2048 && CatalogExporter.serverPath(url), "Unsupported relative server path.");
                return url;
            }
            if (url.regionMatches(true, 0, "http://", 0, 7)) return CatalogExporter.httpUrl("http" + url.substring(4));
            if (url.regionMatches(true, 0, "https://", 0, 8)) return CatalogExporter.httpsUrl("https" + url.substring(5));
        }
        return mode == Mode.NATIVE_JAVA && url.startsWith("http://") ? loopbackUrl(url) : CatalogExporter.httpsUrl(url);
    }

    private static String loopbackUrl(String value) throws InvalidOpenApiException {
        var uri = URI.create(CatalogExporter.httpsUrl("https://" + value.substring("http://".length())));
        require("localhost".equalsIgnoreCase(uri.getHost()) || "127.0.0.1".equals(uri.getHost()),
                "Use HTTPS for remote servers. HTTP is supported only on localhost or 127.0.0.1.");
        return value;
    }

    private static JsonNode effective(JsonNode root, JsonNode path, JsonNode operation, String key) {
        return operation.has(key) ? operation.get(key) : path.has(key) ? path.get(key) : root.path(key);
    }

    private static String fallbackId(String method, String template) {
        String name = template.replaceAll("[^A-Za-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return method + "_" + (name.isEmpty() ? "root" : name);
    }

    private record OperationLocation(String id, String pointer, String method, String template) {
        Operation result(String summary, String description, List<String> servers, List<Parameter> parameters,
                         RequestBody body, List<Response> responses, OperationCatalog.Security security, Status status,
                         List<Diagnostic> diagnostics) {
            return new Operation(id, pointer, method, template, summary, description, servers, parameters, body,
                    responses, security, status, diagnostics);
        }
    }
}
