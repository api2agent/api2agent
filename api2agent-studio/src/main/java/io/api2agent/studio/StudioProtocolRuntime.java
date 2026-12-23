package io.api2agent.studio;

import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.Value;
import com.google.protobuf.util.JsonFormat;
import io.api2agent.a2a.A2aEndpoint;
import io.api2agent.mcp.McpEndpoint;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.security.SecuredInvocation;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.spec.McpSchema;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Comparator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.a2aproject.sdk.grpc.AgentCard;
import org.a2aproject.sdk.grpc.Message;
import org.a2aproject.sdk.grpc.Part;
import org.a2aproject.sdk.grpc.Role;
import org.a2aproject.sdk.grpc.SendMessageConfiguration;
import org.a2aproject.sdk.grpc.SendMessageRequest;
import org.a2aproject.sdk.grpc.SendMessageResponse;
import org.apache.catalina.ThreadBindingListener;
import org.apache.catalina.core.StandardContext;
import org.apache.catalina.startup.Tomcat;

final class StudioProtocolRuntime implements AutoCloseable {
    static final String CALLER = "studio-reader";
    private static final URI VERIFICATION_ORIGIN = URI.create("https://studio-verification.example");
    private static final String MCP_VERSION = "2025-11-25";
    private static final String A2A_VERSION = "1.0";
    private static final String JSON_MEDIA = "application/json";
    private static final String A2A_EXTENSIONS = "A2A-Extensions";
    private static final String PROTOCOL_ERROR = "PROTOCOL_ERROR";
    private static final int REQUEST_BYTES = 65_536;
    private static final int RESPONSE_BYTES = 1_048_576;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration EXCHANGE_TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern MCP_FAILURE = Pattern.compile("([A-Z_]{1,40})(?: \\(([1-5][0-9]{2})\\))?");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
    private static final JacksonMcpJsonMapper MCP_JSON = new JacksonMcpJsonMapper(
            tools.jackson.databind.json.JsonMapper.builder()
                    .enable(tools.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build());
    private static final JsonFormat.Parser A2A_JSON = JsonFormat.parser();
    private static final JsonFormat.Printer A2A_WIRE = JsonFormat.printer().omittingInsignificantWhitespace();
    private static final Base64.Encoder TOKEN_ENCODING = Base64.getUrlEncoder().withoutPadding();

    private final Set<String> protocols;
    private final String extension;
    private final Clock clock = Clock.systemUTC();
    private final KeyPair keys;
    private final Path directory;
    private final Tomcat tomcat = new Tomcat();
    private final URI loopback;
    private final URI origin;
    private final URI issuer;
    private final URI mcpResource;
    private final URI a2aResource;
    private final String certificate;
    private final HttpClient client;

    StudioProtocolRuntime(RestExecutor executor, Set<String> protocols) throws IOException {
        this(executor, protocols, false);
    }

    StudioProtocolRuntime(RestExecutor executor, Set<String> protocols, boolean sandboxPost) throws IOException {
        this(executor, protocols, sandboxPost, false);
    }

    StudioProtocolRuntime(RestExecutor executor, Set<String> protocols, boolean sandboxPost, boolean localHttps) throws IOException {
        this.protocols = protocols.stream().map(StudioProtocolRuntime::protocolName).collect(Collectors.toUnmodifiableSet());
        extension = sandboxPost ? A2aEndpoint.STUDIO_POST_EXTENSION : A2aEndpoint.EXTENSION;
        if (this.protocols.isEmpty() || !Set.of("mcp", "a2a").containsAll(this.protocols)) {
            throw new IOException("Unsupported verification protocol.");
        }
        keys = signingKeys();
        directory = Files.createTempDirectory("api2agent-studio-protocols-");
        try {
            tomcat.setBaseDir(directory.toString());
            tomcat.setPort(0);
            var connector = tomcat.getConnector();
            connector.setProperty("address", "127.0.0.1");
            connector.setProperty("connectionTimeout", Long.toString(EXCHANGE_TIMEOUT.toMillis()));
            connector.setProperty("maxThreads", "12");
            connector.setProperty("maxConnections", "32");
            certificate = localHttps ? LocalTls.configure(directory, connector) : null;
            tomcat.init();
            loopback = URI.create((localHttps ? "https" : "http") + "://127.0.0.1:" + connector.getLocalPort());
            origin = localHttps ? loopback : VERIFICATION_ORIGIN;
            issuer = origin.resolve("/issuer");
            mcpResource = origin.resolve(McpEndpoint.PATH);
            a2aResource = origin.resolve(A2aEndpoint.PATH);
            var context = tomcat.addContext("", directory.toString());
            context.setParentClassLoader(StudioProtocolRuntime.class.getClassLoader());
            if (context instanceof StandardContext standard) {
                var tomcatModule = StandardContext.class.getModule();
                standard.setClearReferencesThreadLocals(Thread.class.getModule().isOpen("java.lang", tomcatModule));
                standard.setClearReferencesRmiTargets(java.rmi.Remote.class.getModule().isOpen("sun.rmi.transport", tomcatModule));
            }
            context.setThreadBindingListener(new ThreadBindingListener() {
                @Override
                public void bind() {
                    Thread.currentThread().setContextClassLoader(StudioProtocolRuntime.class.getClassLoader());
                }

                @Override
                public void unbind() {}
            });
            if (this.protocols.contains("mcp")) {
                var mcp = new McpEndpoint(new McpEndpoint.Configuration(mcpResource, issuer, Set.of(), Set.of(),
                        Map.of(), REQUEST_BYTES, 4, CONNECT_TIMEOUT), invocation(mcpResource, executor));
                context.addServletContainerInitializer((classes, container) -> mcp.registration().onStartup(container), Set.of());
            }
            if (this.protocols.contains("a2a")) {
                var configuration = new A2aEndpoint.Configuration(a2aResource, issuer, Set.of(),
                        Map.of(), REQUEST_BYTES, 4, CONNECT_TIMEOUT);
                var secured = invocation(a2aResource, executor);
                var a2a = sandboxPost ? A2aEndpoint.forStudioPost(configuration, secured) : new A2aEndpoint(configuration, secured);
                context.addServletContainerInitializer((classes, container) -> a2a.registration().onStartup(container), Set.of());
            }
            tomcat.start();
            if (!context.getState().isAvailable() || connector.getLocalPort() < 1) {
                throw new IOException("Verification listener unavailable.");
            }
            var builder = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                    .proxy(HttpClient.Builder.NO_PROXY).followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(CONNECT_TIMEOUT);
            if (localHttps) builder.sslContext(LocalTls.trust(certificate));
            client = builder.build();
        } catch (Exception failure) {
            stopListener();
            throw new IOException("Unable to start the protocol verification listener.");
        }
    }

    ObjectNode inspect(String operation) throws IOException {
        var details = JSON.createObjectNode();
        try {
            if (protocols.contains("mcp")) {
                initializeMcp();
                var list = mcp(McpSchema.METHOD_TOOLS_LIST, null, true);
                var result = successful(list);
                var tools = MCP_JSON.readValue(result.toString(), McpSchema.ListToolsResult.class);
                if (!result.path("tools").isArray() || tools.nextCursor() != null) {
                    throw protocolError();
                }
                if (operation == null) {
                    details.set("mcp", result);
                } else {
                    result.path("tools").valueStream().filter(tool -> operation.equals(tool.path("name").textValue()))
                            .findFirst().ifPresent(tool -> details.set("mcp", tool));
                }
            }
            if (protocols.contains("a2a")) {
                details.set("a2a", agentCard());
                var catalog = send(a2aRequest(A2aEndpoint.CATALOG_PATH).GET().build());
                if (catalog.status() != 200 || !catalog.activated()
                        || !extension.equals(catalog.body().path("extension").textValue())
                        || !catalog.body().path("operations").isArray()) {
                    throw protocolError();
                }
                details.set("a2aCatalog", catalog.body());
            }
            return details;
        } catch (IOException | RuntimeException failure) {
            throw new IOException("Protocol inspection failed.");
        }
    }

    private ObjectNode sentInvocation;

    ObjectNode verify(String protocol, String operation, ObjectNode arguments) {
        String selected = protocolName(protocol);
        if (!protocols.contains(selected)) {
            return failed("UNSUPPORTED_PROTOCOL", null, null);
        }
        sentInvocation = null;
        ObjectNode result;
        try {
            result = switch (selected) {
                case "mcp" -> verifyMcp(operation, arguments);
                case "a2a" -> verifyA2a(operation, arguments);
                default -> throw protocolError();
            };
        } catch (IOException | RuntimeException failure) {
            result = failed(PROTOCOL_ERROR, null, null);
        }
        if (sentInvocation != null) result.set("requestPreview", sentInvocation);
        return result;
    }

    private ObjectNode verifyMcp(String operation, ObjectNode arguments) throws IOException {
        initializeMcp();
        var request = McpSchema.CallToolRequest.builder(operation).arguments(MCP_JSON, arguments.toString()).build();
        var reply = mcp(McpSchema.METHOD_TOOLS_CALL, request, true);
        var error = reply.body().path("error");
        if (!error.isMissingNode() || reply.status() != 200) {
            return rpcFailure(reply);
        }
        var result = successful(reply);
        if (result.path("isError").asBoolean(false)) {
            var text = result.at("/content/0/text").textValue();
            var failure = MCP_FAILURE.matcher(text == null ? "" : text);
            if (failure.matches()) {
                return failed(executionCode(failure.group(1)), reply.status(),
                        failure.group(2) == null ? null : Integer.valueOf(failure.group(2)));
            }
            return failed(PROTOCOL_ERROR, reply.status(), null);
        }
        var value = result.path("structuredContent");
        var text = result.at("/content/0/text").textValue();
        if (text == null || !value.equals(JSON.readTree(text))) {
            throw protocolError();
        }
        return passed(reply.status(), value);
    }

    private void initializeMcp() throws IOException {
        var clientInfo = McpSchema.Implementation.builder("api2agent-studio", "1").build();
        var request = McpSchema.InitializeRequest.builder(MCP_VERSION, McpSchema.ClientCapabilities.builder().build(),
                clientInfo).build();
        var reply = MCP_JSON.readValue(successful(mcp(McpSchema.METHOD_INITIALIZE, request, false)).toString(),
                McpSchema.InitializeResult.class);
        if (!MCP_VERSION.equals(reply.protocolVersion()) || reply.capabilities() == null || reply.capabilities().tools() == null) {
            throw protocolError();
        }
        var initialized = new McpSchema.JSONRPCNotification(McpSchema.METHOD_NOTIFICATION_INITIALIZED);
        var ack = send(post(mcpRequest(true), MCP_JSON.writeValueAsBytes(initialized)));
        if (ack.status() != 202 || !ack.body().isMissingNode()) {
            throw protocolError();
        }
    }

    private Reply mcp(String method, Object params, boolean negotiated) throws IOException {
        String id = UUID.randomUUID().toString();
        var request = new McpSchema.JSONRPCRequest(method, id, params);
        var bytes = MCP_JSON.writeValueAsBytes(request);
        if (McpSchema.METHOD_TOOLS_CALL.equals(method)) {
            sentInvocation = (ObjectNode) JSON.readTree(bytes);
            ((ObjectNode) sentInvocation.path("params")).put("arguments", "[values hidden]");
        }
        return rpc(post(mcpRequest(negotiated), bytes), id);
    }

    private HttpRequest.Builder mcpRequest(boolean negotiated) throws IOException {
        var request = request(McpEndpoint.PATH).header("Accept", JSON_MEDIA + ", text/event-stream")
                .header("Authorization", bearer(mcpResource));
        return negotiated ? request.header("MCP-Protocol-Version", MCP_VERSION) : request;
    }

    private ObjectNode verifyA2a(String operation, ObjectNode arguments) throws IOException {
        if (arguments.has("operation")) {
            return failed("INVALID_ARGUMENTS", null, null);
        }
        agentCard();
        String id = UUID.randomUUID().toString();
        var request = a2aInvocation(id, operation, arguments, extension);
        sentInvocation = request.deepCopy();
        ((ObjectNode) sentInvocation.at("/params/message/parts/0/data")).retain("operation");
        var reply = rpc(post(a2aRequest(A2aEndpoint.PATH), JSON.writeValueAsBytes(request)), id);
        if (reply.body().has("error") || reply.status() != 200) {
            return rpcFailure(reply);
        }
        if (!reply.activated()) {
            throw protocolError();
        }
        var result = successful(reply).deepCopy();
        if (!(result.at("/message/parts/0") instanceof ObjectNode part)) {
            throw protocolError();
        }
        var value = part.remove("data");
        var response = SendMessageResponse.newBuilder();
        A2A_JSON.merge(result.toString(), response);
        var received = response.getMessage();
        if (!response.hasMessage() || received.getRole() != Role.ROLE_AGENT || received.getMessageId().isBlank()
                || received.getContextId().isBlank() || !received.getExtensionsList().contains(extension)
                || received.getPartsCount() != 1 || !JSON_MEDIA.equals(received.getParts(0).getMediaType())) {
            throw protocolError();
        }
        return passed(reply.status(), value);
    }

    static ObjectNode a2aInvocation(String id, String operation, ObjectNode arguments, String extension) throws IOException {
        var message = Message.newBuilder().setMessageId(UUID.randomUUID().toString()).setRole(Role.ROLE_USER)
                .addExtensions(extension).addParts(Part.newBuilder().setMediaType(JSON_MEDIA));
        var typed = SendMessageRequest.newBuilder().setMessage(message)
                .setConfiguration(SendMessageConfiguration.newBuilder().addAcceptedOutputModes(JSON_MEDIA));
        var params = JSON.readTree(A2A_WIRE.print(typed));
        ((ObjectNode) params.at("/message/parts/0")).set("data", arguments.deepCopy().put("operation", operation));
        var request = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", id).put("method", "SendMessage");
        request.set("params", params);
        return request;
    }

    private JsonNode agentCard() throws IOException {
        var reply = send(request(A2aEndpoint.CARD_PATH).header("Accept", JSON_MEDIA).GET().build());
        if (reply.status() != 200 || !reply.body().isObject()) {
            throw protocolError();
        }
        var card = AgentCard.newBuilder();
        A2A_JSON.merge(reply.body().toString(), card);
        var interfaces = card.getSupportedInterfacesList();
        String catalog = origin.resolve(A2aEndpoint.CATALOG_PATH).toASCIIString();
        if (interfaces.size() != 1 || !"JSONRPC".equals(interfaces.getFirst().getProtocolBinding())
                || !A2A_VERSION.equals(interfaces.getFirst().getProtocolVersion())
                || !a2aResource.toASCIIString().equals(interfaces.getFirst().getUrl())
                || card.getCapabilities().getExtensionsList().stream().noneMatch(extension -> extension.getRequired()
                        && this.extension.equals(extension.getUri()) && catalog.equals(extension.getParams()
                        .getFieldsOrDefault("catalogUrl", Value.getDefaultInstance()).getStringValue()))) {
            throw protocolError();
        }
        return reply.body();
    }

    private HttpRequest.Builder a2aRequest(String path) throws IOException {
        return request(path).header("Accept", JSON_MEDIA).header("A2A-Version", A2A_VERSION)
                .header(A2A_EXTENSIONS, extension).header("Authorization", bearer(a2aResource));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(loopback.resolve(path)).timeout(EXCHANGE_TIMEOUT);
    }

    private static HttpRequest post(HttpRequest.Builder builder, byte[] bytes) throws IOException {
        if (bytes.length > REQUEST_BYTES) {
            throw protocolError();
        }
        return builder.header("Content-Type", JSON_MEDIA).POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build();
    }

    private Reply rpc(HttpRequest request, String id) throws IOException {
        var reply = send(request);
        var envelope = reply.body();
        if ((!envelope.isMissingNode() || reply.status() == 200)
                && (!"2.0".equals(envelope.path("jsonrpc").textValue()) || !id.equals(envelope.path("id").textValue())
                || envelope.has("result") == envelope.has("error"))) {
            throw protocolError();
        }
        return reply;
    }

    private Reply send(HttpRequest request) throws IOException {
        try {
            var response = boundedExchange(client, request);
            var empty = response.body().length == 0;
            if (!empty && response.headers().firstValue("Content-Type").stream().noneMatch(value ->
                    value.split(";", 2)[0].strip().equalsIgnoreCase(JSON_MEDIA))) {
                throw protocolError();
            }
            var body = empty ? JSON.missingNode() : JSON.readTree(response.body());
            if (body == null) {
                throw protocolError();
            }
            return new Reply(response.statusCode(), body, response.headers().firstValue(A2A_EXTENSIONS).filter(extension::equals).isPresent());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw protocolError();
        }
    }

    static HttpResponse<byte[]> boundedExchange(HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        var exchange = client.sendAsync(request, ignored ->
                HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), RESPONSE_BYTES));
        try {
            return exchange.get(EXCHANGE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            exchange.cancel(true);
            throw interrupted;
        } catch (ExecutionException | TimeoutException failed) {
            exchange.cancel(true);
            throw protocolError();
        }
    }

    private static JsonNode successful(Reply reply) throws IOException {
        var result = reply.body().path("result");
        if (reply.status() != 200 || !result.isObject()) {
            throw protocolError();
        }
        return result;
    }

    private static ObjectNode passed(int status, JsonNode value) throws IOException {
        if (value == null || !value.isObject() || value.size() != (value.has("body") ? 2 : 1)
                || !value.path("status").isIntegralNumber() || !value.path("status").canConvertToInt()
                || value.path("status").intValue() < 200 || value.path("status").intValue() >= 300) {
            throw protocolError();
        }
        var report = JSON.createObjectNode().put("status", "PASSED").put("httpStatus", status)
                .put("upstreamStatus", value.path("status").intValue());
        report.set("body", value);
        return report;
    }

    private static ObjectNode rpcFailure(Reply reply) {
        var error = reply.body().path("error");
        var outcome = error.at("/data/code").textValue();
        var upstream = error.at("/data/upstreamStatus");
        if (outcome != null) {
            return failed(executionCode(outcome), reply.status(), upstream.isIntegralNumber() && upstream.canConvertToInt()
                    && upstream.intValue() >= 100 && upstream.intValue() <= 599 ? upstream.intValue() : null);
        }
        String code = switch (reply.status()) {
            case 401 -> "AUTHENTICATION_REQUIRED";
            case 403 -> "ACCESS_DENIED";
            case 429 -> "RATE_LIMIT_EXCEEDED";
            default -> switch (error.path("code").asInt()) {
                case -32602 -> "Unknown tool".equals(error.path("message").textValue()) ? "ACCESS_DENIED" : "INVALID_ARGUMENTS";
                case -32004 -> "UNSUPPORTED_OPERATION";
                default -> PROTOCOL_ERROR;
            };
        };
        return failed(code, reply.status(), null);
    }

    private static String executionCode(String candidate) {
        try {
            return RestExecutor.Code.valueOf(candidate).name();
        } catch (IllegalArgumentException invalid) {
            return PROTOCOL_ERROR;
        }
    }

    private static ObjectNode failed(String code, Integer http, Integer upstream) {
        var report = JSON.createObjectNode().put("status", "FAILED").put("code", code);
        if (http != null) {
            report.put("httpStatus", http);
        }
        if (upstream != null) {
            report.put("upstreamStatus", upstream);
        }
        return report;
    }

    private SecuredInvocation invocation(URI audience, RestExecutor executor) {
        return new SecuredInvocation(new JwtCallerAuthentication(issuer, audience.toASCIIString(),
                (RSAPublicKey) keys.getPublic(), clock), executor);
    }

    private String bearer(URI audience) throws IOException {
        return bearer(audience, 60);
    }

    private String bearer(URI audience, long seconds) throws IOException {
        var header = JSON.createObjectNode().put("alg", "RS256").put("typ", "at+jwt");
        var claims = JSON.createObjectNode().put("iss", issuer.toASCIIString()).put("aud", audience.toASCIIString())
                .put("sub", CALLER).put("exp", clock.instant().plusSeconds(seconds).getEpochSecond());
        String payload = TOKEN_ENCODING.encodeToString(JSON.writeValueAsBytes(header))
                + "." + TOKEN_ENCODING.encodeToString(JSON.writeValueAsBytes(claims));
        try {
            var signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(keys.getPrivate());
            signature.update(payload.getBytes(StandardCharsets.US_ASCII));
            return "Bearer " + payload + "." + TOKEN_ENCODING.encodeToString(signature.sign());
        } catch (GeneralSecurityException failure) {
            throw protocolError();
        }
    }

    ObjectNode connection(long credentialSeconds) throws IOException {
        var details = JSON.createObjectNode();
        if (protocols.contains("a2a")) {
            details.put("agentCard", origin.resolve(A2aEndpoint.CARD_PATH).toASCIIString());
            details.put("a2a", a2aResource.toASCIIString());
            if (credentialSeconds > 0) details.put("a2aToken", bearer(a2aResource, credentialSeconds).substring("Bearer ".length()));
        }
        if (protocols.contains("mcp")) {
            details.put("mcp", mcpResource.toASCIIString());
            if (credentialSeconds > 0) details.put("mcpToken", bearer(mcpResource, credentialSeconds).substring("Bearer ".length()));
        }
        if (credentialSeconds > 0) details.put("certificate", certificate);
        return details;
    }

    private static KeyPair signingKeys() throws IOException {
        try {
            var generation = KeyPairGenerator.getInstance("RSA");
            generation.initialize(2048);
            return generation.generateKeyPair();
        } catch (GeneralSecurityException failure) {
            throw protocolError();
        }
    }

    private static String protocolName(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    private static IOException protocolError() {
        return new IOException("Invalid protocol verification exchange.");
    }

    @Override
    public void close() throws IOException {
        try {
            client.close();
        } finally {
            if (!stopListener()) {
                throw new IOException("Unable to close the protocol verification listener.");
            }
        }
    }

    private boolean stopListener() {
        boolean released = true;
        try {
            tomcat.stop();
        } catch (Exception failure) {
            released = false;
        }
        try {
            tomcat.destroy();
        } catch (Exception failure) {
            released = false;
        }
        try (var paths = Files.walk(directory)) {
            for (var path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException failure) {
            released = false;
        }
        return released;
    }

    private record Reply(int status, JsonNode body, boolean activated) {}
}
