package io.api2agent.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.a2a.A2aEndpoint;
import io.api2agent.mcp.McpEndpoint;
import io.api2agent.openapi.CatalogArtifact;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DeploymentRuntimeTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String ORIGIN = "https://agent.example.test";
    private static final String ISSUER = "https://identity.example.test";
    private static final String SERVER = "https://catalog.example.test";
    @TempDir Path secrets;
    private ObjectNode config;
    private ObjectNode policy;
    private ObjectNode operation;
    private CatalogArtifact artifact;
    private KeyPair keys;

    @BeforeEach
    void reviewedDeployment() throws Exception {
        keys = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        config = JSON.createObjectNode().put("version", 1).put("publicOrigin", ORIGIN).put("issuer", ISSUER)
                .put("publicKeyPem", "-----BEGIN PUBLIC KEY-----\n"
                        + Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----")
                .put("runtimeImage", "registry.example.test/api2agent@sha256:" + "0".repeat(64));
        config.putArray("requiredMcpScopes");
        config.putArray("tokenRoutes");
        config.putObject("oauthClients");
        policy = JSON.createObjectNode().put("version", 1);
        var settings = policy.putObject("operations").putObject("listProducts").put("serverUrl", SERVER)
                .put("resourcePath", "/products").put("allowNonHeaderApiKeys", false).put("serviceIdentity", "product-reader");
        settings.putArray("protocols").add("MCP");
        settings.putObject("argumentProfile");
        settings.putArray("outputPointers");
        settings.putArray("peers").add("192.0.2.1");
        settings.putArray("subjects").add("reviewer");
        settings.putObject("credentials");
        var document = JSON.createObjectNode().put("modelVersion", 2).put("openApiVersion", "3.1.0")
                .put("deploymentPolicy", "REVIEW_REQUIRED");
        operation = document.putArray("operations").addObject().put("operationId", "listProducts")
                .put("method", "GET").put("pathTemplate", "/products").put("serverUrl", SERVER);
        operation.putArray("parameters");
        operation.putArray("responses").addObject().put("status", 204);
        var auth = operation.putObject("authentication").put("noAuthentication", true).put("sourceSecurityDeclared", false);
        auth.putObject("schemes");
        auth.putObject("scopes");
        artifact = artifact(document);
    }

    @Test
    void productionListenerServesHealthAndProtocolsWithoutStudio() throws Exception {
        var runtime = DeploymentRuntime.prepare(config, policy, artifact, secrets);
        try (var server = runtime.start("127.0.0.1", 0); var client = HttpClient.newHttpClient()) {
            var origin = URI.create("http://127.0.0.1:" + server.port());
            assertEquals(200, get(client, origin.resolve("/healthz")).statusCode());
            assertEquals(404, get(client, origin.resolve("/studio/")).statusCode());
            var card = get(client, origin.resolve("/.well-known/agent-card.json"));
            assertEquals(200, card.statusCode());
            assertEquals(ORIGIN + "/a2a", JSON.readTree(card.body()).at("/supportedInterfaces/0/url").textValue());
            var metadata = get(client, origin.resolve("/.well-known/oauth-protected-resource/mcp"));
            assertEquals(200, metadata.statusCode());
            assertEquals(ORIGIN + "/mcp", JSON.readTree(metadata.body()).path("resource").textValue());
            assertEquals(401, get(client, origin.resolve("/mcp")).statusCode());
        }
    }

    @Test
    void rejectsReviewThatDoesNotApplyToOperation() {
        ((ObjectNode) policy.at("/operations/listProducts")).put("resourcePath", "/unrelated");
        assertThrows(IllegalArgumentException.class, () -> DeploymentRuntime.validate(config, policy, artifact));
    }

    @Test
    void requiresReadableReferencedSecretBeforeListening() throws Exception {
        var auth = (ObjectNode) operation.path("authentication");
        auth.put("noAuthentication", false).put("sourceSecurityDeclared", true);
        ((ObjectNode) auth.path("schemes")).putObject("key").put("type", "apiKey").put("location", "header")
                .put("name", "X-Product-Key");
        ((ObjectNode) auth.path("scopes")).putArray("key");
        ((ObjectNode) policy.at("/operations/listProducts/credentials")).put("key", "file:product_key");
        var document = (ObjectNode) JSON.readTree(artifact.canonicalJson());
        document.putArray("operations").add(operation);
        var reviewed = artifact(document);
        DeploymentRuntime.validate(config, policy, reviewed);
        assertThrows(DeploymentRuntime.CredentialsUnavailable.class, () -> DeploymentRuntime.prepare(config, policy, reviewed, secrets));
        Files.writeString(secrets.resolve("product_key"), "synthetic-test-value");
        DeploymentRuntime.prepare(config, policy, reviewed, secrets);
    }

    @Test
    void rejectsMalformedBasicCredentialsBeforeListening() throws Exception {
        var auth = (ObjectNode) operation.path("authentication");
        auth.put("noAuthentication", false).put("sourceSecurityDeclared", true);
        ((ObjectNode) auth.path("schemes")).putObject("basic").put("type", "basic");
        ((ObjectNode) auth.path("scopes")).putArray("basic");
        ((ObjectNode) policy.at("/operations/listProducts/credentials")).put("basic", "file:upstream_basic");
        var document = (ObjectNode) JSON.readTree(artifact.canonicalJson());
        document.putArray("operations").add(operation);
        var reviewed = artifact(document);
        Files.writeString(secrets.resolve("upstream_basic"), "invalid-fixture-value");
        assertThrows(DeploymentRuntime.CredentialsUnavailable.class, () -> DeploymentRuntime.prepare(config, policy, reviewed, secrets));
        Files.writeString(secrets.resolve("upstream_basic"), "synthetic-user:fixture-value");
        DeploymentRuntime.prepare(config, policy, reviewed, secrets);
    }

    @Test
    void limitsDiscoveryToTheReviewedProtocolAndTheTokenAudience() throws Exception {
        var runtime = DeploymentRuntime.prepare(config, policy, artifact, secrets);
        try (var server = runtime.start("127.0.0.1", 0); var client = HttpClient.newHttpClient()) {
            var origin = URI.create("http://127.0.0.1:" + server.port());
            var mcp = bearer(McpEndpoint.PATH);
            var a2a = bearer(A2aEndpoint.PATH);
            var tools = request(client, toolsRequest(origin, mcp));
            assertEquals(200, tools.statusCode());
            assertEquals("listProducts", JSON.readTree(tools.body()).at("/result/tools/0/name").textValue());
            var catalog = request(client, catalogRequest(origin, a2a));
            assertEquals(200, catalog.statusCode());
            assertEquals(0, JSON.readTree(catalog.body()).path("operations").size());
            assertEquals(401, request(client, toolsRequest(origin, a2a)).statusCode());
            assertEquals(401, request(client, catalogRequest(origin, mcp)).statusCode());
        }
    }

    @Test
    void rejectsDnsNamesAndLoopbackAsApprovedPeers() {
        var settings = (ObjectNode) policy.at("/operations/listProducts");
        settings.putArray("peers").add("catalog.example.test");
        assertThrows(IllegalArgumentException.class, () -> DeploymentRuntime.validate(config, policy, artifact));
        settings.putArray("peers").add("127.0.0.1");
        assertThrows(IllegalArgumentException.class, () -> DeploymentRuntime.validate(config, policy, artifact));
    }

    private String bearer(String protocol) throws Exception {
        var base64 = Base64.getUrlEncoder().withoutPadding();
        var header = JSON.createObjectNode().put("alg", "RS256").put("typ", "at+jwt");
        var claims = JSON.createObjectNode().put("iss", ISSUER).put("aud", ORIGIN + protocol).put("sub", "reviewer")
                .put("exp", Instant.now().plusSeconds(120).getEpochSecond());
        String unsigned = base64.encodeToString(JSON.writeValueAsBytes(header))
                + "." + base64.encodeToString(JSON.writeValueAsBytes(claims));
        var signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(keys.getPrivate());
        signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
        return "Bearer " + unsigned + "." + base64.encodeToString(signature.sign());
    }

    private static HttpRequest toolsRequest(URI origin, String authorization) {
        return HttpRequest.newBuilder(origin.resolve(McpEndpoint.PATH)).header("Authorization", authorization)
                .header("Accept", "application/json, text/event-stream").header("Content-Type", "application/json")
                .header("MCP-Protocol-Version", McpEndpoint.PROTOCOL_VERSION)
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}
                        """)).build();
    }

    private static HttpRequest catalogRequest(URI origin, String authorization) {
        return HttpRequest.newBuilder(origin.resolve(A2aEndpoint.CATALOG_PATH)).header("Authorization", authorization)
                .header("A2A-Version", "1.0").header("A2A-Extensions", A2aEndpoint.EXTENSION).GET().build();
    }

    private static HttpResponse<String> request(HttpClient client, HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static CatalogArtifact artifact(ObjectNode document) throws Exception {
        String data = document.toString();
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.getBytes(StandardCharsets.UTF_8)));
        return new CatalogArtifact(data, digest);
    }

    private static HttpResponse<String> get(HttpClient client, URI uri) throws Exception {
        return client.send(HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
