package io.api2agent.rest;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.core.OperationCatalog.Schema;
import io.api2agent.openapi.LocalOpenApiConverter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.rest.RestExecutorTest.JSON;
import static org.junit.jupiter.api.Assertions.*;

class SerializationAndProjectionTest {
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
