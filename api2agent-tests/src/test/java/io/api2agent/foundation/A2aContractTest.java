package io.api2agent.foundation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.util.JsonFormat;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.a2aproject.sdk.grpc.AgentCard;
import org.a2aproject.sdk.grpc.Role;
import org.a2aproject.sdk.grpc.SendMessageRequest;
import org.a2aproject.sdk.grpc.SendMessageResponse;
import org.a2aproject.sdk.grpc.utils.JSONRPCUtils;
import org.a2aproject.sdk.jsonrpc.common.json.JsonUtil;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class A2aContractTest {
    private static final String URI = "https://github.com/api2agent/api2agent/blob/main/docs/extensions/structured-invocation/v1.md";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static JsonNode reference() throws Exception {
        var file = Path.of("..", "docs", "specs", "006-a2a-adapter", "reference-1.0.json");
        return JSON.readTree(Files.readString(file));
    }

    @Test
    void cardDeclaresTheRequiredExtensionAndProtectsTheOperationCatalog() throws Exception {
        var reference = reference();
        var card = AgentCard.newBuilder();
        JsonFormat.parser().merge(reference.get("card").toString(), card);
        assertEquals(1, card.getSupportedInterfacesCount());
        assertEquals("JSONRPC", card.getSupportedInterfaces(0).getProtocolBinding());
        assertEquals("1.0", card.getSupportedInterfaces(0).getProtocolVersion());
        var extension = card.getCapabilities().getExtensions(0);
        assertEquals(URI, extension.getUri());
        assertTrue(extension.getRequired());
        assertEquals("https://agent.example/a2a/catalog", extension.getParams().getFieldsOrThrow("catalogUrl").getStringValue());
        assertEquals("Bearer", card.getSecuritySchemesOrThrow("caller").getHttpAuthSecurityScheme().getScheme());
        assertTrue(card.getSecurityRequirements(0).containsSchemes("caller"));
        assertFalse(card.getCapabilities().getStreaming());
        assertFalse(card.getCapabilities().getPushNotifications());
        assertFalse(card.getCapabilities().getExtendedAgentCard());
        assertEquals(List.of("application/json"), card.getDefaultInputModesList());
        assertEquals(List.of("application/json"), card.getDefaultOutputModesList());
        assertEquals("invoke-reviewed-read", card.getSkills(0).getId());
        assertFalse(reference.get("card").toString().contains("getProduct"));
    }

    @Test
    void exchangesMatchThePinnedMessageTypesAndTheDiscoveredSchemas() throws Exception {
        var reference = reference();
        var request = reference.get("request");
        assertEquals("SendMessage", request.get("method").textValue());
        var params = SendMessageRequest.newBuilder();
        JsonFormat.parser().merge(request.get("params").toString(), params);
        assertEquals(Role.ROLE_USER, params.getMessage().getRole());
        assertEquals(List.of(URI), params.getMessage().getExtensionsList());
        ObjectNode arguments = request.at("/params/message/parts/0/data").deepCopy();
        var operation = reference.at("/readerCatalog/operations/0");
        assertEquals(operation.path("operationId"), arguments.remove("operation"));
        var registry = SchemaRegistry.withDialect(Dialects.getDraft202012());
        var input = registry.getSchema(operation.get("inputSchema").toString(), InputFormat.JSON);
        assertTrue(input.validate(arguments.toString(), InputFormat.JSON).isEmpty());
        assertFalse(input.validate(reference.get("invalidArguments").toString(), InputFormat.JSON).isEmpty());
        var output = registry.getSchema(operation.get("outputSchema").toString(), InputFormat.JSON);
        for (var response : reference.get("successes")) {
            assertEquals(request.get("id"), response.get("id"));
            var result = SendMessageResponse.newBuilder();
            JsonFormat.parser().merge(response.get("result").toString(), result);
            assertTrue(result.hasMessage());
            assertEquals(Role.ROLE_AGENT, result.getMessage().getRole());
            assertFalse(result.getMessage().getContextId().isEmpty());
            assertEquals(List.of(URI), result.getMessage().getExtensionsList());
            assertTrue(output.validate(response.at("/result/message/parts/0/data").toString(), InputFormat.JSON).isEmpty());
        }
        assertFalse(output.validate("{\"status\":204,\"body\":null}", InputFormat.JSON).isEmpty());
        assertFalse(output.validate("{\"status\":200,\"body\":{\"id\":\"p-1\",\"private\":true}}", InputFormat.JSON).isEmpty());
    }

    @Test
    void jsonRpcClientReadsTheAdvertisedSecurityAndImmediateResponse() throws Exception {
        var reference = reference();
        var card = JsonUtil.fromJson(reference.get("card").toString(), org.a2aproject.sdk.spec.AgentCard.class);
        assertEquals(List.of(), card.securityRequirements().getFirst().schemes().get("caller"));
        var response = JSONRPCUtils.parseResponseBody(reference.at("/successes/0").toString(), "SendMessage");
        var message = assertInstanceOf(org.a2aproject.sdk.spec.Message.class, response.getResult());
        assertEquals(List.of(URI), message.extensions());
        assertEquals(URI, reference.at("/serviceHeaders/A2A-Extensions").textValue());
        assertEquals("1.0", reference.at("/serviceHeaders/A2A-Version").textValue());
        assertTrue(reference.at("/emptyCatalog/operations").isArray());
        assertTrue(reference.at("/emptyCatalog/operations").isEmpty());
        var activation = JSONRPCUtils.parseResponseBody(reference.get("missingExtension").toString(), "SendMessage").getError();
        assertEquals(-32008, activation.getCode());
        assertEquals("EXTENSION_SUPPORT_REQUIRED", activation.getDetails().get("reason"));
        var failure = JSONRPCUtils.parseResponseBody(reference.get("upstreamDenied").toString(), "SendMessage").getError();
        assertEquals(1002, failure.getCode());
        assertEquals("UPSTREAM_AUTH_FAILED", failure.getDetails().get("code"));
        assertEquals(403, ((Number) failure.getDetails().get("upstreamStatus")).intValue());
    }
}
