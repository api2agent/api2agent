package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.api2agent.openapi.CatalogArtifact;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Set;

import static io.api2agent.studio.StudioJson.JSON;

final class StudioMock implements AutoCloseable {
    private static final int MAX_SAMPLE_NODES = 2_048;
    static final String DEMO_SOURCE = """
            openapi: 3.1.0
            info: {title: Ecommerce Agent, version: '1.0'}
            servers: [{url: 'https://mock.invalid'}]
            paths:
              /products:
                get:
                  operationId: searchProducts
                  responses:
                    '200':
                      description: Product list
                      content:
                        application/json:
                          schema: {type: array, items: {$ref: '#/components/schemas/Product'}}
              /products/{id}:
                get:
                  operationId: getProduct
                  parameters:
                    - {name: id, in: path, required: true, schema: {type: integer, enum: [123]}}
                  responses:
                    '200':
                      description: Product
                      content:
                        application/json:
                          schema: {$ref: '#/components/schemas/Product'}
              /stock/{id}:
                get:
                  operationId: checkStock
                  parameters:
                    - {name: id, in: path, required: true, schema: {type: integer, enum: [123]}}
                  responses:
                    '200':
                      description: Stock
                      content:
                        application/json:
                          schema:
                            type: object
                            required: [quantity]
                            properties: {quantity: {type: integer, enum: [8]}}
              /orders:
                post:
                  operationId: createOrder
                  responses: {'204': {description: Order created}}
              /orders/{id}:
                delete:
                  operationId: cancelOrder
                  parameters:
                    - {name: id, in: path, required: true, schema: {type: integer}}
                  responses: {'204': {description: Order cancelled}}
            components:
              schemas:
                Product:
                  type: object
                  required: [id, name, price, currency]
                  properties:
                    id: {type: integer, enum: [123]}
                    name: {type: string, enum: [Example product]}
                    price: {type: integer, enum: [799]}
                    currency: {type: string, enum: [EUR]}
            """;

    private final HttpServer server;
    private final CatalogArtifact artifact;

    StudioMock(CatalogArtifact reviewed, String operation, String path) throws IOException {
        var model = (ObjectNode) JSON.readTree(reviewed.canonicalJson());
        var item = (ObjectNode) model.path("operations").valueStream()
                .filter(candidate -> operation.equals(candidate.path("operationId").textValue())).findFirst().orElseThrow();
        var response = item.path("responses").valueStream().filter(candidate -> {
            int status = candidate.path("status").intValue();
            return status >= 200 && status < 300;
        }).findFirst().orElseThrow(() -> new IllegalArgumentException("There is no declared successful response."));
        int status = response.path("status").intValue();
        byte[] body = response.path("schema").isObject()
                ? JSON.writeValueAsBytes(sample(JSON.readTree(response.at("/schema/json").textValue()), 0, new SampleBudget())) : new byte[0];
        if (body.length > 65_536) {
            throw new IllegalArgumentException("The synthetic response exceeds the fixture limit.");
        }
        var verb = item.path("method").textValue();
        var base = URI.create(item.path("serverUrl").textValue()).getRawPath();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 2);
        try {
            server.createContext("/", exchange -> respond(exchange, verb, path, status, body));
            item.put("serverUrl", "https://127.0.0.1:" + server.getAddress().getPort() + base);
            var auth = item.putObject("authentication").put("noAuthentication", true).put("sourceSecurityDeclared", false);
            auth.putObject("schemes");
            auth.putObject("scopes");
            model.putArray("operations").add(item);
            var document = JSON.writeValueAsString(model);
            artifact = new CatalogArtifact(document, StudioWorkspace.digest(document.getBytes(StandardCharsets.UTF_8)));
            server.start();
        } catch (IOException | RuntimeException failure) {
            server.stop(0);
            throw failure;
        }
    }

    CatalogArtifact artifact() {
        return artifact;
    }

    private static void respond(HttpExchange exchange, String method, String path, int status, byte[] body) throws IOException {
        try (exchange) {
            if (!path.equals(exchange.getRequestURI().getRawPath()) || !method.equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(404, -1);
            } else if (body.length == 0 || "HEAD".equals(method)) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        }
    }

    private static final class SampleBudget {
        private int nodes;

        int visit(int depth) {
            if (depth > 16 || ++nodes > MAX_SAMPLE_NODES) {
                throw new IllegalArgumentException("The schema exceeds the synthetic response budget.");
            }
            return nodes;
        }
    }

    private static JsonNode sample(JsonNode schema, int depth, SampleBudget budget) {
        int position = budget.visit(depth);
        if (schema.isObject() && schema.isEmpty()) {
            return JSON.getNodeFactory().numberNode(position);
        }
        if (schema.has("const")) {
            return schema.get("const");
        }
        if (schema.path("enum").isArray() && !schema.path("enum").isEmpty()) {
            return schema.path("enum").get(0);
        }
        var type = schema.path("type");
        if (type.isArray()) {
            type = type.valueStream().filter(value -> !"null".equals(value.textValue())).findFirst().orElse(type.get(0));
        }
        return switch (type.asText("null")) {
            case "object" -> {
                var value = JSON.createObjectNode();
                var fields = schema.path("properties").properties();
                for (var field : fields) {
                    if (!field.getValue().path("writeOnly").booleanValue()) {
                        value.set(field.getKey(), sample(field.getValue(), depth + 1, budget));
                    }
                }
                yield value;
            }
            case "array" -> {
                var list = JSON.createArrayNode();
                var items = schema.path("items");
                int minimum = Math.max(0, schema.path("minItems").asInt(schema.path("maxItems").asInt(1) == 0 ? 0 : 1));
                int size = items.isObject() && items.isEmpty() ? minimum : Math.min(12, minimum);
                for (int index = 0; index < size; index++) {
                    list.add(sample(items, depth + 1, budget));
                }
                yield list;
            }
            case "boolean" -> JSON.getNodeFactory().booleanNode(true);
            case "number", "integer" -> {
                var minimum = schema.path("exclusiveMinimum");
                var maximum = schema.path("exclusiveMaximum");
                BigDecimal number = minimum.isNumber() ? minimum.decimalValue().add(BigDecimal.ONE)
                        : schema.path("minimum").isNumber() ? schema.path("minimum").decimalValue().add(minimum.booleanValue() ? BigDecimal.ONE : BigDecimal.ZERO)
                        : maximum.isNumber() ? maximum.decimalValue().subtract(BigDecimal.ONE)
                        : schema.path("maximum").isNumber() ? schema.path("maximum").decimalValue().subtract(maximum.booleanValue() ? BigDecimal.ONE : BigDecimal.ZERO)
                        : BigDecimal.ONE;
                yield "integer".equals(type.textValue()) ? JSON.getNodeFactory().numberNode(number.setScale(0, RoundingMode.CEILING).toBigInteger())
                        : JSON.getNodeFactory().numberNode(number);
            }
            case "string" -> JSON.getNodeFactory().textNode(switch (schema.path("format").asText("")) {
                case "uri" -> "urn:example:sample";
                case "date" -> "2026-01-01";
                case "date-time" -> "2026-01-01T00:00:00Z";
                default -> "x".repeat(Math.max(0, Math.min(256, schema.path("minLength").asInt(
                        schema.path("maxLength").asInt(1) == 0 ? 0 : 1))));
            });
            default -> JSON.nullNode();
        };
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
