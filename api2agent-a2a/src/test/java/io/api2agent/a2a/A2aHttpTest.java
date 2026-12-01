package io.api2agent.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.security.SecuredInvocation;
import java.io.ByteArrayInputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class A2aHttpTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String URI = "https://github.com/api2agent/api2agent/blob/main/docs/extensions/structured-invocation/v1.md";
    private final HttpClient client = HttpClient.newHttpClient();
    @TempDir Path directory;

    @Test
    void cardIsPublicAndOnlyTheAuthenticatedCatalogDisclosesOperations() throws Exception {
        try (var fixture = new A2aFixture(directory)) {
            var card = client.send(HttpRequest.newBuilder(fixture.endpoint.resolve(A2aEndpoint.CARD_PATH)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, card.statusCode());
            var document = org.a2aproject.sdk.grpc.AgentCard.newBuilder();
            com.google.protobuf.util.JsonFormat.parser().merge(card.body(), document);
            assertEquals("https://agent.example/a2a", document.getSupportedInterfaces(0).getUrl());
            assertFalse(card.body().contains("getProduct"));
            assertFalse(card.body().contains("hidden"));
            var anonymous = client.send(HttpRequest.newBuilder(fixture.endpoint.resolve(A2aEndpoint.CATALOG_PATH)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(401, anonymous.statusCode());
            assertEquals("Bearer", anonymous.headers().firstValue("WWW-Authenticate").orElseThrow());
            var reader = send(request(fixture, A2aEndpoint.CATALOG_PATH, fixture.bearer("reader")).GET().build());
            assertEquals("getProduct", reader.at("/operations/0/operationId").asText());
            assertEquals(1, reader.path("operations").size());
            assertEquals("string", reader.at("/operations/0/inputSchema/properties/parameters/properties/path/properties/id/type").asText());
            var other = send(request(fixture, A2aEndpoint.CATALOG_PATH, fixture.bearer("other")).GET().build());
            assertEquals("hidden", other.at("/operations/0/operationId").asText());
            assertTrue(send(request(fixture, A2aEndpoint.CATALOG_PATH, fixture.bearer("outsider")).GET().build())
                    .path("operations").isEmpty());
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    @Test
    void sandboxCatalogExposesTheRequiredBodyOnlyToTheGrantedCaller() throws Exception {
        try (var fixture = new A2aFixture(directory)) {
            var source = Files.writeString(directory.resolve("post.json"), """
                    {"openapi":"3.0.3","info":{"title":"Sandbox","version":"1"},
                     "components":{"securitySchemes":{"bearer":{"type":"http","scheme":"bearer"}}},
                     "paths":{"/sample":{"post":{"operationId":"sample","security":[{"bearer":[]}],
                      "requestBody":{"required":true,"content":{"application/json":{"schema":{"type":"string","nullable":true}}}},
                      "responses":{"200":{"description":"Accepted","content":{"application/json":{"schema":{"type":"object","properties":{"ok":{"type":"boolean"}}}}}}}}}}}
                    """);
            var review = Files.writeString(directory.resolve("post-review.json"), """
                    {"version":1,"metadataReviewed":true,"operations":{"sample":
                      {"serverUrl":"https://sandbox.example","securityAlternative":0,"confirmedNoAuthentication":false}}}
                    """);
            var converter = new LocalOpenApiConverter();
            var artifact = converter.export(converter.inspect(source), review);
            var scope = new ReviewedResourceScope(Set.of(new ReviewedResourceScope.Grant("reader", "sample", "service", "/sample")));
            var binding = new RestExecutor.Binding(true, false, Set.of("reader"), Set.of("reader"), "service",
                    Map.of("bearer", "fixture:sample"), Set.of("/ok"), false);
            var executor = RestExecutor.forStudioPost(artifact, artifact.sha256(), Map.of("sample", binding),
                    RestExecutor.Limits.defaults(), scope, ignored -> fail("Discovery must not look up a credential"),
                    new OutboundNetwork(Set.of(), SSLContext.getDefault()), ignored -> {}, "sample", null);
            var auth = new JwtCallerAuthentication(A2aFixture.ISSUER, A2aFixture.RESOURCE.toString(),
                    (RSAPublicKey) fixture.key.getPublic(), Clock.systemUTC());
            var invocation = new SecuredInvocation(auth, executor);
            var reads = new A2aReads(invocation, Map.of(), A2aEndpoint.STUDIO_POST_EXTENSION);
            var header = List.of(fixture.bearer("reader"));
            var reader = invocation.authenticate(header);
            assertEquals(A2aEndpoint.STUDIO_POST_EXTENSION, reads.catalog(reader).path("extension").textValue());
            assertTrue(new A2aReads(invocation, Map.of(), A2aEndpoint.EXTENSION).catalog(reader).path("operations").isEmpty());
            var schema = reads.catalog(reader).at("/operations/0/inputSchema");
            assertEquals(JSON.readTree("[\"body\"]"), schema.path("required"));
            assertEquals(JSON.readTree("{\"type\":[\"string\",\"null\"]}"), schema.at("/properties/body"));
            var outsider = invocation.authenticate(List.of(fixture.bearer("outsider")));
            assertTrue(reads.catalog(outsider).path("operations").isEmpty());
            assertEquals(RestExecutor.Code.INVALID_ARGUMENTS,
                    reads.invoke(reader, header, "sample", JSON.createObjectNode()).code());
            assertEquals(RestExecutor.Code.ACCESS_DENIED,
                    reads.invoke(reader, header, "sample", JSON.createObjectNode().putNull("body")).code());
        }
    }

    @Test
    void directReadProjectsResultAndPreservesExplicitNullAndEmptyBodies() throws Exception {
        try (var fixture = new A2aFixture(directory)) {
            var bearer = fixture.bearer("reader");
            var result = rpc(fixture, bearer, call("getProduct", "\"p-1\""));
            var reply = result.at("/result/message");
            assertEquals("read", result.path("id").asText());
            assertEquals("ROLE_AGENT", reply.path("role").asText());
            assertFalse(reply.path("contextId").asText().isBlank());
            assertFalse(reply.has("taskId"));
            assertEquals(JSON.readTree("{\"status\":200,\"body\":{\"id\":\"p-1\",\"price\":null}}"),
                    reply.at("/parts/0/data"));
            assertEquals(JSON.readTree("{\"status\":204}"),
                    rpc(fixture, bearer, call("getProduct", "\"empty\"")).at("/result/message/parts/0/data"));
            assertEquals(JSON.readTree("{\"status\":200,\"body\":null}"),
                    rpc(fixture, bearer, call("getProduct", "\"null\"")).at("/result/message/parts/0/data"));
            var rejected = rpc(fixture, bearer, call("getProduct", "\"rejected\""));
            assertEquals(1002, rejected.at("/error/code").intValue());
            assertEquals("UPSTREAM_AUTH_FAILED", rejected.at("/error/data/code").asText());
            assertEquals(403, rejected.at("/error/data/upstreamStatus").intValue());
            assertEquals(4, fixture.lookups.get());
            assertEquals(4, fixture.requests.get());
            assertEquals(4, fixture.validUpstreamHeaders.get());
        }
    }

    @Test
    void rejectsNumbersThatWouldChangeValueInTheA2aDataModel() throws Exception {
        try (var fixture = new A2aFixture(directory)) {
            var bearer = fixture.bearer("precision");
            assertEquals(-32602, rpc(fixture, bearer, call("getNumber", "9007199254740993")).at("/error/code").intValue());
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
            assertEquals(204, rpc(fixture, bearer, call("getNumber", "9007199254740992"))
                    .at("/result/message/parts/0/data/status").intValue());
            var failure = rpc(fixture, fixture.bearer("reader"), call("getProduct", "\"imprecise\""));
            assertEquals("RESPONSE_SCHEMA_MISMATCH", failure.at("/error/data/code").asText());
            assertEquals(2, fixture.lookups.get());
            assertEquals(2, fixture.requests.get());
            assertEquals(RestExecutor.Code.INVALID_ARGUMENTS, fixture.audit.poll(3, TimeUnit.SECONDS).outcome());
            assertNull(fixture.audit.poll(3, TimeUnit.SECONDS).outcome());
            assertEquals(RestExecutor.Code.RESPONSE_SCHEMA_MISMATCH, fixture.audit.poll(3, TimeUnit.SECONDS).outcome());
        }
    }

    @Test
    void returnsADirectMessageRegardlessOfTaskReturnModeAndMapsLocalRateLimits() throws Exception {
        var limits = new RestExecutor.Limits(Duration.ofSeconds(2), Duration.ofSeconds(3), 4096, 4096, 4, 1);
        try (var fixture = new A2aFixture(directory, limits)) {
            var bearer = fixture.bearer("reader");
            var request = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(call("getProduct", "\"p-1\""));
            ((com.fasterxml.jackson.databind.node.ObjectNode) request.get("params")).putObject("configuration")
                    .put("returnImmediately", true);
            assertEquals(200, rpc(fixture, bearer, request.toString()).at("/result/message/parts/0/data/status").intValue());
            var denied = exchange(request(fixture, A2aEndpoint.PATH, bearer), request.toString());
            assertEquals(429, denied.statusCode());
            var error = JSON.readTree(denied.body()).path("error");
            assertEquals(1003, error.path("code").intValue());
            assertEquals("RATE_LIMIT_EXCEEDED", error.at("/data/code").asText());
            assertEquals(1, fixture.lookups.get());
            assertEquals(1, fixture.requests.get());
        }
    }

    @Test
    void unauthorizedAndMalformedMessagesNeverReachCredentialsOrUpstream() throws Exception {
        try (var fixture = new A2aFixture(directory)) {
            var bearer = fixture.bearer("reader");
            var valid = call("getProduct", "\"p-1\"");
            var wrong = fixture.bearer("reader", "wrong", "");
            assertEquals(401, exchange(request(fixture, A2aEndpoint.PATH, wrong), valid).statusCode());
            assertEquals(403, exchange(request(fixture, A2aEndpoint.PATH, bearer).header("Origin", "https://untrusted.example"), valid).statusCode());
            assertEquals(415, client.send(request(fixture, A2aEndpoint.PATH, bearer).header("Content-Type", "text/plain")
                    .POST(HttpRequest.BodyPublishers.ofString(valid)).build(), HttpResponse.BodyHandlers.ofString()).statusCode());
            for (var body : new String[]{call("hidden", "\"p-1\""), call("missing", "\"p-1\""), call("getProduct", "\"p-2\"")}) {
                var response = exchange(request(fixture, A2aEndpoint.PATH, bearer), body);
                assertEquals(403, response.statusCode());
                assertEquals(1001, JSON.readTree(response.body()).at("/error/code").intValue());
            }
            for (int denied = 0; denied < 2; denied++) {
                var event = fixture.audit.poll(3, TimeUnit.SECONDS);
                assertEquals(RestExecutor.Code.ACCESS_DENIED, event.outcome());
                assertNull(event.operation());
                assertTrue(event.actor().matches("[0-9a-f]{32}"));
            }
            assertEquals(-32602, rpc(fixture, bearer, call("getProduct", "9007199254740993")).at("/error/code").intValue());
            assertEquals(-32700, rpc(fixture, bearer, "{").at("/error/code").intValue());
            assertEquals(-32600, rpc(fixture, bearer, "[]").at("/error/code").intValue());
            var noActivation = HttpRequest.newBuilder(fixture.endpoint).header("Authorization", bearer).header("A2A-Version", "1.0");
            var missing = JSON.readTree(exchange(noActivation, valid).body());
            assertEquals(-32008, missing.at("/error/code").intValue());
            assertEquals("EXTENSION_SUPPORT_REQUIRED", missing.at("/error/data/0/reason").asText());
            var old = HttpRequest.newBuilder(fixture.endpoint).header("Authorization", bearer).header("A2A-Version", "0.3");
            assertEquals(-32009, JSON.readTree(exchange(old, valid).body()).at("/error/code").intValue());
            var oversized = HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(new byte[4097]));
            assertEquals(413, client.send(request(fixture, A2aEndpoint.PATH, bearer).header("Content-Type", "application/json")
                    .POST(oversized).build(), HttpResponse.BodyHandlers.ofString()).statusCode());
            var notification = exchange(request(fixture, A2aEndpoint.PATH, bearer), valid.replace("\"id\":\"read\",", ""));
            assertEquals(204, notification.statusCode());
            assertEquals("", notification.body());
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    @Test
    void respondsToTaskAndCapabilityRequestsWithoutCreatingState() throws Exception {
        try (var fixture = new A2aFixture(directory)) {
            var bearer = fixture.bearer("reader");
            assertEquals(-32001, rpc(fixture, bearer, method("GetTask", "{\"id\":\"missing\"}")).at("/error/code").intValue());
            assertEquals(-32004, rpc(fixture, bearer, method("GetExtendedAgentCard", "{}")).at("/error/code").intValue());
            assertEquals(-32003, rpc(fixture, bearer, method("ListTaskPushNotificationConfigs", "{}")).at("/error/code").intValue());
            assertEquals(-32601, rpc(fixture, bearer, method("message/send", "{}")).at("/error/code").intValue());
            var list = rpc(fixture, bearer, method("ListTasks", "{\"pageSize\":2}")).path("result");
            assertEquals(JSON.readTree("{\"tasks\":[],\"nextPageToken\":\"\",\"pageSize\":2,\"totalSize\":0}"), list);
            var text = method("SendMessage", """
                    {"message":{"role":"ROLE_USER","messageId":"msg-1","extensions":["%s"],"parts":[{"text":"Read p-1"}]}}
                    """.formatted(URI));
            assertEquals(-32005, rpc(fixture, bearer, text).at("/error/code").intValue());
            assertEquals(0, fixture.lookups.get());
            assertEquals(0, fixture.requests.get());
        }
    }

    private HttpRequest.Builder request(A2aFixture fixture, String path, String bearer) {
        return HttpRequest.newBuilder(fixture.endpoint.resolve(path)).timeout(Duration.ofSeconds(10))
                .header("Authorization", bearer).header("A2A-Version", "1.0").header("A2A-Extensions", URI);
    }

    private HttpResponse<String> exchange(HttpRequest.Builder request, String body) throws Exception {
        return client.send(request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode send(HttpRequest request) throws Exception {
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertEquals("private, no-store", response.headers().firstValue("Cache-Control").orElseThrow());
        return JSON.readTree(response.body());
    }

    private JsonNode rpc(A2aFixture fixture, String bearer, String body) throws Exception {
        var response = exchange(request(fixture, A2aEndpoint.PATH, bearer), body);
        return JSON.readTree(response.body());
    }

    private static String method(String method, String params) {
        return "{\"jsonrpc\":\"2.0\",\"id\":\"read\",\"method\":\"" + method + "\",\"params\":" + params + "}";
    }

    private static String call(String operation, String id) {
        return method("SendMessage", """
                {"message":{"messageId":"msg-1","role":"ROLE_USER","extensions":["%s"],
                 "parts":[{"mediaType":"application/json","data":{"operation":"%s","parameters":{"path":{"id":%s}}}}]}}
                """.formatted(URI, operation, id));
    }
}
