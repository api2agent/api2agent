package io.api2agent.studio;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class NativeJavaConversionTest {
    private static final String CUSTOMER = """
            {
              "openapi": "3.0.3",
              "info": {"title": "Customer API", "version": "1.0.0"},
              "servers": [{"url": "http://localhost:8081"}],
              "paths": {"/customers/{id}": {"get": {
                "operationId": "getCustomer",
                "summary": "Get customer by ID",
                "parameters": [
                  {"name": "id", "in": "path", "required": true, "schema": {"type": "integer"}}
                ],
                "responses": {"200": {"description": "Customer found"}}
              }}}
            }
            """;

    @Test
    void customerSpecGeneratesAnIndependentA2aApplication() throws Exception {
        var result = convert(CUSTOMER, "A2A");
        assertEquals("/customers/{id}", result.at("/mappings/0/path").asText());
        assertFalse(result.has("plan"));
        var code = result.path("javaSource").asText();
        assertTrue(code.contains("import org.a2aproject.sdk.grpc.AgentCard;"));
        assertTrue(code.contains("import org.a2aproject.sdk.grpc.SendMessageRequest;"));
        assertTrue(code.contains("@GetMapping(value = \"/.well-known/agent-card.json\""));
        assertTrue(code.contains("@PostMapping(value = \"/message:send\""));
        assertTrue(code.contains("case \"getCustomer\" -> client.get().uri(\"/customers/{id}\", arguments)"));
        assertTrue(code.contains("skill(\"getCustomer\", \"Get customer by ID\""));
        assertFalse(code.contains("ProcessBuilder"));
        assertFalse(code.contains("Base64"));
        var project = unzip(result.path("project").asText());
        assertEquals(code, project.get("src/main/java/example/agent/Agent.java"));
        assertTrue(project.get("pom.xml").contains("a2a-java-sdk-spec-grpc"));
        assertTrue(project.get("README.md").contains("mvn spring-boot:run"));
        var request = JSON.readTree(project.get("request.json"));
        assertEquals("getCustomer", request.at("/message/parts/0/data/operation").asText());
        assertTrue(request.at("/message/parts/0/data/arguments/id").isIntegralNumber());
    }

    @Test
    void nativeModeRestrictsUpstreamAndDoesNotAlterLauncherEligibility() throws Exception {
        assertFalse(convert(CUSTOMER.replace("localhost", "external.example"), "A2A").has("project"));
        assertFalse(convert(CUSTOMER.replace("localhost", "localhost.example"), "A2A").has("project"));
        assertFalse(convert(CUSTOMER.replace("\"get\"", "\"post\""), "A2A").has("project"));
        assertFalse(convert(CUSTOMER.replace("\"type\": \"integer\"", "\"type\": \"integer\", \"minimum\": 1"), "A2A")
                .has("project"));
        assertTrue(convert(CUSTOMER.replace("\"type\": \"integer\"", "\"type\": \"integer\", \"format\": \"int64\""),
                "A2A").has("project"));
        assertThrows(IllegalArgumentException.class, () -> convert(CUSTOMER, "MCP"));
        var launcher = QuickConversion.preview(JSON.createObjectNode().put("filename", "customer.json")
                .put("source", CUSTOMER).put("protocol", "A2A"));
        assertFalse(launcher.has("plan"));
        assertFalse(launcher.has("project"));
    }

    @Test
    void nativeModeFiltersSchemaFieldsAndRequiresAnonymousAccess() throws Exception {
        var json = CUSTOMER.replace("http://localhost:8081", "https://api.example.test/v1").replace(
                "\"200\": {\"description\": \"Customer found\"}", """
                "200": {"description": "Customer found", "content": {"application/json": {
                  "schema": {"type": "object", "properties": {
                    "name": {"type": "string"}, "accessToken": {"type": "string"},
                    "address": {"type": "object", "properties": {"city": {"type": "string"}}},
                    "numbers": {"type": "array", "items": {"type": "integer"}},
                    "display\\nname": {"type": "string"}
                  }}
                }}}
                """);
        var result = convert(json, "A2A");
        assertEquals("/v1/customers/{id}", result.at("/mappings/0/path").asText());
        var source = result.path("javaSource").asText();
        assertTrue(source.contains("case 200 -> new Output(false, Map.ofEntries("));
        assertTrue(source.contains("Map.entry(\"name\", \"string\")"));
        assertTrue(source.contains("Map.entry(\"display\\012name\", \"string\")"));
        assertFalse(source.contains("accessToken"));
        assertFalse(source.contains("Map.entry(\"numbers\""));
        var protectedSpec = json.replace("\"operationId\": \"getCustomer\",",
                "\"operationId\": \"getCustomer\", \"security\": [{\"bearer\": []}],")
                .replace("\"paths\":", """
                        "components": {"securitySchemes": {"bearer": {"type": "http", "scheme": "bearer"}}},
                        "paths":
                        """);
        assertEquals("Credentials required", convert(protectedSpec, "A2A").at("/excluded/0/reason").asText());
    }

    private static com.fasterxml.jackson.databind.JsonNode convert(String source, String protocol) throws Exception {
        return QuickConversion.preview(JSON.createObjectNode().put("filename", "customer.json")
                .put("source", source).put("protocol", protocol).put("format", "JAVA_A2A"));
    }

    private static Map<String, String> unzip(String base64) throws Exception {
        Map<String, String> result = new HashMap<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(base64)))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                result.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return result;
    }
}
