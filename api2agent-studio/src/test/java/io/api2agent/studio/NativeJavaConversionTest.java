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
    void everyVisibleTargetProvidesTheSelectedOperationInItsNativeProject() throws Exception {
        var source = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(CUSTOMER);
        source.withObject("/paths").putObject("/ping").putObject("get").put("operationId", "ping")
                .putObject("responses").putObject("204").put("description", "Available");
        var input = JSON.createObjectNode().put("filename", "source.json").put("source", source.toString())
                .put("operation", "getCustomer");
        for (var protocol : java.util.List.of("A2A", "MCP")) {
            for (var language : java.util.List.of("python", "java", "node", "go", "dotnet", "rust")) {
                input.put("language", language).put("protocol", protocol);
                if (protocol.equals("MCP") && java.util.Set.of("go", "dotnet", "rust").contains(language)) {
                    assertThrows(IllegalArgumentException.class, () -> QuickConversion.preview(input));
                    continue;
                }
                var result = QuickConversion.preview(input);
                assertEquals(2, result.path("mappings").size());
                assertFalse(result.has("plan"));
                var project = unzip(result.path("project").asText());
                var code = result.path("code").asText();
                assertEquals(code, project.get(result.path("file").asText()));
                assertTrue(code.contains("getCustomer") && code.contains("/customers/{id}"), language);
                assertFalse(code.contains("/ping"));
                assertTrue(code.lines().count() <= 100, language);
                assertTrue(project.containsKey("README.md") && project.containsKey("request.json"));
                project.values().forEach(content -> {
                    assertFalse(content.contains("api2agent.jar"));
                    assertFalse(content.contains("@@"));
                });
            }
        }
        input.put("protocol", "A2A").put("language", "java").put("operation", "ping");
        var changed = QuickConversion.preview(input).path("code").asText();
        assertTrue(changed.contains("/ping") && !changed.contains("getCustomer"));
        input.put("operation", "missing");
        assertThrows(IllegalArgumentException.class, () -> QuickConversion.preview(input));
    }

    @Test
    void convertsBoundedReadsOverBothSchemesAndSelectsJsonFromMixedMedia() throws Exception {
        var source = CUSTOMER.replace("http://localhost:8081", "http://orders.example.test/v2")
                .replace("\"type\": \"integer\"", """
                        "type": "integer", "format": "int64", "minimum": 4.0, "maximum": 1e1, "exclusiveMinimum": false
                        """)
                .replace("\"200\": {\"description\": \"Customer found\"}", """
                        "200": {"description": "Order found", "content": {
                          "application/xml": {"schema": {"type": "object", "properties": {"xmlOnly": {"type": "string"}}}},
                          "application/json": {"schema": {"type": "object", "xml": {"name": "Order"},
                            "properties": {"name": {"type": "string"}}}}
                        }},
                        "400": {"description": "Invalid order", "content": {
                          "application/xml": {"schema": {"type": "object"}}
                        }}
                        """);
        for (var scheme : java.util.List.of("http", "https")) {
            for (var protocol : java.util.List.of("A2A", "MCP")) {
                var input = JSON.createObjectNode().put("filename", "orders.json")
                        .put("source", source.replace("http://", scheme + "://"))
                        .put("protocol", protocol).put("language", "java");
                var result = QuickConversion.preview(input);
                assertEquals(scheme + "://orders.example.test/v2", result.path("server").asText());
                assertEquals("/v2/customers/{id}", result.at("/mappings/0/path").asText());
                var files = unzip(result.path("project").asText());
                assertTrue(files.get("README.md").contains("AGENT_UPSTREAM_PEERS"));
                assertEquals(scheme.equals("http"), files.get("README.md").contains("AGENT_ALLOW_REMOTE_HTTP"));
                var rest = files.get("src/main/java/example/agent/RestAccess.java");
                assertTrue(rest.contains("Map.entry(\"name\", \"string\")"));
                assertFalse(rest.contains("xmlOnly"));
                var request = JSON.readTree(files.get("request.json"));
                assertEquals(4, request.at(protocol.equals("A2A")
                        ? "/message/parts/0/data/arguments/id" : "/params/arguments/id").asInt());
            }
        }
        assertFalse(convert(source, "A2A").has("project"));
    }

    @Test
    void a2aUsesADecimalStringSampleForAPathRangeOutsideSafeJsonIntegers() throws Exception {
        var source = CUSTOMER.replace("\"type\": \"integer\"", """
                "type": "integer", "format": "int64", "minimum": 9007199254740992, "maximum": 9007199254741000
                """);
        var input = JSON.createObjectNode().put("filename", "customer.json").put("source", source)
                .put("language", "java").put("protocol", "A2A");
        var result = QuickConversion.preview(input);
        var request = JSON.readTree(unzip(result.path("project").asText()).get("request.json"));
        assertEquals("9007199254740992", request.at("/message/parts/0/data/arguments/id").textValue());
        var mcp = QuickConversion.preview(input.put("protocol", "MCP"));
        assertFalse(mcp.has("project"));
        assertEquals("MCP requires a safe JSON integer in the path range", mcp.at("/excluded/0/reason").asText());
    }

    @Test
    void csharpEscapesLineSeparatorsInDeclaredResponseFields() throws Exception {
        var source = CUSTOMER.replace("\"200\": {\"description\": \"Customer found\"}", """
                "200": {"description": "Customer", "content": {"application/json": {
                  "schema": {"type": "object", "properties": {"part\\u2028name": {"type": "string"}}}
                }}}
                """);
        var result = QuickConversion.preview(JSON.createObjectNode().put("filename", "customer.json")
                .put("source", source).put("protocol", "A2A").put("language", "dotnet"));
        var support = unzip(result.path("project").asText()).get("Support.cs");
        assertTrue(support.contains("part\\u2028name"));
        assertFalse(support.contains("part\u2028name"));
    }

    @Test
    void customerSpecGeneratesAnIndependentA2aApplication() throws Exception {
        var result = convert(CUSTOMER, "A2A");
        assertEquals("/customers/{id}", result.at("/mappings/0/path").asText());
        assertFalse(result.has("plan"));
        var code = result.path("javaSource").asText();
        assertTrue(code.contains("import org.a2aproject.sdk.grpc.AgentCard;"));
        assertTrue(unzip(result.path("project").asText()).get("src/main/java/example/agent/AgentProtocol.java")
                .contains("import org.a2aproject.sdk.grpc.SendMessageRequest;"));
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
        var source = unzip(result.path("project").asText()).get("src/main/java/example/agent/RestAccess.java");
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
