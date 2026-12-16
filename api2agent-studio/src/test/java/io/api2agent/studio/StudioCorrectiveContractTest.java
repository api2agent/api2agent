package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.rest.OutboundNetwork;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipInputStream;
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
    void requiresExactPaymentForTheSelectedProBundle() throws Exception {
        var stripeForm = new AtomicReference<Map<String, String>>();
        var status = new AtomicReference<>("unpaid");
        var cents = new AtomicInteger(500);
        var intentMetadata = new HashMap<String, String>();
        var stripe = new ProjectCheckout(false, (path, form, idempotencyKey) -> {
            if (path.equals("/checkout/sessions")) {
                stripeForm.set(form);
                assertNotNull(idempotencyKey);
                return JSON.createObjectNode().put("id", "cs_test_example")
                        .put("url", "https://checkout.stripe.com/c/pay/cs_test_example");
            }
            if (path.equals("/payment_intents/pi_fixture")) {
                form.forEach((name, value) -> intentMetadata.put(name.substring(9, name.length() - 1), value));
                var intent = JSON.createObjectNode().put("id", "pi_fixture");
                intent.set("metadata", JSON.valueToTree(intentMetadata));
                return intent;
            }
            assertEquals("/checkout/sessions/cs_test_example?expand[]=payment_intent.latest_charge", path);
            var checkout = JSON.createObjectNode().put("id", "cs_test_example").put("mode", "payment").put("status", "complete")
                    .put("livemode", false).put("amount_total", cents.get()).put("currency", "gbp")
                    .put("payment_status", status.get());
            var intent = checkout.putObject("payment_intent").put("id", "pi_fixture").put("status", "succeeded");
            intent.putObject("latest_charge").put("amount_refunded", 0);
            intent.set("metadata", JSON.valueToTree(intentMetadata));
            if (stripeForm.get() != null) checkout.putObject("metadata").put("project", stripeForm.get().get("metadata[project]"))
                    .put("order", stripeForm.get().get("metadata[order]"));
            return checkout;
        });
        var connections = new StudioConnections(Set.of(), Set.of(), Map.of());
        try (var studio = StudioServer.start(0, connections, false, null, null, null, stripe);
             var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            imported(browser);
            var request = JSON.createObjectNode().put("protocol", "A2A").put("language", "java")
                    .put("orderToken", "12345678123456781234567812345678");
            request.putArray("operations").add("getInventory");
            var receipt = browser.json("POST", "/project-checkout", request.toString());
            assertEquals("500", stripeForm.get().get("line_items[0][price_data][unit_amount]"));
            assertEquals("gbp", stripeForm.get().get("line_items[0][price_data][currency]"));
            assertEquals("card", stripeForm.get().get("allowed_payment_method_types[0]"));
            assertFalse(stripeForm.get().containsKey("payment_method_types[0]"));
            assertTrue(stripeForm.get().get("success_url").endsWith("/studio/payment?session_id={CHECKOUT_SESSION_ID}#payment-complete"));
            assertTrue(stripeForm.get().get("cancel_url").endsWith("/studio/payment#payment-cancelled"));
            request.put("sessionId", receipt.path("sessionId").asText());
            assertEquals(402, browser.request("POST", "/examples.zip", request.toString(), true).statusCode());
            status.set("paid");
            cents.set(499);
            assertEquals(402, browser.request("POST", "/examples.zip", request.toString(), true).statusCode());
            cents.set(500);
            assertEquals(402, browser.request("POST", "/examples.zip", request.deepCopy().put("language", "python").toString(), true).statusCode());
            assertEquals(402, browser.request("POST", "/examples.zip", request.deepCopy().put("protocol", "MCP").toString(), true).statusCode());
            var otherSelection = request.deepCopy();
            otherSelection.putArray("operations").add("getExport");
            assertEquals(402, browser.request("POST", "/examples.zip", otherSelection.toString(), true).statusCode());
            assertEquals(402, browser.request("POST", "/examples.zip", request.deepCopy()
                    .put("orderToken", "00000000000000000000000000000000").toString(), true).statusCode());
            var download = browser.download("/examples.zip", request.toString());
            assertEquals(200, download.statusCode());
            assertEquals("2", download.headers().firstValue("X-Project-Downloads-Remaining").orElseThrow());
            var files = new HashMap<String, String>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(download.body()))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            assertEquals(1, files.keySet().stream().filter(name -> name.endsWith("/request.json")).count());
            assertEquals("getInventory", JSON.readTree(files.get("operations.json")).at("/operations/0/operationId").asText());
            for (var remaining : List.of("1", "0")) {
                var repeat = browser.download("/examples.zip", request.toString());
                assertEquals(200, repeat.statusCode());
                assertEquals(remaining, repeat.headers().firstValue("X-Project-Downloads-Remaining").orElseThrow());
            }
            var exhausted = browser.request("POST", "/examples.zip", request.toString(), true);
            assertEquals(409, exhausted.statusCode());
            assertEquals("DOWNLOAD_LIMIT_REACHED", JSON.readTree(exhausted.body()).path("code").asText());
        }
    }

    @Test
    void permitsUnprovisionedLiveReviewAndExportsOnlyTheSetupTemplate() throws Exception {
        var connections = new StudioConnections(Set.of(), Set.of(), Map.of());
        try (var studio = StudioServer.start(0, connections, false, (review, deployment) -> {
            throw new AssertionError("An unverified review must not invoke the runnable deployment exporter.");
        }); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            imported(browser);
            var state = browser.json("POST", "/wizard", """
                    {"mode":"LIVE","environment":"production","serverUrl":"https://inventory.example",
                     "destinationConfirmed":true}
                    """);
            assertEquals("LIVE", state.at("/wizard/mode").asText());
            var review = (com.fasterxml.jackson.databind.node.ObjectNode) JSON.readTree(selection(true));
            review.put("liveAllowed", true);
            var invalidPeers = review.deepCopy();
            invalidPeers.putArray("peers").add("192.0.2.10");
            assertEquals(400, browser.request("POST", "/review", invalidPeers.toString(), true).statusCode());
            var reviewed = browser.json("POST", "/review", review.toString());
            assertTrue(reviewed.at("/reviews/getInventory/peers").isEmpty());
            assertFalse(reviewed.at("/localAgentAvailable").asBoolean());
            assertEquals(400, browser.request("POST", "/verify", """
                    {"operation":"getInventory","protocol":"A2A","mode":"LIVE","confirmedLive":true,"arguments":{}}
                    """, true).statusCode());
            assertEquals(400, browser.request("POST", "/deployment", "{\"publicOrigin\":\"https://agent.example\"}", true).statusCode());
            var template = browser.download("/deployment");
            assertEquals(200, template.statusCode());
            assertTrue(template.headers().firstValue("Content-Disposition").orElseThrow().contains("deployment-template.zip"));
            var files = new HashMap<String, String>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(template.body()))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            assertTrue(files.get("README.md").contains("Live verification is pending"));
            assertTrue(files.get("README.md").contains("REPLACE_ME"));
            assertTrue(JSON.readTree(files.get("review.json")).at("/reviews/getInventory/peers").isEmpty());
        }
    }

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
    void importRejectsNonPublicSourceAndPreservesCurrentState() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var state = imported(browser);
            var denied = browser.request("POST", "/import", """
                    {"url":"https://127.0.0.1:65535/openapi.json"}
                    """, true);
            assertEquals(400, denied.statusCode());
            var error = JSON.readTree(denied.body());
            assertEquals("IMPORT_URL_NOT_PUBLIC", error.path("code").asText());
            assertTrue(error.path("message").asText().contains("upload a file"));
            assertFalse(denied.body().contains("127.0.0.1"));
            var current = browser.json("GET", "/state", null);
            assertEquals(state.path("source"), current.path("source"));
            assertEquals(state.path("operations"), current.path("operations"));
        }
    }

    @Test
    void explainsImportPeerMismatchAndPreservesCurrentState() throws Exception {
        var source = new OutboundNetwork.Route(URI.create("https://192.0.2.16/openapi.json"), Set.of(InetAddress.ofLiteral("192.0.2.17")));
        var connections = new StudioConnections(Set.of(), Set.of(), java.util.Map.of(), Set.of(source), Set.of(), Set.of());
        try (var studio = StudioServer.start(0, connections); var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var state = imported(browser);
            var denied = browser.request("POST", "/import", "{\"url\":\"https://192.0.2.16/openapi.json\"}", true);
            assertEquals(400, denied.statusCode());
            var error = JSON.readTree(denied.body());
            assertEquals("IMPORT_PEERS_CHANGED", error.path("code").asText());
            assertTrue(error.path("message").asText().contains("reviewed HTTPS peers"));
            assertFalse(denied.body().contains("192.0.2."));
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
    void directDeploymentRequestCannotBypassCurrentVerificationEvidence() throws Exception {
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

    @Test
    void mockTemplateRequiresEveryReviewedOperationAndProtocolInMockMode() throws Exception {
        var route = new OutboundNetwork.Route(URI.create("https://inventory.example"), Set.of(InetAddress.ofLiteral("192.0.2.10")));
        var connections = new StudioConnections(Set.of(route), Set.of(), java.util.Map.of());
        try (var studio = StudioServer.start(0, connections, false, (review, deployment) -> fail("Mock must not use the production exporter"));
             var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var source = JSON.createObjectNode().put("filename", "inventory.yaml").put("source", SOURCE + """
                      /status:
                        get:
                          operationId: readStatus
                          security: []
                          responses: {'204': {description: No content}}
                    """);
            browser.json("POST", "/import", source.toString());
            browser.json("POST", "/wizard", "{\"mode\":\"MOCK\"}");
            browser.json("POST", "/review", selection(true));
            var state = browser.json("POST", "/review", """
                    {"operation":"readStatus","serverUrl":"https://inventory.example","confirmedNoAuthentication":true,
                     "protocols":["A2A","MCP"],"resourcePath":"/status","argumentProfile":{},"outputPointers":[],
                     "peers":[],"liveAllowed":false,"excludedUnsupported":true}
                    """);
            assertEquals(4, state.path("report").size());
            assertTrue(state.path("report").valueStream().allMatch(entry -> "MOCK".equals(entry.path("mode").asText())));
            assertEquals(400, browser.request("POST", "/verify", """
                    {"operation":"readStatus","protocol":"MCP","mode":"LIVE","confirmedLive":true,"arguments":{}}
                    """, true).statusCode());
            for (String protocol : Set.of("A2A", "MCP")) {
                var result = browser.json("POST", "/verify", """
                        {"operation":"getInventory","mode":"MOCK","protocol":"%s",
                         "arguments":{"parameters":{"path":{"id":"in-stock"}}}}
                        """.formatted(protocol));
                assertEquals("PASSED", result.path("status").asText(), result::toString);
            }
            assertEquals(400, browser.download("/deployment").statusCode());
            verifyMockStatus(browser, "MCP");
            assertEquals(400, browser.download("/deployment").statusCode());
            verifyMockStatus(browser, "A2A");
            var archive = browser.download("/deployment");
            assertEquals(200, archive.statusCode());
            assertTrue(archive.headers().firstValue("Content-Disposition").orElseThrow().contains("deployment-template.zip"));
            var files = new HashMap<String, String>();
            try (var zip = new ZipInputStream(new ByteArrayInputStream(archive.body()))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    files.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            assertEquals(Set.of("README.md", "review.json"), files.keySet());
            assertTrue(files.get("README.md").contains("synthetic"));
            assertEquals(browser.json("GET", "/configuration", null), JSON.readTree(files.get("review.json")));
            browser.json("POST", "/invalidate-results", "{\"operation\":\"readStatus\",\"protocols\":[\"MCP\"]}");
            assertEquals(400, browser.download("/deployment").statusCode());
            verifyMockStatus(browser, "MCP");
            assertEquals(200, browser.download("/deployment").statusCode());
            var live = browser.json("POST", "/wizard", """
                    {"mode":"LIVE","serverUrl":"https://inventory.example","destinationConfirmed":true}
                    """);
            assertTrue(live.path("reviews").isEmpty());
            assertTrue(live.path("report").isEmpty());
            assertEquals(400, browser.download("/deployment").statusCode());
        }
    }

    @Test
    void localDownloadPreparesAnArchiveForOneNativeSameOriginDownload() throws Exception {
        var route = new OutboundNetwork.Route(URI.create("https://inventory.example"), Set.of(InetAddress.ofLiteral("192.0.2.10")));
        var connections = new StudioConnections(Set.of(route), Set.of(), java.util.Map.of());
        var archives = new AtomicInteger();
        var archive = new byte[32_768];
        var launcher = new StudioLocalLauncher() {
            public StudioLocalAgent start(JsonNode review) {
                return fail("Downloading a package must not start the agent.");
            }

            public boolean canArchive() {
                return true;
            }

            public PackageFormat archive(JsonNode review, OutputStream output) throws IOException {
                output.write(archive);
                if (archives.incrementAndGet() == 1) {
                    throw new IOException("Synthetic archive failure");
                }
                return PackageFormat.WINDOWS_EXECUTABLE;
            }
        };
        try (var studio = StudioServer.start(0, connections, false, null, launcher);
             var browser = new StudioHttpTest.Browser(studio)) {
            browser.login();
            var source = JSON.createObjectNode().put("filename", "inventory.yaml").put("source", SOURCE + """
                      /status:
                        get:
                          operationId: readStatus
                          security: []
                          responses: {'204': {description: No content}}
                    """);
            browser.json("POST", "/import", source.toString());
            browser.json("POST", "/wizard", """
                    {"mode":"LIVE","serverUrl":"https://inventory.example","destinationConfirmed":true}
                    """);
            var reviewed = browser.json("POST", "/review", """
                    {"operation":"readStatus","serverUrl":"https://inventory.example","confirmedNoAuthentication":true,
                     "protocols":["A2A","MCP"],"resourcePath":"/status","argumentProfile":{},"outputPointers":[],
                     "peers":["192.0.2.10"],"liveAllowed":true,"excludedUnsupported":true}
                    """);
            assertTrue(reviewed.path("localPackageAvailable").asBoolean());
            assertEquals(404, browser.retrieveLocalPackage("same-origin").statusCode());
            assertEquals(403, browser.request("POST", "/local-package", "{}", false).statusCode());
            var failure = browser.download("/local-package");
            assertEquals(503, failure.statusCode());
            assertTrue(failure.headers().firstValue("Content-Disposition").isEmpty());
            assertEquals("LOCAL_PACKAGE_UNAVAILABLE", JSON.readTree(failure.body()).path("code").asText());
            var prepared = browser.download("/local-package");
            assertEquals(204, prepared.statusCode());
            assertEquals(0, prepared.body().length);
            assertEquals(403, browser.retrieveLocalPackage("same-site").statusCode());
            try (var other = new StudioHttpTest.Browser(studio)) {
                assertEquals(401, other.retrieveLocalPackage("same-origin").statusCode());
                other.cookie = "API2AGENT_STUDIO=" + StudioLogin.nonce();
                assertEquals(401, other.retrieveLocalPackage("same-origin").statusCode());
            }
            var success = browser.retrieveLocalPackage("same-origin");
            assertEquals(200, success.statusCode());
            assertEquals("attachment; filename=api2agent-local.exe", success.headers().firstValue("Content-Disposition").orElseThrow());
            assertEquals("application/octet-stream", success.headers().firstValue("Content-Type").orElseThrow());
            assertEquals(archive.length, success.headers().firstValueAsLong("Content-Length").orElseThrow());
            assertArrayEquals(archive, success.body());
            assertEquals(404, browser.retrieveLocalPackage("same-origin").statusCode());
            assertEquals(2, archives.get());
            var current = browser.json("GET", "/state", null);
            assertEquals(reviewed.path("reviews"), current.path("reviews"));
            assertEquals(reviewed.path("report"), current.path("report"));
        }
    }

    private static void verifyMockStatus(StudioHttpTest.Browser browser, String protocol) throws Exception {
        var result = browser.json("POST", "/verify", """
                {"operation":"readStatus","protocol":"%s","mode":"MOCK","arguments":{}}
                """.formatted(protocol));
        assertEquals("PASSED", result.path("status").asText(), result::toString);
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
