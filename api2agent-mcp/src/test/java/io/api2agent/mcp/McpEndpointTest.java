package io.api2agent.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.Socket;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class McpEndpointTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String VERSION = "2025-11-25";
    private static final String INIT = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26",
             "capabilities":{},"clientInfo":{"name":"wire-test","version":"1"}}}
            """;
    private static final String LIST = """
            {"jsonrpc":"2.0","id":2,"method":"tools/list"}
            """;
    private static final String CALL = """
            {"jsonrpc":"2.0","id":"read","method":"tools/call","params":{"name":"%s","arguments":%s}}
            """;
    private final HttpClient client = HttpClient.newHttpClient();
    @TempDir Path directory;

    @Test
    void negotiatesAndListsOnlyToolsGrantedToTheCurrentSubject() throws Exception {
        try (var fixture = new McpFixture(directory, Set.of())) {
            var reader = fixture.bearer("reader");
            var initialized = send(post(fixture, reader, INIT, null).build());
            assertEquals(200, initialized.statusCode());
            assertTrue(initialized.headers().firstValue("Mcp-Session-Id").isEmpty());
            var result = JSON.readTree(initialized.body()).path("result");
            assertEquals(VERSION, result.path("protocolVersion").asText());
            assertEquals(JSON.readTree("{\"tools\":{}}"), result.path("capabilities"));
            var notification = send(post(fixture, reader,
                    "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", VERSION).build());
            assertEquals(202, notification.statusCode());
            assertEquals("", notification.body());
            var tools = result(fixture, reader, LIST).path("tools");
            assertEquals(1, tools.size());
            var tool = tools.get(0);
            assertEquals("getProduct", tool.path("name").asText());
            assertEquals("Read a product by ID.", tool.path("description").asText());
            assertEquals(0, tool.at("/inputSchema/properties/parameters/properties/query/properties/page/exclusiveMinimum").intValue());
            assertTrue(tool.at("/inputSchema/properties/parameters/properties/query/properties/page/minimum").isMissingNode());
            assertEquals(JSON.readTree("[\"parameters\"]"), tool.at("/inputSchema/required"));
            assertEquals(JSON.readTree("[\"path\"]"), tool.at("/inputSchema/properties/parameters/required"));
            assertEquals("hidden", result(fixture, fixture.bearer("other"), LIST).at("/tools/0/name").asText());
            assertTrue(result(fixture, fixture.bearer("outsider"), LIST).path("tools").isEmpty());
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    @Test
    void callsTheSharedExecutorAndReturnsOnlyTheApprovedOutput() throws Exception {
        try (var fixture = new McpFixture(directory, Set.of())) {
            var reader = fixture.bearer("reader");
            var response = result(fixture, reader, call("getProduct", "\"p-1\""));
            assertEquals(JSON.readTree("{\"status\":200,\"body\":{\"id\":\"p-1\",\"price\":null}}"),
                    response.path("structuredContent"));
            assertEquals(response.path("structuredContent"), JSON.readTree(response.at("/content/0/text").asText()));
            assertEquals(1, fixture.lookups.get());
            assertEquals(1, fixture.requests.get());
            assertEquals(1, fixture.validUpstreamHeaders.get());
            var empty = result(fixture, reader, call("getProduct", "\"empty\""));
            assertEquals(JSON.readTree("{\"status\":204}"), empty.path("structuredContent"));
            var error = result(fixture, reader, call("getProduct", "\"rejected\""));
            assertToolError(error, "UPSTREAM_AUTH_FAILED");
            assertTrue(error.at("/content/0/text").asText().contains("403"));
            assertEquals(3, fixture.lookups.get());
            assertEquals(3, fixture.requests.get());
        }
    }

    @Test
    void rejectsUnauthorizedAndInvalidRequestsBeforeAnUpstreamCall() throws Exception {
        try (var fixture = new McpFixture(directory, Set.of())) {
            var reader = fixture.bearer("reader");
            var missing = send(post(fixture, null, INIT, null).build());
            assertEquals(401, missing.statusCode());
            assertEquals("Bearer resource_metadata=\"https://agent.example/.well-known/oauth-protected-resource/mcp\"",
                    missing.headers().firstValue("WWW-Authenticate").orElseThrow());
            var bad = send(post(fixture, fixture.bearer("reader", "wrong", ""), INIT, null).build());
            assertEquals(401, bad.statusCode());
            assertTrue(bad.headers().firstValue("WWW-Authenticate").orElseThrow().contains("invalid_token"));
            assertEquals(403, send(post(fixture, reader, LIST, VERSION).header("Origin", "https://other.example").build()).statusCode());
            assertEquals(200, send(post(fixture, reader, LIST, VERSION).header("Origin", McpFixture.ORIGIN).build()).statusCode());
            assertEquals(400, send(post(fixture, reader, LIST, null).build()).statusCode());
            assertEquals(400, send(post(fixture, reader, LIST, "2025-03-26").build()).statusCode());
            assertEquals(413, send(post(fixture, reader, " ".repeat(4097), VERSION).build()).statusCode());
            assertEquals(-32700, message(fixture, reader, "{").at("/error/code").intValue());
            assertEquals(-32600, message(fixture, reader, "[]").at("/error/code").intValue());
            var invalid = message(fixture, reader, LIST.replace("2.0", "1.0"));
            assertEquals(-32600, invalid.at("/error/code").intValue());
            assertEquals(2, invalid.path("id").intValue());
            assertEquals(-32601, message(fixture, reader, LIST.replace("tools/list", "unknown/method")).at("/error/code").intValue());
            var largeId = new java.math.BigInteger("18446744073709551616");
            assertEquals(largeId, message(fixture, reader, LIST.replace("\"id\":2", "\"id\":" + largeId))
                    .path("id").bigIntegerValue());
            assertEquals(-32602, message(fixture, reader, CALL.formatted("getProduct", "[]")).at("/error/code").intValue());
            var hidden = message(fixture, reader, CALL.formatted("hidden", "{\"guess\":true}"));
            var unknown = message(fixture, reader, CALL.formatted("unknown", "{}"));
            assertEquals(-32602, hidden.at("/error/code").intValue());
            assertEquals(unknown.path("error"), hidden.path("error"));
            assertEquals("read", hidden.path("id").asText());
            assertToolError(result(fixture, reader, call("getProduct", "12")), "INVALID_ARGUMENTS");
            assertToolError(result(fixture, reader, call("getProduct", "\"p-2\"")), "ACCESS_DENIED");
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    @Test
    void boundsChunkedAndDeepRequests() throws Exception {
        try (var fixture = new McpFixture(directory, Set.of())) {
            var reader = fixture.bearer("reader");
            var unknownLength = HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[4097]));
            var chunked = send(post(fixture, reader, "", VERSION).POST(unknownLength).build());
            assertEquals(413, chunked.statusCode());
            var deep = CALL.formatted("getProduct", "{\"nested\":" + "[".repeat(42) + "0" + "]".repeat(42) + "}");
            assertEquals(-32700, message(fixture, reader, deep).at("/error/code").intValue());
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    @Test
    void timesOutAnIncompleteUploadBeforeDispatch() throws Exception {
        try (var fixture = new McpFixture(directory, Set.of());
                var socket = new Socket("127.0.0.1", fixture.endpoint.getPort())) {
            socket.setSoTimeout(10_000);
            String headers = String.join("\r\n", "POST /mcp HTTP/1.1", "Host: 127.0.0.1",
                    "Authorization: " + fixture.bearer("reader"), "Accept: application/json, text/event-stream",
                    "MCP-Protocol-Version: " + VERSION, "Content-Type: application/json", "Content-Length: 128",
                    "", "{");
            socket.getOutputStream().write(headers.getBytes(StandardCharsets.US_ASCII));
            var response = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            assertTrue(response.readLine().startsWith("HTTP/1.1 408"));
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    @Test
    void servesMetadataAndAppliesRequiredScopesOnAllMcpMethods() throws Exception {
        try (var fixture = new McpFixture(directory, Set.of("tools:read"))) {
            var metadata = send(HttpRequest.newBuilder(fixture.endpoint.resolve(McpEndpoint.METADATA_PATH)).GET().build());
            assertEquals(200, metadata.statusCode());
            var document = JSON.readTree(metadata.body());
            assertEquals(McpFixture.RESOURCE.toString(), document.path("resource").asText());
            assertEquals(McpFixture.ISSUER.toString(), document.at("/authorization_servers/0").asText());
            assertEquals("tools:read", document.at("/scopes_supported/0").asText());
            var reader = fixture.bearer("reader");
            var denied = send(post(fixture, reader, INIT, null).build());
            assertEquals(403, denied.statusCode());
            assertTrue(denied.headers().firstValue("WWW-Authenticate").orElseThrow().contains("insufficient_scope"));
            var allowed = fixture.bearer("reader", McpFixture.RESOURCE.toString(), "tools:read");
            for (String method : Set.of("GET", "DELETE")) {
                var request = HttpRequest.newBuilder(fixture.endpoint).method(method, HttpRequest.BodyPublishers.noBody());
                assertEquals(405, send(request.header("Authorization", allowed).build()).statusCode());
            }
        }
    }

    private JsonNode result(McpFixture fixture, String bearer, String request) throws Exception {
        var message = message(fixture, bearer, request);
        assertTrue(message.has("result"), message.toString());
        return message.path("result");
    }

    private JsonNode message(McpFixture fixture, String bearer, String request) throws Exception {
        var response = send(post(fixture, bearer, request, VERSION).build());
        assertEquals("private, no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        return JSON.readTree(response.body());
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest.Builder post(McpFixture fixture, String bearer, String body, String version) {
        var request = HttpRequest.newBuilder(fixture.endpoint).timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", bearer);
        }
        if (version != null) {
            request.header("MCP-Protocol-Version", version);
        }
        return request;
    }

    private static String call(String name, String id) {
        return CALL.formatted(name, "{\"parameters\":{\"path\":{\"id\":" + id + "}}}");
    }

    private static void assertToolError(JsonNode result, String code) {
        assertTrue(result.path("isError").asBoolean());
        assertTrue(result.at("/content/0/text").asText().contains(code));
        assertFalse(result.has("structuredContent"));
    }
}
