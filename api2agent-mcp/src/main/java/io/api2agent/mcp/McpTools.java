package io.api2agent.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.InputFormat;
import com.networknt.schema.OutputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.dialect.Dialects;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.SecuredInvocation;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

final class McpTools {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,128}");
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDialect(Dialects.getDraft202012());

    private McpTools() {}

    static List<SyncToolSpecification> reviewed(SecuredInvocation invocation, Map<String, String> descriptions) throws IOException {
        var tools = new TreeMap<String, SyncToolSpecification>();
        for (var operation : invocation.reviewedReadOperations()) {
            String name = operation.name();
            if (!NAME.matcher(name).matches() || tools.containsKey(name)) {
                throw new IllegalArgumentException("Incompatible or duplicate reviewed MCP tool name.");
            }
            var input = input(operation);
            var output = output(operation);
            var inputValidator = compile(input);
            var outputValidator = compile(output);
            var tool = Tool.builder(name, McpEndpoint.SDK_JSON, input.toString())
                    .description(descriptions.getOrDefault(name, "Run the reviewed read " + name + "."))
                    .outputSchema(McpEndpoint.SDK_JSON, output.toString()).build();
            tools.put(name, new SyncToolSpecification(tool, (context, request) -> {
                var call = (McpEndpoint.Admitted) context.get(McpEndpoint.CONTEXT);
                if (!accepts(inputValidator, call.arguments())) {
                    return error(RestExecutor.Code.INVALID_ARGUMENTS, null);
                }
                var result = invocation.execute(call.authorization(), name, call.arguments());
                if (result.code() != null) {
                    return error(result.code(), result.upstreamStatus());
                }
                var value = McpEndpoint.JSON.createObjectNode().put("status", result.upstreamStatus());
                if (result.body() != null) {
                    value.set("body", result.body());
                }
                if (!accepts(outputValidator, value)) {
                    return error(RestExecutor.Code.RESPONSE_SCHEMA_MISMATCH, result.upstreamStatus());
                }
                return CallToolResult.builder().isError(false).structuredContent(McpEndpoint.SDK_JSON, value.toString())
                        .content(List.of(TextContent.builder(value.toString()).build())).build();
            }));
        }
        if (!tools.keySet().containsAll(descriptions.keySet())) {
            throw new IllegalArgumentException("Description refers to an unavailable MCP tool.");
        }
        return List.copyOf(tools.values());
    }

    private static Schema compile(ObjectNode document) {
        var schema = SCHEMAS.getSchema(document.toString(), InputFormat.JSON);
        schema.initializeValidators();
        return schema;
    }

    private static boolean accepts(Schema schema, JsonNode value) {
        return Boolean.TRUE.equals(schema.validate(value.toString(), InputFormat.JSON, OutputFormat.BOOLEAN));
    }

    private static CallToolResult error(RestExecutor.Code code, Integer status) {
        String message = status == null ? code.name() : code.name() + " (" + status + ")";
        return CallToolResult.builder().isError(true).content(List.of(TextContent.builder(message).build())).build();
    }

    private static ObjectNode input(RestExecutor.ToolOperation operation) throws IOException {
        var root = closedObject();
        var parameters = closedObject();
        var groups = new TreeMap<String, ObjectNode>();
        for (var parameter : operation.parameters().stream()
                .sorted(java.util.Comparator.comparing(io.api2agent.core.OperationCatalog.Parameter::name)).toList()) {
            String name = switch (parameter.location()) {
                case "path", "query" -> parameter.location();
                case "header" -> "headers";
                case "cookie" -> "cookies";
                default -> throw new IllegalArgumentException("Unsupported MCP tool parameter location.");
            };
            var group = groups.computeIfAbsent(name, ignored -> closedObject());
            var shape = convert(parameter.schema().dialect(), parameter.schema().json());
            property(group, parameter.name(), shape, parameter.required());
        }
        groups.forEach((name, group) -> property(parameters, name, group, group.has("required")));
        if (!groups.isEmpty()) {
            property(root, "parameters", parameters, parameters.has("required"));
        }
        return root;
    }

    private static ObjectNode output(RestExecutor.ToolOperation operation) throws IOException {
        var root = McpEndpoint.JSON.createObjectNode().put("type", "object");
        var branches = root.putArray("oneOf");
        for (var response : operation.responses()) {
            var branch = closedObject();
            property(branch, "status", McpEndpoint.JSON.createObjectNode().put("const", response.status()), true);
            if (response.projectedSchema() != null) {
                property(branch, "body", convert(response.dialect(), response.projectedSchema()), true);
            }
            branches.add(branch);
        }
        return root;
    }

    private static ObjectNode closedObject() {
        var shape = McpEndpoint.JSON.createObjectNode().put("type", "object").put("additionalProperties", false);
        shape.putObject("properties");
        return shape;
    }

    private static void property(ObjectNode object, String name, JsonNode value, boolean required) {
        ((ObjectNode) object.get("properties")).set(name, value);
        if (required) {
            object.withArray("required").add(name);
        }
    }

    private static ObjectNode convert(String dialect, String encoded) throws IOException {
        var shape = (ObjectNode) McpEndpoint.JSON.readTree(encoded);
        switch (dialect) {
            case "openapi-3.0" -> convert30(shape);
            case "https://spec.openapis.org/oas/3.1/dialect/base" -> { }
            default -> throw new IllegalArgumentException("Unsupported MCP tool schema dialect.");
        }
        return shape;
    }

    private static void convert30(ObjectNode shape) {
        var nullable = shape.remove("nullable");
        if (nullable != null && nullable.booleanValue()) {
            String type = shape.path("type").textValue();
            if (type == null) {
                throw new IllegalArgumentException("Nullable MCP tool schema requires an explicit type.");
            }
            shape.putArray("type").add(type).add("null");
        }
        for (String bound : List.of("Minimum", "Maximum")) {
            String keyword = "exclusive" + bound;
            var exclusive = shape.remove(keyword);
            if (exclusive != null && exclusive.booleanValue()) {
                var limit = shape.remove(bound.toLowerCase(java.util.Locale.ROOT));
                if (limit == null || !limit.isNumber()) {
                    throw new IllegalArgumentException("Exclusive MCP tool schema bound requires a number.");
                }
                shape.set(keyword, limit);
            }
        }
        for (String keyword : Set.of("items", "additionalProperties")) {
            if (shape.get(keyword) instanceof ObjectNode nested) {
                convert30(nested);
            }
        }
        shape.path("properties").forEach(property -> convert30((ObjectNode) property));
    }
}
