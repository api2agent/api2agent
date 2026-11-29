package io.api2agent.mcp;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.api2agent.security.SecuredInvocation;
import io.api2agent.transport.BoundedUpload;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerHandler;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.ErrorCodes;
import io.modelcontextprotocol.spec.McpStatelessServerTransport;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import reactor.core.publisher.Mono;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;

public final class McpEndpoint extends HttpServlet {
    public static final String PATH = "/mcp";
    public static final String METADATA_PATH = "/.well-known/oauth-protected-resource/mcp";
    public static final String PROTOCOL_VERSION = "2025-11-25";
    private static final String MEDIA = "application/json";
    private static final String VERSION = "MCP-Protocol-Version";
    private static final Pattern SCOPE = Pattern.compile("[\\x21\\x23-\\x5B\\x5D-\\x7E]{1,128}");
    private static final String UNKNOWN_TOOL = "Unknown tool";
    static final String CONTEXT = Admitted.class.getName();
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).build();
    static final McpJsonMapper SDK_JSON = new JacksonMcpJsonMapper(tools.jackson.databind.json.JsonMapper.builder()
            .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build());

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(40).maxNumberLength(128).maxStringLength(1_048_576).build());
    }

    public record Configuration(URI resource, URI issuer, Set<String> allowedOrigins, Set<String> requiredScopes,
                                Map<String, String> descriptions, int maxMessageBytes, int concurrency, Duration uploadTimeout) {
        public Configuration {
            allowedOrigins = Set.copyOf(allowedOrigins);
            requiredScopes = Set.copyOf(requiredScopes);
            descriptions = Map.copyOf(descriptions);
            if (!https(resource) || !PATH.equals(resource.getRawPath()) || !https(issuer)
                    || maxMessageBytes < 1 || maxMessageBytes > 1_048_576 || concurrency < 1 || concurrency > 1024
                    || uploadTimeout == null || uploadTimeout.compareTo(Duration.ofMillis(1)) < 0
                    || uploadTimeout.compareTo(Duration.ofMinutes(1)) > 0
                    || requiredScopes.size() > 16 || requiredScopes.stream().anyMatch(scope -> !SCOPE.matcher(scope).matches())
                    || allowedOrigins.stream().anyMatch(origin -> !validOrigin(origin))
                    || descriptions.values().stream().anyMatch(description -> description.isBlank()
                    || description.length() > 256 || description.codePoints().anyMatch(Character::isISOControl))) {
                throw new IllegalArgumentException("Invalid MCP endpoint configuration.");
            }
        }

        private static boolean validOrigin(String value) {
            var uri = URI.create(value);
            return https(uri) && uri.getRawPath().isEmpty();
        }

        private static boolean https(URI uri) {
            return uri != null && "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0
                    && uri.getPort() <= 65_535 && uri.toString().length() <= 2048;
        }
    }

    private final Configuration configuration;
    private final SecuredInvocation invocation;
    private final Semaphore admission;
    private final PinnedTransport transport = new PinnedTransport();
    private final String challenge;
    private final String metadata;

    public McpEndpoint(Configuration configuration, SecuredInvocation invocation) throws IOException {
        this.configuration = configuration;
        this.invocation = invocation;
        if (!invocation.matchesResource(configuration.issuer(), configuration.resource())) {
            throw new IllegalArgumentException("MCP metadata must match the configured identity issuer and audience.");
        }
        admission = new Semaphore(configuration.concurrency());
        challenge = "Bearer resource_metadata=\"" + configuration.resource().resolve(METADATA_PATH).toASCIIString() + "\"";
        var document = JSON.createObjectNode().put("resource", configuration.resource().toString());
        document.putArray("authorization_servers").add(configuration.issuer().toString());
        if (!configuration.requiredScopes().isEmpty()) {
            var scopes = document.putArray("scopes_supported");
            new TreeSet<>(configuration.requiredScopes()).forEach(scopes::add);
        }
        metadata = document.toString();
        McpServer.sync(transport).jsonMapper(SDK_JSON)
                .serverInfo("api2agent", "0.1.0-SNAPSHOT")
                .capabilities(McpSchema.ServerCapabilities.builder().tools(null).build())
                .validateToolInputs(false)
                .addToolFilter((context, tool) -> ((Admitted) context.get(CONTEXT)).caller().discoverable(tool.name()))
                .tools(McpTools.reviewed(invocation, configuration.descriptions()))
                .build();
    }

    public ServletRegistrationBean<McpEndpoint> registration() {
        var registration = new ServletRegistrationBean<>(this, PATH, METADATA_PATH);
        registration.setName("api2agentMcp");
        registration.setAsyncSupported(true);
        return registration;
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "private, no-store");
        if (METADATA_PATH.equals(request.getServletPath())) {
            if ("GET".equals(request.getMethod())) {
                sendJson(response, 200, metadata);
            } else {
                methodNotAllowed(response, "GET");
            }
            return;
        }
        if (!PATH.equals(request.getServletPath())) {
            response.setStatus(404);
            return;
        }
        var origins = headers(request, "Origin");
        if (!(origins.isEmpty() || origins.size() == 1 && configuration.allowedOrigins().contains(origins.getFirst()))) {
            response.setStatus(403);
            return;
        }
        if (!admission.tryAcquire()) {
            response.setStatus(429);
            return;
        }
        boolean async = false;
        try {
            var authorization = headers(request, "Authorization");
            var caller = invocation.authenticate(authorization);
            if (caller == null) {
                refuse(response, 401, authorization.isEmpty() ? "" : ", error=\"invalid_token\"");
            } else if (!caller.hasScopes(configuration.requiredScopes())) {
                refuse(response, 403, ", error=\"insufficient_scope\", scope=\""
                        + String.join(" ", new TreeSet<>(configuration.requiredScopes())) + "\"");
            } else if (!validVersion(request, true)) {
                response.setStatus(400);
            } else if (!"POST".equals(request.getMethod())) {
                methodNotAllowed(response, "POST");
            } else if (!validContent(request)) {
                response.setStatus(415);
            } else if (!acceptsJsonAndSse(request)) {
                response.setStatus(400);
            } else if (request.getContentLengthLong() > configuration.maxMessageBytes()) {
                response.setStatus(413);
            } else {
                var body = new BoundedUpload(request, configuration.maxMessageBytes(), configuration.uploadTimeout(),
                        bytes -> dispatch(request, response, authorization, caller, bytes), admission::release);
                body.start(response);
                async = true;
            }
        } finally {
            if (!async) {
                admission.release();
            }
        }
    }

    private void dispatch(HttpServletRequest request, HttpServletResponse response, List<String> authorization,
                          SecuredInvocation.Caller caller, byte[] bytes) throws IOException {
        if (!caller.current()) {
            refuse(response, 401, ", error=\"invalid_token\"");
            return;
        }
        JsonNode message;
        try {
            message = JSON.readTree(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (IOException malformed) {
            rpcError(response, 400, null, ErrorCodes.PARSE_ERROR, "Parse error.");
            return;
        }
        if (message == null || message.isMissingNode()) {
            rpcError(response, 400, null, ErrorCodes.PARSE_ERROR, "Parse error.");
            return;
        }
        var id = message.get("id");
        var method = message.path("method");
        boolean validId = id != null && (id.isTextual() || id.isIntegralNumber());
        if (!message.isObject() || !"2.0".equals(message.path("jsonrpc").textValue())
                || !method.isTextual() || method.textValue().isBlank()
                || id != null && !validId
                || message.has("result") || message.has("error")) {
            rpcError(response, 400, validId ? id : null, ErrorCodes.INVALID_REQUEST, "Invalid request.");
            return;
        }
        var params = message.path("params");
        boolean notification = id == null;
        boolean initialize = McpSchema.METHOD_INITIALIZE.equals(method.textValue());
        if ((!initialize && !validVersion(request, false)) || notification && initialize) {
            response.setStatus(400);
            return;
        }
        if ((!params.isMissingNode() && !params.isObject()) || initialize && !validInitialize(params)
                || McpSchema.METHOD_TOOLS_LIST.equals(method.textValue()) && params.has("cursor")) {
            if (notification) {
                response.setStatus(400);
            } else {
                rpcError(response, 200, id, ErrorCodes.INVALID_PARAMS, "Invalid params.");
            }
            return;
        }
        JsonNode arguments = JSON.createObjectNode();
        String methodName = method.textValue();
        Map<String, ?> sdkParams = Map.of();
        if (McpSchema.METHOD_TOOLS_CALL.equals(methodName)) {
            if (notification) {
                response.setStatus(400);
                return;
            }
            var name = params.path("name");
            if (!name.isTextual() || params.has("arguments") && !params.path("arguments").isObject()) {
                rpcError(response, 200, id, ErrorCodes.INVALID_PARAMS, "Invalid params.");
                return;
            }
            if (!caller.discoverable(name.textValue())) {
                rpcError(response, 200, id, ErrorCodes.INVALID_PARAMS, UNKNOWN_TOOL);
                return;
            }
            if (params.has("arguments")) {
                arguments = params.get("arguments");
            }
            sdkParams = Map.of("name", name.textValue());
        }
        var context = McpTransportContext.create(Map.of(CONTEXT, new Admitted(caller, authorization, arguments)));
        if (notification) {
            if (McpSchema.METHOD_NOTIFICATION_INITIALIZED.equals(methodName)) {
                transport.handler.handleNotification(context, new McpSchema.JSONRPCNotification("2.0", methodName, null)).block();
            }
            response.setStatus(202);
            return;
        }
        switch (methodName) {
            case McpSchema.METHOD_INITIALIZE -> sdkParams = Map.of("protocolVersion", PROTOCOL_VERSION,
                    "capabilities", Map.of(), "clientInfo", Map.of("name", "MCP client", "version", "1"));
            case McpSchema.METHOD_PING, McpSchema.METHOD_TOOLS_LIST, McpSchema.METHOD_TOOLS_CALL -> { }
            default -> {
                rpcError(response, 200, id, ErrorCodes.METHOD_NOT_FOUND, "Method not found.");
                return;
            }
        }
        var rpc = transport.handler.handleRequest(context,
                new McpSchema.JSONRPCRequest("2.0", methodName, 0, sdkParams)).block();
        if (rpc.error() != null) {
            rpcError(response, 200, id, ErrorCodes.INTERNAL_ERROR, "Internal error.");
            return;
        }
        sendJson(response, 200, SDK_JSON.writeValueAsString(Map.of("jsonrpc", "2.0",
                "id", id.isTextual() ? id.textValue() : id.bigIntegerValue(), "result", rpc.result())));
    }

    private static boolean validInitialize(JsonNode params) {
        return params.path("protocolVersion").isTextual() && params.path("capabilities").isObject()
                && params.at("/clientInfo/name").isTextual() && params.at("/clientInfo/version").isTextual();
    }

    private static boolean acceptsJsonAndSse(HttpServletRequest request) {
        try {
            var types = MediaType.parseMediaTypes(headers(request, "Accept")).stream()
                    .filter(type -> type.getQualityValue() > 0)
                    .map(type -> type.getType() + "/" + type.getSubtype()).collect(java.util.stream.Collectors.toSet());
            return types.containsAll(Set.of(MEDIA, "text/event-stream"));
        } catch (InvalidMediaTypeException invalid) {
            return false;
        }
    }

    private static boolean validContent(HttpServletRequest request) {
        var content = headers(request, "Content-Type");
        return headers(request, "Content-Encoding").isEmpty() && content.size() == 1 && content.getFirst()
                .matches("(?i)application/json(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?");
    }

    private static boolean validVersion(HttpServletRequest request, boolean allowMissing) {
        var versions = headers(request, VERSION);
        return allowMissing && versions.isEmpty() || versions.equals(List.of(PROTOCOL_VERSION));
    }

    private static List<String> headers(HttpServletRequest request, String name) {
        return Collections.list(request.getHeaders(name));
    }

    private void refuse(HttpServletResponse response, int status, String error) {
        response.setHeader("WWW-Authenticate", challenge + error);
        response.setStatus(status);
    }

    private static void methodNotAllowed(HttpServletResponse response, String allow) {
        response.setHeader("Allow", allow);
        response.setStatus(405);
    }

    private static void rpcError(HttpServletResponse response, int status, JsonNode id, int code, String detail) throws IOException {
        var error = JSON.createObjectNode().put("jsonrpc", "2.0");
        error.set("id", id);
        error.putObject("error").put("code", code).put("message", detail);
        sendJson(response, status, error.toString());
    }

    private static void sendJson(HttpServletResponse response, int status, String json) throws IOException {
        response.setStatus(status);
        response.setContentType(MEDIA);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json);
    }

    @Override
    public void destroy() {
        transport.close();
        super.destroy();
    }

    record Admitted(SecuredInvocation.Caller caller, List<String> authorization, JsonNode arguments) {
        @Override
        public String toString() {
            return "Admitted MCP request";
        }
    }

    private static final class PinnedTransport implements McpStatelessServerTransport {
        private McpStatelessServerHandler handler;

        @Override
        public void setMcpHandler(McpStatelessServerHandler handler) {
            this.handler = handler;
        }

        @Override
        public Mono<Void> closeGracefully() {
            return Mono.empty();
        }

        @Override
        public List<String> protocolVersions() {
            return List.of(PROTOCOL_VERSION);
        }
    }
}
