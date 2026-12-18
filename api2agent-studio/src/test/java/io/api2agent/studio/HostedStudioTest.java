package io.api2agent.studio;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class HostedStudioTest {
    private static final String ORIGIN = "https://studio.api2agents.com";
    private final HttpClient client = HttpClient.newHttpClient();
    private URI base;

    @Test
    void isolatesVisitorImportsAndRejectsAdministrativeRequests() throws Exception {
        var stripe = new ProjectCheckout(true, (path, form, key) -> {
            assertEquals(ORIGIN + "/studio/payment?session_id={CHECKOUT_SESSION_ID}#payment-complete", form.get("success_url"));
            return JSON.createObjectNode().put("id", "cs_live_fixture").put("url", "https://checkout.stripe.com/example");
        });
        try (var server = StudioServer.hosted(0, stripe)) {
            base = server.origin().resolve("/studio/api/");
            assertEquals(403, post("session", "https://other.example", "", "", "{}").statusCode());
            var login = post("session", ORIGIN, "", "", "{}");
            assertEquals(200, login.statusCode());
            String cookie = login.headers().firstValue("Set-Cookie").orElseThrow();
            assertTrue(cookie.contains("Secure") && cookie.contains("HttpOnly") && cookie.contains("SameSite=Strict"));
            cookie = cookie.split(";")[0];
            String csrf = JSON.readTree(login.body()).get("csrf").asText();
            assertEquals(404, post("secret", ORIGIN, cookie, csrf, "{}").statusCode());
            assertEquals(404, post("local-start", ORIGIN, cookie, csrf, "{}").statusCode());
            assertEquals(403, post("import", ORIGIN, cookie, "incorrect", "{}").statusCode());
            var source = JSON.createObjectNode().put("filename", "example.yaml").put("source", """
                    openapi: 3.0.3
                    info: {title: Status, version: '1'}
                    servers: [{url: 'https://api.example.com'}]
                    paths:
                      /health:
                        get:
                          operationId: health
                          responses:
                            '204': {description: OK}
                    """);
            assertEquals(200, post("import", ORIGIN, cookie, csrf, source.toString()).statusCode());
            var other = post("session", ORIGIN, "", "", "{}");
            assertFalse(JSON.readTree(other.body()).has("source"));
            assertNotEquals(csrf, JSON.readTree(other.body()).get("csrf").asText());
            var order = JSON.createObjectNode().put("protocol", "A2A").put("language", "java")
                    .put("orderToken", "a".repeat(32));
            order.putArray("operations").add("health");
            assertEquals(200, post("project-checkout", ORIGIN, cookie, csrf, order.toString()).statusCode());
        }
    }

    private HttpResponse<String> post(String path, String origin, String cookie, String csrf, String body) throws Exception {
        var request = HttpRequest.newBuilder(base.resolve(path)).header("Origin", origin)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body));
        if (!cookie.isEmpty()) request.header("Cookie", cookie).header("X-Studio-CSRF", csrf);
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
}
