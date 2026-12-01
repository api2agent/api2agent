package io.api2agent.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Response;
import io.api2agent.core.OperationCatalog.Schema;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.openapi.LocalOpenApiConverter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.rest.RestExecutorTest.JSON;
import static org.junit.jupiter.api.Assertions.*;

class SerializationAndProjectionTest {
    private static final String OPENAPI31 = "https://spec.openapis.org/oas/3.1/dialect/base";

    @TempDir Path directory;

    @Test
    void serializesReviewedSimpleAndFormMappingsWithIndependentJsonBody() throws Exception {
        var source = Files.writeString(directory.resolve("serialization.json"), """
                {"openapi":"3.0.3","info":{"title":"Products","version":"1"},"paths":{
                 "/products/{id}":{"post":{"operationId":"createProduct",
                   "parameters":[
                    {"name":"id","in":"path","required":true,"schema":{"type":"array","items":{"type":"string"}}},
                    {"name":"tag","in":"query","explode":false,"schema":{"type":"array","items":{"type":"string"}}},
                    {"name":"X-Labels","in":"header","schema":{"type":"array","items":{"type":"string"}}},
                    {"name":"language","in":"cookie","schema":{"type":"string"}}],
                   "requestBody":{"required":true,"content":{"application/json":{"schema":{"type":"object",
                     "properties":{"note":{"type":"string","nullable":true},"id":{"type":"string","readOnly":true}},
                     "required":["id","note"],"additionalProperties":false}}}},
                   "responses":{"204":{"description":"Done"}}}}}}
                """);
        var config = Files.writeString(directory.resolve("review.json"), """
                {"version":1,"metadataReviewed":true,"operations":{"createProduct":{
                 "serverUrl":"https://127.0.0.1:8900/v1","confirmedNoAuthentication":true}}}
                """);
        var converter = new LocalOpenApiConverter();
        var artifact = converter.export(converter.inspect(source), config);
        var binding = new RestExecutor.Binding(true, false, Set.of("reader"), Set.of("reader"),
                "fixture", Map.of(), Set.of(), true);
        var prepared = ReviewedOperation.load(artifact, artifact.sha256(), Map.of("createProduct", binding))
                .get("createProduct");
        var erroneousReadBinding = new RestExecutor.Binding(true, true, Set.of("reader"), Set.of("reader"),
                "fixture", Map.of(), Set.of(), true);
        var executor = new RestExecutor(artifact, artifact.sha256(), Map.of("createProduct", erroneousReadBinding),
                RestExecutor.Limits.defaults(), (p, o, i, a, path) -> fail("Write reached scope policy"),
                credential -> fail("Write reached credential provider"), javax.net.ssl.SSLContext.getDefault(),
                event -> {});
        assertEquals(RestExecutor.Code.ACCESS_DENIED, executor.execute("reader", "createProduct", JSON.createObjectNode()).code());
        String input = """
                {"parameters":{"path":{"id":["a b","c,d"]},"query":{"tag":["x&y",""]},
                 "headers":{"X-Labels":["a","b"]},"cookies":{"language":"en GB"}},"body":{"note":null}}
                """;
        var serialized = Arguments.serialize(prepared, JSON.readTree(input), 1024);
        assertEquals("https://127.0.0.1:8900/v1/products/a%20b,c%2Cd?tag=x%26y,", serialized.target().toString());
        assertEquals("a,b", serialized.headers().get("X-Labels"));
        assertEquals(java.util.List.of("language=en%20GB"), serialized.cookies());
        assertEquals(JSON.readTree("{\"note\":null}"), JSON.readTree(serialized.body()));
        for (var invalid : java.util.List.of(input.replace("\"note\":null", "\"note\":1"),
                input.replace("\"note\":null", "\"note\":null,\"id\":\"forbidden\""),
                input.replace("\"note\":null", ""), input.replace("\"a\",\"b\"", "\"a,b\""))) {
            var failure = assertThrows(Failure.class, () -> Arguments.serialize(prepared, JSON.readTree(invalid), 1024));
            assertEquals(RestExecutor.Code.INVALID_ARGUMENTS, failure.code());
        }
    }

    @Test
    void projectsNestedArraysAndPublishesOnlyTheProjectedSchema() throws Exception {
        var shape = new Shapes(new Schema("https://spec.openapis.org/oas/3.1/dialect/base", """
                {"type":"object","properties":{"products":{"type":"array","uniqueItems":true,"items":{
                 "type":"object","properties":{"id":{"type":["string","null"]},"private":{"type":"string"},
                   "write":{"type":"string","writeOnly":true}},"required":["id","private","write"]}}}}
                """), true);
        var projection = Projection.create(shape.document(), Set.of("/products/id", "/products/write"));
        var result = JSON.readTree("""
                {"products":[{"id":null,"private":"internal","write":"hidden","unknown":"internal"}]}
                """);
        assertTrue(shape.accepts(result));
        assertTrue(shape.accepts(JSON.readTree("{\"products\":[{\"id\":null,\"private\":\"internal\"}]}")));
        assertEquals(JSON.readTree("{\"products\":[{\"id\":null}]}"), projection.project(result));
        JsonNode output = projection.schema();
        assertTrue(output.at("/properties/products/items/properties/id").isObject());
        assertTrue(output.at("/properties/products/items/properties/private").isMissingNode());
        assertTrue(output.at("/properties/products/items/properties/write").isMissingNode());
        assertEquals(JSON.readTree("[\"id\"]"), output.at("/properties/products/items/required"));
    }

    @Test
    void assertsFormatsAndConstantsAndKeepsHiddenLiteralsOutOfProjectedSchemas() throws Exception {
        for (String dialect : Set.of("openapi-3.0", "https://spec.openapis.org/oas/3.1/dialect/base")) {
            var schema = new Schema(dialect, """
                    {"type":"object","properties":{"uri":{"type":"string","format":"uri"},
                     "day":{"type":"string","format":"date"},"instant":{"type":"string","format":"date-time"}},
                     "required":["uri","day","instant"]}
                    """);
            var input = new Shapes(schema, false);
            var output = new Shapes(schema, true);
            String valid = """
                    {"uri":"urn:example:inventory","day":"2026-02-28","instant":"2026-03-01T04:30:00+02:00"}
                    """;
            for (var shape : Set.of(input, output)) {
                assertTrue(shape.accepts(JSON.readTree(valid)), dialect);
                assertFalse(shape.accepts(JSON.readTree(valid.replace("urn:example:inventory", "relative/path"))), dialect);
                assertFalse(shape.accepts(JSON.readTree(valid.replace("2026-02-28", "2026-02-29"))), dialect);
                assertFalse(shape.accepts(JSON.readTree(valid.replace("+02:00", ""))), dialect);
            }
        }
        var constant = new Shapes(new Schema("https://spec.openapis.org/oas/3.1/dialect/base", """
                {"type":"object","const":{"status":"ready","private":"internal"},
                 "properties":{"status":{"type":"string","const":"ready"},"private":{"type":"string"}}}
                """), true);
        var value = JSON.readTree("{\"status\":\"ready\",\"private\":\"internal\"}");
        assertTrue(constant.accepts(value));
        assertFalse(constant.accepts(JSON.readTree("{\"status\":\"ready\",\"private\":\"other\"}")));
        var projection = Projection.create(constant.document(), Set.of("/status"));
        assertEquals(JSON.readTree("{\"status\":\"ready\"}"), projection.project(value));
        assertFalse(projection.schema().has("const"));
        assertEquals("ready", projection.schema().at("/properties/status/const").textValue());
        assertFalse(projection.schema().toString().contains("internal"));
        assertThrows(IllegalArgumentException.class,
                () -> new Shapes(new Schema("openapi-3.0", "{\"type\":\"string\",\"const\":\"ready\"}"), false));
        assertThrows(IllegalArgumentException.class,
                () -> new Shapes(new Schema("openapi-3.0", "{\"type\":\"string\",\"format\":\"custom\"}"), false));
    }

    @Test
    void serializesOptionalUnconstrainedJsonWithoutConflatingOmittedAndExplicitNull() throws Exception {
        var source = Files.writeString(directory.resolve("echo.yaml"), """
                openapi: 3.1.0
                info: {title: Test Echo, version: '1'}
                security: []
                paths:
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
                """);
        var review = Files.writeString(directory.resolve("echo-review.yaml"), """
                version: 1
                metadataReviewed: true
                operations:
                  echo: {serverUrl: 'https://127.0.0.1', confirmedNoAuthentication: true}
                """);
        var converter = new LocalOpenApiConverter();
        var artifact = converter.export(converter.inspect(source), review);
        var binding = new RestExecutor.Binding(true, false, Set.of("reader"), Set.of("reader"), "fixture",
                Map.of(), Set.of(""), true);
        var prepared = ReviewedOperation.load(artifact, artifact.sha256(), Map.of("echo", binding)).get("echo");
        assertNull(Arguments.serialize(prepared, JSON.createObjectNode(), 1024).body());
        for (String json : List.of("null", "\"sample\"", "false", "2.5", "[]", "{\"a\":[1,true,null,{}]}")) {
            var value = JSON.readTree(json);
            var invocation = JSON.createObjectNode().set("body", value);
            assertEquals(value, JSON.readTree(Arguments.serialize(prepared, invocation, 1024).body()));
        }
    }

    @Test
    void validatesOpaqueArrayConstraintsBeforeSuppressingTheResponseRoot() throws Exception {
        var schema = new Schema(OPENAPI31, """
                {"type":"array","items":{},"minItems":2,"uniqueItems":true}
                """);
        var shape = new Shapes(schema, true);
        var projection = Projection.create(shape.document(), Set.of(""));
        var reply = new ReviewedOperation.Reply(new Response(200, "application/json", "Sample", schema), shape, projection);
        var prepared = new ReviewedOperation.Prepared(null, null, List.of(), Map.of(200, reply), null);
        var mixed = "[{\"private\":\"internal\"},null,1,[false]]";
        var accepted = handleResponse(prepared, mixed, 1024);
        assertNull(accepted.code());
        assertEquals(200, accepted.upstreamStatus());
        assertNull(accepted.body());
        assertNull(projection.schema());
        for (String invalid : List.of("", "null", "[]", "[1,1]", "[false,]", "{} []")) {
            assertEquals(RestExecutor.Code.RESPONSE_SCHEMA_MISMATCH, handleResponse(prepared, invalid, 1024).code(), invalid);
        }
        assertEquals(RestExecutor.Code.RESPONSE_SCHEMA_MISMATCH, handleResponse(prepared,
                "[".repeat(41) + "0" + "]".repeat(41), 1024).code());
        assertEquals(RestExecutor.Code.RESPONSE_TOO_LARGE, handleResponse(prepared, mixed, 8).code());
    }

    @Test
    void suppressesOpaqueChildrenEvenWhenTheyAndTheirAncestorsAreSelected() throws Exception {
        var shape = new Shapes(new Schema(OPENAPI31, """
                {"type":"object","properties":{
                 "openapi":{"type":"string"},
                 "opaque":{},
                 "container":{"type":"object","properties":{"ok":{"type":"boolean"},
                  "items":{"type":"array","items":{"type":"array","items":{}}}},"required":["ok","items"]}},
                 "required":["openapi","opaque","container"]}
                """), true);
        var upstream = JSON.readTree("""
                {"openapi":"3.1.0","opaque":{"private":"internal"},"container":{"ok":true,
                 "items":[[{"private":"internal"},42]],"unknown":"internal"},"unknown":"internal"}
                """);
        assertTrue(shape.accepts(upstream));
        for (var pointers : List.of(Set.of(""), Set.of("/openapi", "/opaque", "/container", "/container/items"),
                Set.of("/openapi", "/opaque/private", "/container/ok", "/container/items/private"))) {
            var projection = Projection.create(shape.document(), pointers);
            assertEquals(JSON.readTree("{\"openapi\":\"3.1.0\",\"container\":{\"ok\":true}}"), projection.project(upstream));
            var output = projection.schema();
            assertTrue(output.at("/properties/opaque").isMissingNode());
            assertTrue(output.at("/properties/container/properties/items").isMissingNode());
            assertEquals(JSON.readTree("[\"openapi\",\"container\"]"), output.path("required"));
            assertEquals(JSON.readTree("[\"ok\"]"), output.at("/properties/container/required"));
        }
    }

    @Test
    void suppressesAnEmptyResponseRootForEveryJsonType() throws Exception {
        var shape = new Shapes(new Schema(OPENAPI31, "{}"), true);
        var projection = Projection.create(shape.document(), Set.of(""));
        assertNull(projection.schema());
        for (String json : List.of("null", "false", "42", "\"internal\"", "{\"private\":\"internal\"}", "[1,{}]")) {
            var value = JSON.readTree(json);
            assertTrue(shape.accepts(value), json);
            assertNull(projection.project(value), json);
        }
    }

    @Test
    void rejectsUnsupportedUntypedAndNoncanonicalArtifactSchemas() {
        for (String json : List.of("{\"const\":1}", "{\"properties\":{}}", "{\"x-other\":true}",
                "{\"type\":\"array\"}", "{\"type\":\"array\",\"items\":true}",
                "{\"type\":\"array\",\"items\":{\"enum\":[1]}}")) {
            assertThrows(IllegalArgumentException.class, () -> new Shapes(new Schema(OPENAPI31, json), false), json);
        }
        for (String json : List.of("{}", "{\"type\":\"array\",\"items\":{}}")) {
            assertThrows(IllegalArgumentException.class, () -> new Shapes(new Schema("openapi-3.0", json), false), json);
        }
    }

    @Test
    void refusesToLoadUnconstrainedHttpParameterMappings() throws Exception {
        var original = RestExecutorTest.artifact(directory, "https://127.0.0.1", RestExecutorTest.SPEC, false);
        var model = JSON.readTree(original.canonicalJson());
        var parameter = (ObjectNode) model.at("/operations/0/parameters/0/schema");
        var binding = Map.of("getProduct", RestExecutorTest.binding(true, true, true));
        for (String json : List.of("{}", "{\"type\":\"array\",\"items\":{}}")) {
            parameter.put("json", json);
            var modified = model.toString();
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(modified.getBytes(StandardCharsets.UTF_8)));
            var artifact = new CatalogArtifact(modified, digest);
            assertThrows(IllegalArgumentException.class, () -> ReviewedOperation.load(artifact, digest, binding), json);
        }
    }

    private static RestExecutor.Result handleResponse(ReviewedOperation.Prepared prepared, String body, int maximum)
            throws java.io.IOException {
        try (var response = new BasicClassicHttpResponse(200)) {
            response.setHeader("Content-Type", "application/json");
            response.setEntity(new StringEntity(body, ContentType.APPLICATION_JSON));
            return Responses.handle(response, prepared, maximum);
        }
    }

    @Test
    void preservesExportedDecimalPrecisionThroughValidation() throws Exception {
        var source = Files.writeString(directory.resolve("precise.json"), """
                {"openapi":"3.1.0","info":{"title":"Products","version":"1"},"paths":{"/amount":{"get":{
                 "operationId":"amount","responses":{"200":{"description":"Amount","content":{"application/json":
                   {"schema":{"type":"number","minimum":9007199254740992.1}}}}}}}}}
                """);
        var config = Files.writeString(directory.resolve("review.json"), """
                {"version":1,"metadataReviewed":true,"operations":{"amount":{
                 "serverUrl":"https://127.0.0.1","confirmedNoAuthentication":true}}}
                """);
        var converter = new LocalOpenApiConverter();
        var artifact = converter.export(converter.inspect(source), config);
        var binding = new RestExecutor.Binding(true, true, Set.of("reader"), Set.of("reader"), "fixture",
                Map.of(), Set.of(""), true);
        var shape = ReviewedOperation.load(artifact, artifact.sha256(), Map.of("amount", binding))
                .get("amount").replies().get(200).shape();
        assertTrue(shape.accepts(ReviewedOperation.JSON.readTree("9007199254740992.1")));
        assertFalse(shape.accepts(ReviewedOperation.JSON.readTree("9007199254740992.0")));
    }
}
