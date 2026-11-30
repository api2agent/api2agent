package io.api2agent.studio;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class StudioUnconstrainedSchemaTest {
    @Test
    void mocksAnOpaqueResponseRootAsStatusOnlyOverBothProtocols() throws Exception {
        for (String schema : List.of("{}", "{type: array, minItems: 2, uniqueItems: true}")) {
            verify(schema, "{\"status\":200}", false);
        }
    }

    @Test
    void mocksAReviewedParentWithoutExposingOpaqueChildrenOverEitherProtocol() throws Exception {
        verify("""
                {type: object, required: [ok, unknown, entries], properties: {
                 ok: {type: boolean}, unknown: {}, entries: {type: array, minItems: 2, uniqueItems: true}}}
                """.strip().replace("\n", " "), "{\"status\":200,\"body\":{\"ok\":true}}", true);
    }

    private static void verify(String schema, String expected, boolean hasBody) throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var source = JSON.createObjectNode().put("filename", "status.yaml").put("source", """
                    openapi: 3.1.0
                    info: {title: Sample API, version: '1'}
                    servers: [{url: 'https://inventory.example'}]
                    security: []
                    paths:
                      /status:
                        get:
                          operationId: sampleStatus
                          responses:
                            '200':
                              description: Status
                              content:
                                application/json:
                                  schema: %s
                    """.formatted(schema));
            var state = browser.json("POST", "/import", source.toString());
            assertEquals(1, state.at("/source/counts/supported").intValue(), state::toString);
            browser.json("POST", "/wizard", "{\"mode\":\"MOCK\",\"protocols\":[\"A2A\",\"MCP\"]}");
            browser.json("POST", "/review", """
                    {"operation":"sampleStatus","serverUrl":"https://inventory.example","confirmedNoAuthentication":true,
                     "protocols":["A2A","MCP"],"resourcePath":"/status","argumentProfile":{},
                     "outputPointers":["","/unknown","/entries"],"peers":[],"liveAllowed":false,"excludedUnsupported":false}
                    """);
            var inspection = browser.json("POST", "/inspect", """
                    {"operation":"sampleStatus","mode":"MOCK"}
                    """);
            var mcp = inspection.at("/mcp/outputSchema");
            var a2a = inspection.at("/a2aCatalog/operations/0/outputSchema");
            assertEquals(mcp, a2a);
            var body = mcp.at("/oneOf/0/properties/body");
            assertEquals(hasBody, body.isObject());
            if (hasBody) {
                assertEquals(JSON.readTree("{\"ok\":{\"type\":\"boolean\"}}"), body.path("properties"));
            } else {
                assertTrue(body.isMissingNode());
            }
            var expectedResult = JSON.readTree(expected);
            for (String protocol : List.of("A2A", "MCP")) {
                var result = browser.json("POST", "/verify", """
                        {"operation":"sampleStatus","mode":"MOCK","protocol":"%s","confirmedLive":false,"arguments":{}}
                        """.formatted(protocol));
                assertEquals("PASSED", result.path("status").textValue(), result::toString);
                assertEquals(expectedResult, result.path("body"));
            }
        }
    }
}
