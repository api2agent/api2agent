package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.security.AdminBoundary;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.catalina.startup.Tomcat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class StudioHttpTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    @TempDir Path directory;

    @Test
    void productionBoundaryHidesStudioEvenIfItsServletIsMounted() throws Exception {
        var tomcat = new Tomcat();
        tomcat.setBaseDir(directory.toString());
        tomcat.setPort(0);
        var connector = tomcat.getConnector();
        connector.setProperty("address", "127.0.0.1");
        var context = tomcat.addContext("", directory.toString());
        var endpoint = new StudioEndpoint(AdminBoundary.production(), value -> List.of(), new StudioConnections(Set.of(), Set.of(), Map.of()));
        Tomcat.addServlet(context, "studio", endpoint);
        context.addServletMappingDecoded("/studio/*", "studio", false);
        tomcat.start();
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()) {
            var origin = URI.create("http://127.0.0.1:" + connector.getLocalPort());
            for (String path : List.of("/studio/", "/studio/api/state")) {
                var response = client.send(HttpRequest.newBuilder(origin.resolve(path)).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(404, response.statusCode());
                assertEquals("", response.body());
            }
        } finally {
            try {
                tomcat.stop();
            } finally {
                tomcat.destroy();
            }
        }
    }

    @Test
    void requiresReviewAndVerifiesBothProtocolsAgainstTheSyntheticUpstream() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new Browser(studio)) {
            assertEquals(401, browser.request("GET", "/state", null, false).statusCode());
            browser.login();
            var demo = browser.json("POST", "/demo", "{}");
            var product = demo.path("operations").valueStream().filter(item -> "getProduct".equals(item.path("operationId").textValue())).findFirst().orElseThrow();
            assertEquals(5, demo.at("/source/counts/discovered").intValue());
            assertEquals(400, browser.request("POST", "/verify", verify("MCP", "MOCK", false), true).statusCode());
            var reviewed = browser.json("POST", "/review", review(product.at("/serverOptions/0").asText()).replace("p-1", "123"));
            assertEquals(2, reviewed.path("report").size());
            assertTrue(reviewed.path("report").valueStream().allMatch(item -> item.path("mode").asText().equals("MOCK")));
            assertTrue(reviewed.path("report").valueStream().allMatch(item -> item.path("status").asText().equals("UNTESTED")));
            var inspect = browser.json("POST", "/inspect", "{\"operation\":\"getProduct\",\"mode\":\"MOCK\"}");
            assertTrue(inspect.has("mcp"));
            assertTrue(inspect.has("a2a"));
            assertEquals("getProduct", inspect.at("/a2aCatalog/operations/0/operationId").asText());
            for (String protocol : Set.of("MCP", "A2A")) {
                var result = browser.json("POST", "/verify", verify(protocol, "MOCK", false).replace("\"p-1\"", "123"));
                assertEquals("PASSED", result.path("status").asText(), result::toString);
                assertEquals(123, result.at("/body/body/id").intValue());
                assertTrue(result.at("/body/body/name").isMissingNode());
            }
            assertEquals(400, browser.request("POST", "/verify", verify("MCP", "LIVE", false), true).statusCode());
            assertEquals(400, browser.request("POST", "/verify", verify("MCP", "LIVE", true), true).statusCode());
            var config = browser.json("GET", "/configuration", null);
            assertTrue(config.path("digest").asText().matches("[a-f0-9]{64}"));
            assertFalse(config.toString().contains("memory:"));
        }
    }

    @Test
    void quickConverterBuildsAnInactiveReviewForOneProtocolAndSafeReads() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new Browser(studio)) {
            var landing = HttpRequest.newBuilder(studio.origin()).GET().build();
            var page = browser.http.send(landing, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, page.statusCode());
            assertTrue(page.body().contains("API2Agent Converter"));
            var payload = JSON.createObjectNode().put("filename", "health.yaml").put("protocol", "A2A").put("source", """
                    openapi: 3.1.0
                    info: {title: Health API, version: '1'}
                    servers: [{url: 'https://api.example.test/v1'}]
                    paths:
                      /health:
                        get:
                          operationId: getHealth
                          responses:
                            '200':
                              description: Health
                              content:
                                application/json:
                                  schema:
                                    type: object
                                    properties:
                                      status: {type: string}
                                      accessToken: {type: string}
                          security: []
                      /write:
                        post:
                          operationId: writeHealth
                          responses: {'204': {description: Written}}
                      /protected:
                        get:
                          operationId: getProtected
                          security: [{bearer: []}]
                          responses: {'204': {description: Protected}}
                    components:
                      securitySchemes:
                        bearer: {type: http, scheme: bearer}
                    """).toString();
            assertEquals(403, browser.request("POST", "/quick-convert", payload, false, "http://example.test").statusCode());
            var prepared = browser.request("POST", "/quick-convert", payload, false);
            assertEquals(200, prepared.statusCode(), prepared::body);
            var conversion = JSON.readTree(prepared.body());
            assertEquals(1, conversion.path("mappings").size());
            assertEquals(2, conversion.path("excluded").size());
            assertEquals("/v1/health", conversion.at("/mappings/0/path").asText());
            var review = JSON.readTree(java.util.Base64.getDecoder().decode(conversion.path("plan").asText()));
            assertFalse(review.at("/reviews/getHealth/liveAllowed").asBoolean(true));
            assertEquals(0, review.at("/reviews/getHealth/peers").size());
            assertEquals("A2A", review.at("/reviews/getHealth/protocols/0").asText());
            assertEquals(List.of("/status"), review.at("/reviews/getHealth/outputPointers").valueStream().map(JsonNode::asText).toList());
            assertFalse(review.has("source"));
            assertEquals(401, browser.request("GET", "/state", null, false).statusCode());
        }
    }

    @Test
    void limitsRepeatedConversionAttemptsBeforeParsingAndKeepsTheHomepageAvailable() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new Browser(studio)) {
            var request = "not a JSON body";
            assertEquals(400, browser.request("POST", "/quick-convert", request, false).statusCode());
            HttpResponse<String> limited = null;
            for (int index = 0; index < 60; index++) {
                var response = browser.request("POST", "/quick-convert", request, false);
                if (response.statusCode() == 429) {
                    limited = response;
                    break;
                }
                assertEquals(400, response.statusCode());
            }
            assertNotNull(limited);
            assertEquals("1", limited.headers().firstValue("Retry-After").orElseThrow());
            assertEquals("CONVERSION_LIMIT", JSON.readTree(limited.body()).path("code").asText());
            assertEquals(200, browser.http.send(HttpRequest.newBuilder(studio.origin()).GET().build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
        }
    }

    @Test
    void readAttemptReturnsTheSameResultAndCannotReplayAfterInvalidation() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new Browser(studio)) {
            browser.login();
            var demo = browser.json("POST", "/demo", "{}");
            var product = demo.path("operations").valueStream().filter(item -> "getProduct".equals(item.path("operationId").textValue()))
                    .findFirst().orElseThrow();
            browser.json("POST", "/review", review(product.at("/serverOptions/0").asText()).replace("p-1", "123"));
            var attempt = ((ObjectNode) JSON.readTree(verify("A2A", "MOCK", false).replace("\"p-1\"", "123")))
                    .put("attemptId", "bbaa1499-350f-4dcf-ae83-0a57b3264265");
            var first = browser.json("POST", "/verify", attempt.toString());
            assertEquals("PASSED", first.path("status").asText());
            assertEquals(first, browser.json("POST", "/verify", attempt.toString()));
            assertEquals(400, browser.request("POST", "/verify", attempt.deepCopy().put("protocol", "MCP").toString(), true).statusCode());
            assertEquals(400, browser.request("POST", "/verify", attempt.toString().replace("123", "124"), true).statusCode());
            browser.json("POST", "/invalidate-results", "{\"operation\":\"getProduct\"}");
            assertEquals(400, browser.request("POST", "/verify", attempt.toString(), true).statusCode());
            var state = browser.json("GET", "/state", null);
            assertTrue(state.path("report").valueStream().allMatch(item -> item.path("status").asText().equals("UNTESTED")));
        }
    }

    @Test
    void demoLauncherLoadsTheFixtureOnlyAfterAuthentication() throws Exception {
        var connections = new StudioConnections(Set.of(), Set.of(), Map.of());
        try (var studio = StudioServer.start(0, connections, true); var browser = new Browser(studio)) {
            assertEquals(401, browser.request("GET", "/state", null, false).statusCode());
            var state = JSON.readTree(browser.login().body());
            assertTrue(state.path("demo").booleanValue());
            assertEquals("Ecommerce Agent", state.at("/source/title").textValue());
            assertEquals(5, state.path("operations").size());
            assertTrue(state.path("reviews").isEmpty());
        }
    }

    @Test
    void enforcesLocalOriginCsrfAndSingleUseBootstrap() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new Browser(studio)) {
            var login = browser.login();
            var cookie = login.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict"));
            assertEquals("no-store", login.headers().firstValue("Cache-Control").orElseThrow());
            assertEquals(403, browser.request("POST", "/demo", "{}", false).statusCode());
            assertEquals(403, browser.request("POST", "/demo", "{}", true, "https://external.example").statusCode());
            try (var fresh = new Browser(studio)) {
                assertEquals(401, fresh.request("POST", "/session", browser.bootstrap, false).statusCode());
            }
            assertEquals(204, browser.request("DELETE", "/session", null, true).statusCode());
            assertEquals(401, browser.request("GET", "/state", null, false).statusCode());
        }
    }

    @Test
    void reviewRequiresConsentToPlaceAnApiKeyOutsideHeaders() throws Exception {
        try (var studio = StudioServer.start(0, Set.of(), Set.of()); var browser = new Browser(studio)) {
            browser.login();
            var source = """
                    {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
                     "servers":[{"url":"https://sandbox.example"}],
                     "components":{"securitySchemes":{"queryKey":{"type":"apiKey","in":"query","name":"key"}}},
                     "security":[{"queryKey":[]}],
                     "paths":{"/products/{id}":{"get":{"operationId":"getProduct",
                      "parameters":[{"name":"id","in":"path","required":true,"schema":{"type":"string"}}],
                      "responses":{"204":{"description":"No content"}}}}}}
                    """;
            browser.json("POST", "/import", JSON.createObjectNode().put("filename", "sandbox.json").put("source", source).toString());
            var selection = (ObjectNode) JSON.readTree(review("https://sandbox.example"));
            selection.put("securityAlternative", 0).put("confirmedNoAuthentication", false);
            assertEquals(400, browser.request("POST", "/review", selection.toString(), true).statusCode());
            selection.put("allowNonHeaderApiKeys", true);
            assertTrue(browser.json("POST", "/review", selection.toString())
                    .at("/reviews/getProduct/allowNonHeaderApiKeys").booleanValue());
        }
    }

    static String review(String server) {
        return """
                {"operation":"getProduct","serverUrl":"%s","confirmedNoAuthentication":true,
                 "protocols":["MCP","A2A"],"resourcePath":"/products/p-1","argumentProfile":{},
                 "outputPointers":["/id"],"peers":[],"liveAllowed":false}
                """.formatted(server);
    }

    static String verify(String protocol, String mode, boolean liveConfirmed) {
        return """
                {"operation":"getProduct","protocol":"%s","mode":"%s","confirmedLive":%b,
                 "arguments":{"parameters":{"path":{"id":"p-1"}}}}
                """.formatted(protocol, mode, liveConfirmed);
    }

    static final class Browser implements AutoCloseable {
        final StudioServer studio;
        final String bootstrap;
        final HttpClient http = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build();
        String csrf;
        String cookie;

        Browser(StudioServer studio) {
            this.studio = studio;
            bootstrap = JSON.createObjectNode().put("bootstrap", studio.launchUri().getFragment().substring("bootstrap=".length())).toString();
        }

        HttpResponse<String> login() throws Exception {
            var response = request("POST", "/session", bootstrap, false);
            assertEquals(200, response.statusCode());
            csrf = JSON.readTree(response.body()).path("csrf").asText();
            cookie = response.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
            return response;
        }

        JsonNode json(String method, String path, String body) throws Exception {
            var result = request(method, path, body, true);
            assertEquals(200, result.statusCode(), result::body);
            return JSON.readTree(result.body());
        }

        HttpResponse<String> request(String method, String path, String body, boolean guarded) throws Exception {
            return request(method, path, body, guarded, studio.origin().toString());
        }

        HttpResponse<String> request(String method, String path, String body, boolean guarded, String origin) throws Exception {
            return http.send(requestFor(method, path, body, guarded, origin), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<byte[]> download(String path) throws Exception {
            return download(path, "{}");
        }

        HttpResponse<byte[]> download(String path, String body) throws Exception {
            return http.send(requestFor("POST", path, body, true, studio.origin().toString()), HttpResponse.BodyHandlers.ofByteArray());
        }

        HttpResponse<byte[]> retrieveLocalPackage(String fetchSite) throws Exception {
            var request = HttpRequest.newBuilder(studio.origin().resolve("/studio/api/local-package"))
                    .header("Sec-Fetch-Site", fetchSite);
            if (cookie != null) {
                request.header("Cookie", cookie);
            }
            return http.send(request.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        private HttpRequest requestFor(String method, String path, String body, boolean guarded, String origin) {
            var request = HttpRequest.newBuilder(studio.origin().resolve("/studio/api" + path))
                    .header("Origin", origin).method(method, body == null
                            ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            if (body != null) {
                request.header("Content-Type", "application/json");
            }
            if (guarded) {
                request.header("X-Studio-CSRF", csrf);
            }
            if (cookie != null) {
                request.header("Cookie", cookie);
            }
            return request.build();
        }

        @Override
        public void close() {
            http.close();
        }
    }
}
