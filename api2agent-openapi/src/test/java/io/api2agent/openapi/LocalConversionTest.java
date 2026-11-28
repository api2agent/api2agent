package io.api2agent.openapi;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class LocalConversionTest {
    @TempDir Path directory;

    private Path fixture(String name) throws Exception {
        return Path.of(getClass().getResource("/" + name).toURI());
    }

    @Test
    void equivalentDocumentsProduceTheReviewedModelBytesAndDigest() throws Exception {
        var converter = new LocalOpenApiConverter();
        var json = converter.convert(fixture("get-product.json"));
        var yaml = converter.convert(fixture("get-product.yaml"));
        String expected = Files.readString(fixture("get-product.model.json")).stripTrailing();
        assertEquals(expected, json.canonicalJson());
        assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(expected.getBytes(StandardCharsets.UTF_8))), json.sha256());
        assertEquals(json, yaml);
        assertEquals(json, converter.convert(fixture("get-product.json")));
        assertEquals("id", json.model().operation().pathParameter().name());
    }

    @Test
    void operationMetadataComesFromTheSourceDocument() throws Exception {
        String source = Files.readString(fixture("get-product.yaml")).replace("3.0.3", "3.1.0")
                .replace("/products/", "/items/").replace("getProduct","findItem");
        var model = new LocalOpenApiConverter().convert(Files.writeString(directory.resolve("items.yml"), source)).model();
        assertEquals("3.1.0", model.openApiVersion());
        assertEquals("findItem", model.operation().operationId());
        assertEquals("/items/{id}", model.operation().pathTemplate());
    }

    @Test
    void rejectsExternalReferenceWithoutContactingItsDestination() throws Exception {
        var calls = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                exchange.sendResponseHeaders(404, -1);
            }
        });
        server.start();
        try {
            String uri = "http://127.0.0.1:" + server.getAddress().getPort() + "/schema";
            String source = Files.readString(fixture("get-product.yaml")).replace("schema: {type: string}",
                    "schema: {$ref: '" + uri + "'}");
            var path = Files.writeString(directory.resolve("ref.yaml"), source);
            assertThrows(InvalidOpenApiException.class, () -> new LocalOpenApiConverter().convert(path));
            assertEquals(0, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"security: []", "servers: []", "openapi: 3.0.3", "---\n{}", "custom: &a [*a]"})
    void rejectsUnsupportedOrAmbiguousDocuments(String extra) throws Exception {
        String source = Files.readString(fixture("get-product.yaml")) + "\n" + extra;
        var path = Files.writeString(directory.resolve("invalid.yaml"), source);
        assertThrows(InvalidOpenApiException.class, () -> new LocalOpenApiConverter().convert(path));
    }

    @Test
    void rejectsLegacyYamlBooleanInRequiredFlag() throws Exception {
        String source = Files.readString(fixture("get-product.yaml")).replace("required: true", "required: yes");
        var path = Files.writeString(directory.resolve("required.yaml"), source);
        assertThrows(InvalidOpenApiException.class, () -> new LocalOpenApiConverter().convert(path));
    }

    @Test
    void rejectsPathsWithParentTraversal() throws Exception {
        var file = Files.copy(fixture("get-product.json"), directory.resolve("source.json"));
        var nested = Files.createDirectory(directory.resolve("nested"));
        var path = nested.resolve("..").resolve(file.getFileName());
        assertThrows(InvalidOpenApiException.class, () -> new LocalOpenApiConverter().convert(path));
    }

    @Test
    void rejectsOversizedInputs() throws Exception {
        var path = Files.writeString(directory.resolve("large.json"), " ".repeat(65537));
        assertThrows(InvalidOpenApiException.class, () -> new LocalOpenApiConverter().convert(path));
    }
}
