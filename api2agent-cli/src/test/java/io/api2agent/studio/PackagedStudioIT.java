package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PackagedStudioIT {
    @TempDir Path directory;

    @Test
    void discoversAndInvokesBothProtocolsThroughPackagedStudioHttp() throws Exception {
        var executable = Path.of(System.getProperty("api2agent.packaged.jar"));
        var classes = Path.of(PackagedStudioIT.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var transcript = directory.resolve("packaged-studio.log");
        var process = new ProcessBuilder(java.toString(), "-Dloader.path=" + classes, "-Dloader.main=" + Probe.class.getName(),
                "-cp", executable.toString(), "org.springframework.boot.loader.launch.PropertiesLauncher")
                .redirectErrorStream(true).redirectOutput(transcript.toFile()).start();
        try {
            assertTrue(process.waitFor(65, TimeUnit.SECONDS), "Packaged Studio HTTP verification timed out.");
            assertEquals(0, process.exitValue(), () -> readTranscript(transcript));
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private static String readTranscript(Path transcript) {
        try {
            return Files.readString(transcript);
        } catch (IOException failure) {
            return "The integration test transcript is unavailable.";
        }
    }

    public static final class Probe implements AutoCloseable {
        private static final JsonMapper JSON = JsonMapper.builder().build();
        private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(3)).build();
        private final URI origin;
        private String cookie;
        private String csrf;

        private Probe(URI origin) {
            this.origin = origin;
        }

        public static void main(String[] args) throws Exception {
            try (var studio = StudioServer.start(0, Set.of(), Set.of()); var probe = new Probe(studio.origin())) {
                probe.verify(studio.launchUri());
            }
        }

        private void verify(URI launch) throws Exception {
            verifyQuickConversion();
            var session = post("/session", JSON.createObjectNode().put("bootstrap", launch.getFragment().substring("bootstrap=".length())).toString());
            cookie = session.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
            csrf = JSON.readTree(session.body()).path("csrf").textValue();
            var source = json("/demo", "{}");
            var operation = source.path("operations").valueStream().filter(item -> "getProduct".equals(item.path("operationId").textValue()))
                    .findFirst().orElseThrow();
            json("/review", """
                    {"operation":"getProduct","serverUrl":"%s","confirmedNoAuthentication":true,
                     "protocols":["MCP","A2A"],"resourcePath":"/products/123",
                     "argumentProfile":{},"outputPointers":["/id"],"peers":[],"liveAllowed":false}
                    """.formatted(operation.at("/serverOptions/0").textValue()));
            json("/invalidate-results", """
                    {"operation":"getProduct","protocols":["MCP","A2A"]}
                    """);
            var discovery = json("/inspect", """
                    {"operation":"getProduct","mode":"MOCK"}
                    """);
            if (!"getProduct".equals(discovery.at("/mcp/name").textValue())
                    || !"getProduct".equals(discovery.at("/a2aCatalog/operations/0/operationId").textValue())) {
                throw new IOException("Packaged Studio did not discover the approved MCP tool and A2A operation.");
            }
            for (var protocol : List.of("A2A", "MCP")) {
                var result = json("/verify", """
                        {"operation":"getProduct","protocol":"%s","mode":"MOCK","confirmedLive":false,"attemptId":"%s",
                         "arguments":{"parameters":{"path":{"id":123}}}}
                        """.formatted(protocol, UUID.randomUUID()));
                if (!"PASSED".equals(result.path("status").textValue()) || result.at("/body/body/id").asInt() != 123) {
                    throw new IOException("Packaged Studio did not verify the " + protocol + " fixture.");
                }
            }
        }

        private void verifyQuickConversion() throws Exception {
            String source = """
                    {"openapi":"3.0.4","info":{"title":"Orders","version":"1"},"servers":[{"url":"/api/v3"}],
                     "paths":{"/orders":{"get":{"operationId":"listOrders","responses":{
                       "200":{"description":"OK","content":{"application/json":{"schema":{"type":"object"}}}},
                       "default":{"description":"Unexpected error"}}}}}}
                    """;
            for (var protocol : List.of("A2A", "MCP")) {
                var input = JSON.createObjectNode().put("source", source).put("filename", "orders.json")
                        .put("protocol", protocol).put("language", "java");
                var output = json("/quick-convert", input.toString());
                if (!output.path("originAtRuntime").asBoolean() || !output.path("project").isTextual()
                        || !output.path("code").asText().contains("/api/v3/orders")) {
                    throw new IOException("Packaged Studio failed to convert a pasted relative OpenAPI server.");
                }
            }
        }

        private JsonNode json(String path, String body) throws IOException, InterruptedException {
            return JSON.readTree(post(path, body).body());
        }

        private HttpResponse<String> post(String path, String body) throws IOException, InterruptedException {
            var request = HttpRequest.newBuilder(origin.resolve("/studio/api" + path)).timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json").header("Origin", origin.toString());
            if (cookie != null) {
                request.header("Cookie", cookie).header("X-Studio-CSRF", csrf);
            }
            HttpResponse<String> response;
            try {
                response = client.send(request.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            } catch (IOException disconnected) {
                throw new IOException(path + " interrupted the packaged Studio connection.", disconnected);
            }
            if (response.statusCode() != 200) {
                throw new IOException(path + " returned HTTP " + response.statusCode());
            }
            return response;
        }

        @Override
        public void close() {
            client.close();
        }
    }
}
