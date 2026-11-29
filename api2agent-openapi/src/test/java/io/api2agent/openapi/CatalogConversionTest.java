package io.api2agent.openapi;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class CatalogConversionTest {
    private static final String SOURCE = """
            openapi: 3.1.2
            info: {title: Inventory, version: "1"}
            servers: [{url: 'https://inventory.example'}]
            security: [{key: [], bearer: []}, {}]
            components:
              securitySchemes:
                key: {type: apiKey, in: header, name: X-Inventory-Key}
                bearer: {type: http, scheme: bearer}
              schemas:
                Product: {type: object, properties: {id: {type: string}}, required: [id]}
            paths:
              /products/{id}/detail:
                parameters:
                  - {name: id, in: path, required: true, schema: {type: string}}
                get:
                  parameters:
                    - {name: tag, in: query, schema: {type: array, items: {type: string}}}
                    - {name: tag, in: header, schema: {type: string}}
                  responses:
                    "200":
                      description: Product
                      content:
                        application/json:
                          schema: {$ref: '#/components/schemas/Product'}
              /upload:
                post:
                  operationId: upload
                  requestBody:
                    content:
                      multipart/form-data: {schema: {type: object}}
                  responses:
                    "204": {description: Saved}
              /health:
                get:
                  operationId: health
                  security: []
                  responses:
                    "204": {description: Healthy}
            """;

    @TempDir Path directory;
    private final LocalOpenApiConverter converter = new LocalOpenApiConverter();

    private Path write(String filename, String value) throws Exception {
        return Files.writeString(directory.resolve(filename), value);
    }

    @Test
    void reportsUnsupportedAndPreservesSupportedSemantics() throws Exception {
        var report = converter.inspect(write("api.yaml", SOURCE));
        var product = report.operations().stream().filter(op -> op.pathTemplate().contains("{id}")).findFirst().orElseThrow();
        assertTrue(product.operationId().startsWith("get_"));
        assertEquals("REQUIRES_CONFIGURATION", product.status().name());
        assertEquals(3, product.parameters().size());
        assertTrue(product.parameters().stream().anyMatch(parameter -> parameter.location().equals("query")
                && parameter.style().equals("form") && parameter.explode()));
        assertEquals(2, product.security().alternatives().getFirst().size());
        assertTrue(product.security().alternatives().getLast().isEmpty());
        assertTrue(product.responses().getFirst().schema().json().contains("\"required\":[\"id\"]"));
        var health = report.operations().stream().filter(op -> op.operationId().equals("health")).findFirst().orElseThrow();
        assertTrue(health.security().declared());
        assertTrue(health.security().alternatives().isEmpty());
        assertNull(health.responses().getFirst().schema());
        assertEquals("UNSUPPORTED", report.operations().stream().filter(op -> op.operationId().equals("upload"))
                .findFirst().orElseThrow().status().name());
    }

    @Test
    void exportsOnlyExplicitlySelectedOperationsWithPartialConsentAndStableHash() throws Exception {
        var source = write("api.yaml", SOURCE);
        var report = converter.inspect(source);
        String configuration = """
                {"version":1,"metadataReviewed":true,"allowPartial":%s,"operations":{
                  "health":{"serverUrl":"https://inventory.example","confirmedNoAuthentication":true}
                }}
                """;
        var config = write("export.json", configuration.formatted(false));
        assertThrows(InvalidOpenApiException.class, () -> converter.export(report, config));
        write("export.json", configuration.formatted(true));
        var artifact = converter.export(report, config);
        assertEquals(64, artifact.sha256().length());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(artifact.canonicalJson().getBytes(StandardCharsets.UTF_8))), artifact.sha256());
        assertEquals(artifact, converter.export(converter.inspect(source), config));
        assertTrue(artifact.canonicalJson().contains("\"operationId\":\"health\""));
        assertFalse(artifact.canonicalJson().contains("upload"));
        assertFalse(artifact.canonicalJson().contains("Healthy"));
        write("export.json", configuration.formatted(true).replace("\"health\"", "\"upload\""));
        assertThrows(InvalidOpenApiException.class, () -> converter.export(report, config));
        write("export.json", configuration.formatted(true).replace("\"metadataReviewed\"", "\"unexpected\""));
        assertThrows(InvalidOpenApiException.class, () -> converter.export(report, config));
    }

    @Test
    void jsonAndYamlProduceIdenticalCatalogsAndArtifacts() throws Exception {
        var yaml = converter.inspect(write("api.yaml", SOURCE));
        String equivalent = new JsonMapper().writeValueAsString(new YAMLMapper().readTree(SOURCE));
        var json = converter.inspect(write("api.json", equivalent));
        var config = write("export.yaml", """
                version: 1
                metadataReviewed: true
                allowPartial: true
                operations:
                  health: {serverUrl: 'https://inventory.example', confirmedNoAuthentication: true}
                """);
        assertEquals(yaml.catalog(), json.catalog());
        assertEquals(converter.export(yaml, config), converter.export(json, config));
    }

    @Test
    void preservesLiteralReferenceLikeDataAndRejectsCrossTypeComponentReferences() throws Exception {
        String data = SOURCE.replace("id: {type: string}", """
                id: {type: string, default: null}, payload: {type: object, enum: [{"$ref":"a literal value"}]}""");
        var product = converter.inspect(write("api.yaml", data)).operations().stream()
                .filter(operation -> operation.operationId().startsWith("get_")).findFirst().orElseThrow();
        assertTrue(product.responses().getFirst().schema().json().contains("\"$ref\":\"a literal value\""));
        assertTrue(product.responses().getFirst().schema().json().contains("\"default\":null"));
        String crossType = SOURCE.replace("#/components/schemas/Product", "#/components/securitySchemes/key");
        assertThrows(InvalidOpenApiException.class, () -> converter.inspect(write("api.yaml", crossType)));
    }

    @Test
    void recordsMissingSourceSecurityAndRequiresExplicitNoAuthDecision() throws Exception {
        String noSecurity = SOURCE.replace("security: [{key: [], bearer: []}, {}]", "").replace("      security: []\n", "");
        var review = converter.inspect(write("api.yaml", noSecurity));
        var config = write("export.yaml", """
                version: 1
                metadataReviewed: true
                allowPartial: true
                operations:
                  health: {serverUrl: 'https://inventory.example', confirmedNoAuthentication: false}
                """);
        assertThrows(InvalidOpenApiException.class, () -> converter.export(review, config));
        write("export.yaml", Files.readString(config).replace("confirmedNoAuthentication: false",
                "confirmedNoAuthentication: true"));
        assertTrue(converter.export(review, config).canonicalJson().contains("\"sourceSecurityDeclared\":false"));
    }

    @Test
    void reportsReservedHeadersAndHttpResponsesWithImpossibleBodies() throws Exception {
        for (String name : List.of("Authorization", "X-HTTP-Method-Override", "X-Original-URL", "X-Rewrite-URL")) {
            var reserved = converter.inspect(write("api.yaml", SOURCE.replace("name: tag, in: header",
                    "name: " + name + ", in: header")));
            assertEquals("UNSUPPORTED", reserved.operations().getFirst().status().name());
        }
        var head = converter.inspect(write("api.yaml", SOURCE.replace("    get:\n      parameters:", "    head:\n      parameters:")));
        assertEquals("UNSUPPORTED", head.operations().stream().filter(operation -> operation.method().equals("HEAD"))
                .findFirst().orElseThrow().status().name());
        var reset = converter.inspect(write("api.yaml", SOURCE.replace("\"200\"", "\"205\"")));
        assertEquals("UNSUPPORTED", reset.operations().getFirst().status().name());
    }

    @Test
    void rejectsDuplicateIdsAndUnresolvableOrCyclicReferences() throws Exception {
        assertThrows(InvalidOpenApiException.class,
                () -> converter.inspect(write("api.yaml", SOURCE.replace("operationId: upload", "operationId: health"))));
        assertThrows(InvalidOpenApiException.class,
                () -> converter.inspect(write("api.yaml", SOURCE.replace("/Product'}", "/Missing'}"))));
        var cycle = SOURCE.replace("Product: {type: object, properties: {id: {type: string}}, required: [id]}",
                "Product: {$ref: '#/components/schemas/Product'}");
        assertThrows(InvalidOpenApiException.class, () -> converter.inspect(write("api.yaml", cycle)));
    }

    @Test
    void rejectsExternalComponentReferenceWithoutSendingARequest() throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                exchange.sendResponseHeaders(404, -1);
            }
        });
        server.start();
        try {
            String address = "http://127.0.0.1:" + server.getAddress().getPort() + "/schema";
            String source = SOURCE.replace("#/components/schemas/Product", address);
            assertThrows(InvalidOpenApiException.class, () -> converter.inspect(write("api.yaml", source)));
            assertEquals(0, requests.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void exportsOnlyTheSelectedSecurityAlternativeAndEffectiveServer() throws Exception {
        String source = SOURCE.replace("      security: []",
                "      servers: [{url: 'https://health.example/v1'}]\n      security: [{service: [read]}, {}]")
                .replace("  securitySchemes:",
                        "  securitySchemes:\n    service: {type: oauth2, flows: {clientCredentials: "
                                + "{tokenUrl: 'https://identity.example/token', scopes: {read: Read access}}}}");
        var report = converter.inspect(write("api.yaml", source));
        var health = report.operations().stream().filter(operation -> operation.operationId().equals("health"))
                .findFirst().orElseThrow();
        assertEquals("REQUIRES_CONFIGURATION", health.status().name());
        assertEquals("clientCredentials", health.security().schemes().get("service").type());
        var config = write("export.yaml", """
                version: 1
                metadataReviewed: true
                allowPartial: true
                operations:
                  health: {serverUrl: 'https://inventory.example', securityAlternative: 0}
                """);
        assertThrows(InvalidOpenApiException.class, () -> converter.export(report, config));
        write("export.yaml", Files.readString(config).replace("https://inventory.example", "https://health.example/v1"));
        String artifact = converter.export(report, config).canonicalJson();
        assertTrue(artifact.contains("\"service\":[\"read\"]"));
        assertTrue(artifact.contains("\"sourceSecurityDeclared\":true"));
        assertFalse(artifact.contains("Read access"));
        assertFalse(artifact.contains("inventory.example"));
    }
}
