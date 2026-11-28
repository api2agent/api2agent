package io.api2agent.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.util.HashSet;
import java.util.Set;
import static io.api2agent.openapi.OpenApiFields.require;

final class LocalReferences {
    private static final Set<String> METHODS = Set.of("get", "put", "post", "delete", "options",
            "head", "patch", "trace");
    private final JsonNode document;
    private final Set<String> active = new HashSet<>();
    private int visited;

    LocalReferences(JsonNode document) {
        this.document = document;
    }

    JsonNode resolve() throws InvalidOpenApiException {
        return resolve(document, Context.DOCUMENT, 0);
    }

    private JsonNode resolve(JsonNode value, Context context, int depth) throws InvalidOpenApiException {
        require(depth <= 32 && ++visited <= 16384, "Expanded document exceeds the reference limits.");
        if (context == Context.METADATA) {
            return value;
        }
        if (value.isObject() && value.has("$ref") && context.component != null) {
            var ref = value.get("$ref");
            require(value.size() == 1 && ref.isTextual(), "References with sibling fields are unsupported.");
            String pointer = ref.textValue();
            require(pointer.matches("#/components/" + context.component + "/[A-Za-z0-9._-]+"),
                    "Reference must point to a local component of the expected type.");
            require(context != Context.PATH_ITEM || document.path("openapi").asText().startsWith("3.1."),
                    "Path item components require OpenAPI 3.1.");
            var target = document.at(pointer.substring(1));
            require(!target.isMissingNode() && target.isObject(), "Unresolved local reference.");
            require(active.add(pointer), "Cyclic local reference.");
            try {
                return resolve(target, context, depth + 1);
            } finally {
                active.remove(pointer);
            }
        }
        if (value.isObject()) {
            var result = JsonNodeFactory.instance.objectNode();
            for (var field : value.properties()) {
                result.set(field.getKey(), resolve(field.getValue(), context.field(field.getKey()), depth + 1));
            }
            return result;
        }
        if (value.isArray()) {
            var result = JsonNodeFactory.instance.arrayNode();
            for (var item : value) {
                Context itemContext = switch (context) {
                    case PARAMETERS -> Context.PARAMETER;
                    case SCHEMA_LIST -> Context.SCHEMA;
                    default -> Context.OPAQUE;
                };
                result.add(resolve(item, itemContext, depth + 1));
            }
            return result;
        }
        return value;
    }

    private enum Context {
        DOCUMENT, COMPONENTS, PATHS, PARAMETERS, PARAMETER_MAP, RESPONSES, BODIES, SECURITY_SCHEMES,
        SCHEMAS, SCHEMA_LIST, MEDIA_TYPES, MEDIA, OPERATION, METADATA, OPAQUE,
        PATH_ITEM("pathItems"), PARAMETER("parameters"), RESPONSE("responses"),
        BODY("requestBodies"), SECURITY_SCHEME("securitySchemes"), SCHEMA("schemas");

        private final String component;

        Context() {
            this(null);
        }

        Context(String component) {
            this.component = component;
        }

        Context field(String field) throws InvalidOpenApiException {
            if (this == OPAQUE) {
                require(!field.equals("$ref"), "Reference is unsupported in this location.");
                return OPAQUE;
            }
            return switch (this) {
                case DOCUMENT -> switch (field) {
                    case "paths" -> PATHS;
                    case "components" -> COMPONENTS;
                    default -> OPAQUE;
                };
                case COMPONENTS -> switch (field) {
                    case "schemas" -> SCHEMAS;
                    case "parameters" -> PARAMETER_MAP;
                    case "responses" -> RESPONSES;
                    case "requestBodies" -> BODIES;
                    case "securitySchemes" -> SECURITY_SCHEMES;
                    case "pathItems" -> PATHS;
                    default -> OPAQUE;
                };
                case PATHS -> PATH_ITEM;
                case PATH_ITEM -> field.equals("parameters") ? PARAMETERS : METHODS.contains(field) ? OPERATION : OPAQUE;
                case OPERATION -> switch (field) {
                    case "parameters" -> PARAMETERS;
                    case "responses" -> RESPONSES;
                    case "requestBody" -> BODY;
                    default -> OPAQUE;
                };
                case PARAMETER_MAP -> PARAMETER;
                case RESPONSES -> RESPONSE;
                case BODIES -> BODY;
                case SECURITY_SCHEMES -> SECURITY_SCHEME;
                case SCHEMAS -> SCHEMA;
                case MEDIA_TYPES -> MEDIA;
                case MEDIA, PARAMETER -> switch (field) {
                    case "schema" -> SCHEMA;
                    case "example", "examples" -> METADATA;
                    default -> OPAQUE;
                };
                case BODY, RESPONSE -> field.equals("content") ? MEDIA_TYPES : OPAQUE;
                case SCHEMA -> switch (field) {
                    case "properties" -> SCHEMAS;
                    case "items", "additionalProperties" -> SCHEMA;
                    case "allOf", "anyOf", "oneOf", "prefixItems" -> SCHEMA_LIST;
                    case "not" -> SCHEMA;
                    case "default", "enum", "example", "examples" -> METADATA;
                    default -> OPAQUE;
                };
                default -> OPAQUE;
            };
        }
    }
}
