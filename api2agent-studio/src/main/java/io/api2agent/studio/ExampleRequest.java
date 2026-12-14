package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Operation;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.api2agent.studio.StudioJson.JSON;

record ExampleRequest(ObjectNode rules, ObjectNode properties, List<String> required, Map<String, Object> sample,
                      String keyHeader, Set<String> settings, List<String> scopes, boolean session) {
    private static final Set<String> SHAPE = Set.of("type", "properties", "required", "items", "enum", "format",
            "minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems", "additionalProperties", "default");
    private static final Set<String> UNSAFE_NAMES = Set.of("__proto__", "prototype", "constructor");
    private static final BigDecimal MAX_INTEGER = BigDecimal.valueOf(ExampleConversion.SAFE_INTEGER);
    private static final String PASSWORD = "AGENT_UPSTREAM_PASSWORD";
    private static final String API_KEY = "AGENT_UPSTREAM_API_KEY";
    private static final String ACCESS_TOKEN = "AGENT_UPSTREAM_ACCESS_TOKEN";

    static ExampleRequest forOperation(Operation operation, boolean legacy) throws IOException {
        var rules = JSON.createObjectNode();
        var properties = JSON.createObjectNode();
        var required = new ArrayList<String>();
        var sample = new java.util.LinkedHashMap<String, Object>();
        var sampleBudget = new SampleBudget();
        var settings = new java.util.TreeSet<String>();
        var security = legacy ? new Security("", false, List.of()) : security(operation);
        boolean session = !legacy && operation.pathTemplate().matches("(?i).*/(?:log(?:in|out)|sign-?(?:in|out))/?");
        boolean sensitive = !legacy && (session || !Set.of("GET", "HEAD").contains(operation.method()));
        var names = new HashSet<String>();
        if (operation.requestBody() != null) names.add("body");
        if (!legacy) {
            for (var input : operation.parameters()) {
                String name = input.name();
                require(names.add(name) && !UNSAFE_NAMES.contains(name), "Conflicting or unsupported argument name.");
                if ("path".equals(input.location())) {
                    require(!QuickConversion.credentialName(name), "Credential-bearing path arguments are unsupported.");
                    continue;
                }
                var schema = shape(JSON.readTree(input.schema().json()), settings);
                boolean secret = QuickConversion.credentialName(name);
                boolean query = "query".equals(input.location());
                require(query || "header".equals(input.location()) && secret,
                        "Only query parameters and configured credential headers are supported.");
                require(schema.path("type").asText().equals("string") || query && !secret
                                && schema.path("type").asText().equals("array") && schema.path("items").path("type").asText().equals("string"),
                        "Only string or string-array query parameters and string credential headers are supported.");
                require(!secret || !schema.has("enum"), "A credential constraint cannot embed credential values.");
                var rule = rules.withObjectProperty(query ? "query" : "headers").putObject(name);
                rule.set("schema", schema);
                rule.put("explode", input.explode()).put("required", input.required() || session && secret);
                if (secret) {
                    String setting = setting(name);
                    settings.add(setting);
                    rule.put("setting", setting);
                } else {
                    properties.set(name, schema);
                    if (input.required()) required.add(name);
                    if (input.required() || session) {
                        sampleBudget.field(name);
                        sample.put(name, sample(schema, sampleBudget));
                    }
                }
            }
            if (operation.requestBody() != null) {
                var definition = operation.requestBody();
                var body = rules.putObject("body").put("mediaType", definition.mediaType()).put("required", definition.required());
                var schema = definition.schema() == null
                        ? JSON.createObjectNode().put("type", "string").put("format", "byte")
                        : shape(JSON.readTree(definition.schema().json()), settings);
                body.set("schema", schema);
                var exposed = publicSchema(schema);
                properties.set("body", exposed);
                if (definition.required()) required.add("body");
                try {
                    sampleBudget.field("body");
                    sample.put("body", definition.schema() == null
                            ? JSON.getNodeFactory().textNode("ZXhhbXBsZQ==") : sample(exposed, sampleBudget));
                } catch (SampleLimit exceeded) {
                    if (definition.required()) throw exceeded;
                }
            }
        }
        if (!security.key().isEmpty()) settings.add(API_KEY);
        if (security.bearer()) settings.add(ACCESS_TOKEN);
        if (sensitive) rules.put("sensitive", true);
        if (security.bearer()) rules.put("bearer", true);
        if (!settings.isEmpty()) rules.put("requiresHttps", true);
        if (!settings.isEmpty() || sensitive) rules.put("callerProtected", true);
        return new ExampleRequest(rules, properties, required, sample, security.key(), Set.copyOf(settings), security.scopes(), session);
    }

    private static Security security(Operation operation) {
        if (QuickConversion.allowsAnonymous(operation)) return new Security("", false, List.of());
        var security = operation.security();
        var single = security.alternatives().stream().filter(alternative -> alternative.size() == 1)
                .map(alternative -> alternative.entrySet().iterator().next()).toList();
        for (var requirement : single) {
            var scheme = security.schemes().get(requirement.getKey());
            if ("apiKey".equals(scheme.type()) && "header".equals(scheme.location())) {
                return new Security(scheme.name(), false, List.of());
            }
        }
        for (var requirement : single) {
            var scheme = security.schemes().get(requirement.getKey());
            if (Set.of("oauthBearer", "bearer", "clientCredentials").contains(scheme.type())) {
                return new Security("", true, requirement.getValue());
            }
        }
        throw new IllegalArgumentException("Requires anonymous access, a header API key, or a single OAuth or bearer credential.");
    }

    private static ObjectNode shape(JsonNode input, Set<String> settings) {
        require(input.isObject() && input.properties().stream().allMatch(field -> SHAPE.contains(field.getKey())),
                "The example does not support one of the request schema constraints.");
        String type = input.path("type").asText("");
        require(Set.of("object", "array", "string", "boolean", "integer").contains(type),
                "Unsupported request schema type.");
        var schema = (ObjectNode) input.deepCopy();
        schema.remove("default");
        if (schema.has("format")) {
            String format = schema.path("format").asText();
            require("integer".equals(type) && Set.of("int32", "int64").contains(format)
                    || "string".equals(type) && Set.of("uri", "date", "date-time").contains(format),
                    "Unsupported request schema format.");
        }
        require(!schema.has("enum") || Set.of("string", "boolean", "integer").contains(type)
                && schema.path("enum").valueStream().allMatch(value -> switch (type) {
                    case "string" -> value.isTextual();
                    case "boolean" -> value.isBoolean();
                    case "integer" -> value.isIntegralNumber() && value.decimalValue().abs().compareTo(MAX_INTEGER) <= 0;
                    default -> false;
                }), "Unsupported request enum.");
        if ("integer".equals(type)) {
            boolean int32 = "int32".equals(schema.path("format").asText());
            var lower = int32 ? BigDecimal.valueOf(Integer.MIN_VALUE) : MAX_INTEGER.negate();
            var upper = int32 ? BigDecimal.valueOf(Integer.MAX_VALUE) : MAX_INTEGER;
            if (schema.has("minimum")) lower = lower.max(schema.get("minimum").decimalValue());
            if (schema.has("maximum")) upper = upper.min(schema.get("maximum").decimalValue());
            String invalidRange = "Request integer bounds must include a safely representable integer.";
            require(lower.compareTo(upper) <= 0, invalidRange);
            lower = integerBound(lower, true);
            upper = integerBound(upper, false);
            require(lower.compareTo(upper) <= 0, invalidRange);
            schema.put("minimum", lower.longValueExact()).put("maximum", upper.longValueExact());
        }
        if ("array".equals(type)) {
            require(input.path("minItems").asInt(0) <= Math.min(512, input.path("maxItems").asInt(512)),
                    "Request arrays must allow a size within the example limit.");
            schema.set("items", shape(input.path("items"), settings));
        } else if ("object".equals(type)) {
            require(!input.has("additionalProperties") || input.path("additionalProperties").isBoolean(),
                    "Typed additional request properties are unsupported.");
            require(!input.path("additionalProperties").asBoolean(),
                    "Arbitrary additional request properties are unsupported.");
            schema.put("additionalProperties", false);
            var fields = schema.putObject("properties");
            for (var field : input.path("properties").properties()) {
                String name = field.getKey();
                require(!UNSAFE_NAMES.contains(name), "Unsupported request property name.");
                var property = shape(field.getValue(), settings);
                if (QuickConversion.credentialName(name)) {
                    require(property.path("type").asText().equals("string") && !property.has("enum"),
                            "A credential property must be an unconstrained string or have string size limits.");
                    String setting = setting(name);
                    settings.add(setting);
                    property.put("setting", setting);
                }
                fields.set(name, property);
            }
            require(input.path("required").valueStream().allMatch(name -> fields.has(name.asText())),
                    "Required request properties must have a declared schema.");
        }
        return schema;
    }

    private static BigDecimal integerBound(BigDecimal value, boolean ceiling) {
        if (value.abs().compareTo(BigDecimal.ONE) < 0) {
            int sign = value.signum();
            return BigDecimal.valueOf(ceiling ? Math.max(sign, 0) : Math.min(sign, 0));
        }
        return value.setScale(0, ceiling ? RoundingMode.CEILING : RoundingMode.FLOOR);
    }

    private static ObjectNode publicSchema(JsonNode source) {
        var schema = (ObjectNode) source.deepCopy();
        if (schema.has("items")) schema.set("items", publicSchema(schema.get("items")));
        if (schema.has("properties")) {
            var fields = schema.putObject("properties");
            source.get("properties").properties().stream().filter(field -> !field.getValue().has("setting"))
                    .forEach(field -> fields.set(field.getKey(), publicSchema(field.getValue())));
            if (source.has("required")) {
                var required = schema.putArray("required");
                source.get("required").valueStream().filter(name -> fields.has(name.asText())).forEach(required::add);
            }
        }
        return schema;
    }

    private static JsonNode sample(JsonNode schema, SampleBudget budget) {
        budget.reserve(24);
        if (schema.path("enum").isArray()) {
            var value = schema.path("enum").get(0);
            budget.reserve(value.toString().length() * 3);
            return value;
        }
        var factory = JSON.getNodeFactory();
        return switch (schema.path("type").asText()) {
            case "array" -> {
                int minimum = schema.path("minItems").asInt(0);
                int count = Math.clamp(1, minimum, schema.path("maxItems").asInt(512));
                var result = factory.arrayNode();
                int available = budget.available;
                try {
                    for (int index = 0; index < count; index++) {
                        result.add(sample(schema.path("items"), budget));
                    }
                    yield result;
                } catch (SampleLimit exceeded) {
                    if (minimum > 0) throw exceeded;
                    budget.available = available;
                    yield factory.arrayNode();
                }
            }
            case "object" -> {
                var result = factory.objectNode();
                schema.path("required").forEach(name -> {
                    budget.field(name.asText());
                    result.set(name.asText(), sample(schema.path("properties").path(name.asText()), budget));
                });
                yield result;
            }
            case "integer" -> factory.numberNode(Math.clamp(1L, schema.path("minimum").asLong(-ExampleConversion.SAFE_INTEGER),
                    schema.path("maximum").asLong(ExampleConversion.SAFE_INTEGER)));
            case "boolean" -> factory.booleanNode(false);
            default -> factory.textNode(switch (schema.path("format").asText()) {
                case "date" -> "2026-01-01";
                case "date-time" -> "2026-01-01T12:00:00Z";
                case "uri" -> "https://example.test";
                default -> "example";
            });
        };
    }

    private static String setting(String name) {
        if (name.equalsIgnoreCase("password")) return PASSWORD;
        if (name.equalsIgnoreCase("api_key")) return API_KEY;
        return "AGENT_UPSTREAM_PARAMETER_" + name.replaceAll("([a-z0-9])([A-Z])", "$1_$2")
                .replaceAll("[^A-Za-z0-9]+", "_").toUpperCase(Locale.ROOT);
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalArgumentException(reason);
    }

    private static final class SampleBudget {
        private int available = 16_384;

        void reserve(int size) {
            available -= size;
            if (available < 0) throw new SampleLimit();
        }

        void field(String name) {
            reserve(4 + JSON.getNodeFactory().textNode(name).toString().length() * 3);
        }
    }

    private static final class SampleLimit extends IllegalArgumentException {
        SampleLimit() {
            super("The generated request sample exceeds the size limit.");
        }
    }

    private record Security(String key, boolean bearer, List<String> scopes) {}
}
