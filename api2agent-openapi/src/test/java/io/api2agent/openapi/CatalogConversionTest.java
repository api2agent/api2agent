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

    private static final String UNCONSTRAINED_JSON = """
            openapi: 3.1.0
            info: {title: Sample API, version: '1'}
            servers: [{url: 'https://inventory.example'}]
            security: []
            paths:
              /openapi.json:
                get:
                  operationId: readDescription
                  responses:
                    '200':
                      description: Description
                      content:
                        application/json:
                          schema:
                            type: object
                            required: [openapi, entries]
                            properties:
                              openapi: {type: string}
                              entries: {type: array, minItems: 1}
              /echo:
                post:
                  operationId: echo
                  requestBody:
                    content:
                      application/json: {schema: {}}
                  responses:
                    '200':
                      description: Echo
                      content:
                        application/json: {schema: {}}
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
    void preservesSupportedStringFormatsAndConstantsAcrossCatalogExport() throws Exception {
        var source = write("formats.yaml", """
                openapi: 3.1.0
                info: {title: Inventory, version: '1'}
                servers: [{url: 'https://inventory.example'}]
                security: []
                paths:
                  /inventory:
                    get:
                      operationId: inventory
                      parameters:
                        - {name: since, in: query, schema: {type: string, format: date}}
                      responses:
                        '200':
                          description: Inventory
                          content:
                            application/json:
                              schema:
                                type: object
                                properties:
                                  url: {type: string, format: uri}
                                  time: {type: [string, 'null'], format: date-time}
                                  state: {type: string, const: ready}
                """);
        var review = converter.inspect(source);
        var operation = review.operations().getFirst();
        assertEquals("SUPPORTED", operation.status().name(), operation.diagnostics()::toString);
        var config = write("formats-review.json", """
                {"version":1,"metadataReviewed":true,"operations":{"inventory":{
                 "serverUrl":"https://inventory.example","confirmedNoAuthentication":true}}}
                """);
        var exported = new JsonMapper().readTree(converter.export(review, config).canonicalJson()).at("/operations/0");
        var parameter = new JsonMapper().readTree(exported.at("/parameters/0/schema/json").textValue());
        var response = new JsonMapper().readTree(exported.at("/responses/0/schema/json").textValue());
        assertEquals("date", parameter.path("format").textValue());
        assertEquals("uri", response.at("/properties/url/format").textValue());
        assertEquals("date-time", response.at("/properties/time/format").textValue());
        assertEquals("ready", response.at("/properties/state/const").textValue());
        String document = Files.readString(source);
        var unsupportedFormat = converter.inspect(write("unsupported-format.yaml", document.replace("format: uri", "format: uri-reference")))
                .operations().getFirst();
        assertEquals("UNSUPPORTED", unsupportedFormat.status().name());
        assertTrue(unsupportedFormat.diagnostics().getFirst().message().contains("formats on strings"));
        var untyped = converter.inspect(write("missing-type.yaml", document.replace("type: string, const: ready", "const: ready")))
                .operations().getFirst();
        assertEquals("UNSUPPORTED", untyped.status().name());
        assertTrue(untyped.diagnostics().getFirst().message().contains("explicit type"));
    }

    @Test
    void exportsOpenApi31EmptySchemasAndCanonicalUnconstrainedArrayItems() throws Exception {
        var review = converter.inspect(write("unconstrained.yaml", UNCONSTRAINED_JSON));
        var echo = review.operations().getFirst();
        assertEquals("SUPPORTED", echo.status().name(), echo.diagnostics()::toString);
        assertFalse(echo.requestBody().required());
        assertEquals("{}", echo.requestBody().schema().json());
        assertEquals("{}", echo.responses().getFirst().schema().json());
        var read = review.operations().getLast();
        assertEquals("SUPPORTED", read.status().name(), read.diagnostics()::toString);
        var mapper = new JsonMapper();
        assertEquals(mapper.readTree("{\"type\":\"array\",\"minItems\":1,\"items\":{}}"),
                mapper.readTree(read.responses().getFirst().schema().json()).at("/properties/entries"));
        var explicit = converter.inspect(write("empty-items.yaml", UNCONSTRAINED_JSON
                .replace("type: array, minItems: 1", "type: array, minItems: 1, items: {}")));
        var config = write("unconstrained-review.yaml", """
                version: 1
                metadataReviewed: true
                operations:
                  echo: {serverUrl: 'https://inventory.example', confirmedNoAuthentication: true}
                  readDescription: {serverUrl: 'https://inventory.example', confirmedNoAuthentication: true}
                """);
        var artifact = converter.export(review, config);
        assertEquals(artifact, converter.export(explicit, config));
        var exported = mapper.readTree(artifact.canonicalJson());
        assertEquals("{}", exported.at("/operations/0/requestBody/schema/json").textValue());
        assertEquals("{}", exported.at("/operations/0/responses/0/schema/json").textValue());
        assertEquals(mapper.readTree("{\"type\":\"array\",\"minItems\":1,\"items\":{}}"),
                mapper.readTree(exported.at("/operations/1/responses/0/schema/json").textValue())
                        .at("/properties/entries"));
    }

    @Test
    void rejectsUnsupportedUnconstrainedSchemaUses() throws Exception {
        for (String schema : List.of("3.0.4", "3.0.3")) {
            var revision = UNCONSTRAINED_JSON.replace("3.1.0", schema);
            var missingItems = converter.inspect(write("legacy.yaml", revision));
            assertTrue(missingItems.operations().stream().allMatch(operation -> operation.status().name().equals("UNSUPPORTED")));
            var emptyItems = converter.inspect(write("legacy-items.yaml",
                    revision.replace("type: array, minItems: 1", "type: array, minItems: 1, items: {}")));
            assertEquals("UNSUPPORTED", emptyItems.operations().getLast().status().name());
        }
        for (String media : List.of("{}", "{schema: null}", "{schema: true}", "{schema: {const: 1}}",
                "{schema: {description: 'An annotation'}}", "{schema: {type: array, items: false}}",
                "{schema: {type: array, prefixItems: [{}]}}")) {
            var rejected = converter.inspect(write("unsupported.yaml", UNCONSTRAINED_JSON
                    .replace("{schema: {}}", media)));
            assertEquals("UNSUPPORTED", rejected.operations().getFirst().status().name(), media);
        }
        for (String parameter : List.of("{}", "{type: array}", "{type: array, items: {}}")) {
            var rejected = converter.inspect(write("parameter.yaml", UNCONSTRAINED_JSON.replace("operationId: readDescription",
                    "operationId: readDescription\n      parameters: [{name: entries, in: query, schema: " + parameter + "}]")));
            assertEquals("UNSUPPORTED", rejected.operations().getLast().status().name(), parameter);
        }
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
