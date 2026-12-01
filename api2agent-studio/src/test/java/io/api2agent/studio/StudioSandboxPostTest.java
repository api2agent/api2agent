package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class StudioSandboxPostTest {
    @TempDir Path directory;

    @Test
    void showsAProvisionedPostAndRequiresAnIndividualSandboxReview() throws Exception {
        String address = "https://sandbox.example";
        var connections = connections(directory, address, "192.0.2.10");
        try (var studio = StudioServer.start(0, connections); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var imported = browser.json("POST", "/import", source(address).toString());
            assertEquals(address, imported.at("/operations/0/sandboxPostDestinations/0").asText());
            assertEquals("/fixture", imported.at("/operations/0/sandboxPostResources").get(address).get(0).asText());

            browser.json("POST", "/wizard", wizard(address, "production"));
            var proposed = review(address, "192.0.2.10");
            assertEquals(400, browser.request("POST", "/review", proposed.toString(), true).statusCode());

            browser.json("POST", "/wizard", wizard(address, "sandbox"));
            assertEquals(400, browser.request("POST", "/review", proposed.deepCopy().put("sandboxPost", false).toString(), true).statusCode());
            assertEquals(400, browser.request("POST", "/review", proposed.deepCopy().put("resourcePath", "/unapproved").toString(), true).statusCode());
            var reflected = proposed.deepCopy();
            reflected.putArray("outputPointers").add("/echo");
            assertEquals(400, browser.request("POST", "/review", reflected.toString(), true).statusCode());

            var approved = browser.json("POST", "/review", proposed.toString());
            assertTrue(approved.at("/reviews/submitFixture/sandboxPost").asBoolean());
            assertEquals(400, browser.request("GET", "/configuration", null, false).statusCode());
        }
    }

    static StudioConnections connections(Path directory, String address, String peer) throws Exception {
        var config = JSON.createObjectNode();
        config.putArray("business").addObject().put("address", address).putArray("peers").add(peer);
        config.putArray("sandboxPosts").addObject().put("operation", "submitFixture")
                .put("address", address).put("resourcePath", "/fixture");
        return StudioConnections.load(Files.writeString(directory.resolve("studio-sandbox.json"), config.toString()));
    }

    static ObjectNode source(String address) {
        return JSON.createObjectNode().put("filename", "sandbox-post.yaml").put("source", """
                openapi: 3.1.0
                info: {title: Sandbox fixture, version: '1'}
                servers: [{url: '%s'}]
                components:
                  securitySchemes:
                    serviceToken: {type: http, scheme: bearer}
                paths:
                  /fixture:
                    post:
                      operationId: submitFixture
                      security: [{serviceToken: []}]
                      requestBody:
                        content:
                          application/json:
                            schema: {}
                      responses:
                        '200':
                          description: Accepted
                          content:
                            application/json:
                              schema:
                                type: object
                                required: [ok, echo]
                                properties:
                                  ok: {type: boolean, const: true}
                                  echo: {}
                """.formatted(address));
    }

    static String wizard(String address, String environment) {
        return JSON.createObjectNode().put("mode", "LIVE").put("environment", environment).put("serverUrl", address)
                .put("destinationConfirmed", true).put("productionConfirmed", environment.equals("production")).toString();
    }

    static ObjectNode review(String address, String peer) {
        var input = JSON.createObjectNode().put("operation", "submitFixture").put("serverUrl", address)
                .put("securityAlternative", 0).put("resourcePath", "/fixture").put("liveAllowed", true).put("sandboxPost", true);
        input.putArray("protocols").add("A2A").add("MCP");
        input.putArray("outputPointers").add("/ok");
        input.putArray("peers").add(peer);
        input.putObject("argumentProfile");
        return input;
    }
}
