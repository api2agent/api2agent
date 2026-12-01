package io.api2agent.mcp;

import com.fasterxml.jackson.databind.json.JsonMapper;
import io.api2agent.core.OperationCatalog.RequestBody;
import io.api2agent.core.OperationCatalog.Schema;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.security.SecuredInvocation;
import io.api2agent.transport.ReadSchemas;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class McpSandboxPostTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir Path directory;

    @Test
    void sandboxToolAdvertisesAnOptionalNullableBodyThroughTheSdk() throws Exception {
        var source = Files.writeString(directory.resolve("post.json"), """
                {"openapi":"3.0.3","info":{"title":"Sandbox","version":"1"},
                 "components":{"securitySchemes":{"bearer":{"type":"http","scheme":"bearer"}}},
                 "paths":{"/sample":{"post":{"operationId":"sample","security":[{"bearer":[]}],
                  "requestBody":{"content":{"application/json":{"schema":{"type":"string","nullable":true}}}},
                  "responses":{"200":{"description":"Accepted","content":{"application/json":{"schema":{"type":"object","properties":{"ok":{"type":"boolean"}}}}}}}}}}}
                """);
        var review = Files.writeString(directory.resolve("review.json"), """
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
        var keys = KeyPairGenerator.getInstance("RSA");
        keys.initialize(2048);
        var auth = new JwtCallerAuthentication(McpFixture.ISSUER, McpFixture.RESOURCE.toString(),
                (RSAPublicKey) keys.generateKeyPair().getPublic(), Clock.systemUTC());
        var tools = McpTools.reviewed(new SecuredInvocation(auth, executor), Map.of());
        assertEquals(1, tools.size());
        var tool = tools.getFirst().tool();
        assertEquals("sample", tool.name());
        var schema = JSON.readTree(McpEndpoint.SDK_JSON.writeValueAsString(tool.inputSchema()));
        assertEquals(JSON.readTree("{\"type\":[\"string\",\"null\"]}"), schema.at("/properties/body"));
        assertTrue(schema.path("required").isEmpty());
    }

    @Test
    void protocolSchemaPreservesTheEmptyJsonSchemaAndBodyPresence() throws Exception {
        var body = new RequestBody(false, "application/json",
                new Schema("https://spec.openapis.org/oas/3.1/dialect/base", "{}"));
        var operation = new RestExecutor.ToolOperation("sample", "POST", List.of(), body, List.of());
        var input = ReadSchemas.input(operation);
        assertEquals(JSON.readTree("{}"), input.at("/properties/body"));
        var schema = ReadSchemas.compile(input);
        assertTrue(ReadSchemas.accepts(schema, JSON.readTree("{}")));
        assertTrue(ReadSchemas.accepts(schema, JSON.readTree("{\"body\":null}")));
        assertFalse(ReadSchemas.accepts(schema, JSON.readTree("{\"unreviewed\":null}")));
    }

    @Test
    void protocolSchemaAppliesPostBodyRequestDirectionToNestedProperties() throws Exception {
        var body = new RequestBody(true, "application/json",
                new Schema("https://spec.openapis.org/oas/3.1/dialect/base", """
                        {"type":"array","items":{"type":"object","required":["id","name"],"properties":{
                          "id":{"type":"integer","readOnly":true},"name":{"type":"string"}}}}
                        """));
        var operation = new RestExecutor.ToolOperation("sample", "POST", List.of(), body, List.of());
        var input = ReadSchemas.input(operation);
        assertEquals(JSON.readTree("[\"name\"]"), input.at("/properties/body/items/required"));
        var schema = ReadSchemas.compile(input);
        assertTrue(ReadSchemas.accepts(schema, JSON.readTree("{\"body\":[{\"name\":\"sample\"}]}")));
        assertFalse(ReadSchemas.accepts(schema, JSON.readTree("{\"body\":[{\"id\":1,\"name\":\"sample\"}]}")));
    }
}
