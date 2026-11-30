package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class StudioCorrectiveContractTest {
    private static final String SOURCE = """
            openapi: 3.1.0
            info: {title: Inventory Control, version: '2.4'}
            servers: [{url: 'https://inventory.example'}]
            components:
              securitySchemes:
                storeKey: {type: apiKey, in: header, name: X-Store-Key}
            security: [{storeKey: []}]
            paths:
              /inventory/{id}:
                get:
                  operationId: getInventory
                  tags: [Inventory]
                  parameters:
                    - {name: id, in: path, required: true, schema: {type: string}}
                  responses:
                    '200':
                      description: Available units
                      content:
                        application/json:
                          schema:
                            type: object
                            required: [stock]
                            properties:
                              stock:
                                type: object
                                required: [quantity]
                                properties: {quantity: {type: integer, enum: [4]}}
              /download:
                get:
                  operationId: getExport
                  responses:
                    '200':
                      description: Download
                      content:
                        application/octet-stream:
                          schema: {type: string}
            """;

    @Test
    void displaysImportedMetadataAndRealCompatibilityCounts() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var state = imported(browser);
            assertEquals("Inventory Control", state.at("/source/title").textValue());
            assertEquals("2.4", state.at("/source/version").textValue());
            assertEquals("3.1.0", state.at("/source/openApiVersion").textValue());
            assertEquals("inventory.yaml", state.at("/source/label").textValue());
            assertEquals("FILE", state.at("/source/kind").textValue());
            assertTrue(state.at("/source/sha256").asText("").matches("[a-f0-9]{64}"));
            assertEquals(2, state.at("/source/counts/discovered").intValue());
            assertEquals(1, state.at("/source/counts/unsupported").intValue());
            assertTrue(state.path("reviews").isEmpty());
        }
    }

    @Test
    void importRejectsNonProvisionedSourceAndPreservesCurrentState() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var state = imported(browser);
            var denied = browser.request("POST", "/import", """
                    {"url":"https://127.0.0.1:65535/openapi.json"}
                    """, true);
            assertEquals(400, denied.statusCode());
            var error = JSON.readTree(denied.body());
            assertEquals("IMPORT_URL_NOT_APPROVED", error.path("code").asText());
            assertTrue(error.path("message").asText().contains("Upload a file"));
            assertFalse(denied.body().contains("127.0.0.1"));
            var current = browser.json("GET", "/state", null);
            assertEquals(state.path("source"), current.path("source"));
            assertEquals(state.path("operations"), current.path("operations"));
        }
    }

    @Test
    void explainsTheUnsupportedSwaggerVersionWithoutReplacingTheSource() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var state = imported(browser);
            var legacy = JSON.createObjectNode().put("filename", "legacy.json")
                    .put("source", "{\"swagger\":\"2.0\",\"info\":{\"title\":\"Inventory\",\"version\":\"1\"},\"paths\":{}}");
            var rejected = browser.request("POST", "/import", legacy.toString(), true);
            assertEquals(400, rejected.statusCode());
            var error = JSON.readTree(rejected.body());
            assertEquals("IMPORT_UNSUPPORTED_VERSION", error.path("code").asText());
            assertTrue(error.path("message").asText().contains("OpenAPI 3.0 or 3.1"));
            assertEquals(state.path("source"), browser.json("GET", "/state", null).path("source"));
        }
    }

    @Test
    void runsBothProtocolsForAnImportedProtectedApiWithoutContactingItsOrigin() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            imported(browser);
            browser.json("POST", "/wizard", """
                    {"mode":"MOCK","agentName":"Inventory Agent","protocols":["A2A","MCP"]}
                    """);
            assertEquals(400, browser.request("POST", "/review", selection(false), true).statusCode());
            browser.json("POST", "/review", selection(true));
            for (String protocol : Set.of("A2A", "MCP")) {
                var result = browser.json("POST", "/verify", """
                        {"operation":"getInventory","mode":"MOCK","protocol":"%s","confirmedLive":false,
                         "arguments":{"parameters":{"path":{"id":"in-stock"}}}}
                        """.formatted(protocol));
                assertEquals("PASSED", result.path("status").textValue(), result::toString);
                assertTrue(result.path("synthetic").booleanValue());
                assertEquals(4, result.at("/body/body/stock/quantity").intValue());
            }
        }
    }

    @Test
    void mocksAnImportedReadWithFormatsAndConstantsAcrossBothProtocols() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var source = JSON.createObjectNode().put("filename", "inventory.yaml").put("source", """
                    openapi: 3.1.0
                    info: {title: Inventory, version: '1'}
                    servers: [{url: 'https://inventory.example'}]
                    security: []
                    paths:
                      /inventory:
                        get:
                          operationId: inventory
                          responses:
                            '200':
                              description: Status
                              content:
                                application/json:
                                  schema:
                                    type: object
                                    required: [date, state]
                                    properties:
                                      date: {type: string, format: date}
                                      state: {type: string, const: ready}
                    """);
            var imported = browser.json("POST", "/import", source.toString());
            assertEquals(1, imported.at("/source/counts/supported").intValue());
            browser.json("POST", "/wizard", "{\"mode\":\"MOCK\",\"protocols\":[\"A2A\",\"MCP\"]}");
            browser.json("POST", "/review", """
                    {"operation":"inventory","serverUrl":"https://inventory.example","confirmedNoAuthentication":true,
                     "protocols":["A2A","MCP"],"resourcePath":"/inventory","argumentProfile":{},
                     "outputPointers":["/date","/state"],"peers":[],"liveAllowed":false,"excludedUnsupported":false}
                    """);
            for (String protocol : Set.of("A2A", "MCP")) {
                var result = browser.json("POST", "/verify", """
                        {"operation":"inventory","mode":"MOCK","protocol":"%s","confirmedLive":false,"arguments":{}}
                        """.formatted(protocol));
                assertEquals("PASSED", result.path("status").textValue(), result::toString);
                assertEquals("ready", result.at("/body/body/state").textValue());
                assertTrue(result.at("/body/body/date").asText().matches("\\d{4}-\\d{2}-\\d{2}"));
            }
        }
    }

    @Test
    void protocolChangesRevokeApprovalsAndBlockExportOfStaleReview() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            imported(browser);
            browser.json("POST", "/wizard", """
                    {"mode":"MOCK","agentName":"Inventory Agent","protocols":["A2A","MCP"]}
                    """);
            browser.json("POST", "/review", selection(true));
            assertEquals(200, browser.request("GET", "/configuration", null, false).statusCode());
            var state = browser.json("POST", "/wizard", """
                    {"protocols":["MCP"]}
                    """);
            assertEquals("MCP", state.at("/wizard/protocols/0").textValue());
            assertTrue(state.path("reviews").isEmpty());
            assertTrue(state.path("report").isEmpty());
            assertEquals(400, browser.request("GET", "/configuration", null, false).statusCode());
            assertEquals(403, browser.request("POST", "/reset", "{}", false).statusCode());
            assertTrue(browser.json("POST", "/reset", "{}").path("operations").isEmpty());
        }
    }

    @Test
    void directDeploymentRequestCannotBypassCurrentLiveEvidence() throws Exception {
        var exports = new AtomicInteger();
        var connections = new StudioConnections(Set.of(), Set.of(), java.util.Map.of());
        try (var studio = StudioServer.start(0, connections, false, (review, deployment) -> {
            exports.incrementAndGet();
            return new byte[0];
        }); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            imported(browser);
            browser.json("POST", "/wizard", "{\"mode\":\"MOCK\"}");
            browser.json("POST", "/review", selection(true));
            assertEquals(400, browser.request("POST", "/deployment", "{}", true).statusCode());
            assertEquals(0, exports.get());
        }
    }

    private static JsonNode imported(StudioHttpTest.Browser browser) throws Exception {
        return browser.json("POST", "/import", JSON.createObjectNode()
                .put("filename", "inventory.yaml").put("source", SOURCE).toString());
    }

    private static String selection(boolean excludesUnsupported) {
        return """
                {"operation":"getInventory","serverUrl":"https://inventory.example","securityAlternative":0,
                 "confirmedNoAuthentication":false,"protocols":["A2A","MCP"],"resourcePath":"/inventory/in-stock",
                 "argumentProfile":{},"outputPointers":["/stock/quantity"],"peers":[],"liveAllowed":false,
                 "excludedUnsupported":%b}
                """.formatted(excludesUnsupported);
    }
}
