package io.api2agent.mcp;

import io.api2agent.rest.RestExecutor;
import io.api2agent.security.SecuredInvocation;
import io.api2agent.transport.ReadSchemas;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

final class McpTools {
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_.-]{1,128}");

    private McpTools() {}

    static List<SyncToolSpecification> reviewed(SecuredInvocation invocation, Map<String, String> descriptions) throws IOException {
        var tools = new TreeMap<String, SyncToolSpecification>();
        for (var operation : invocation.reviewedOperations()) {
            String name = operation.name();
            if (!NAME.matcher(name).matches() || tools.containsKey(name)) {
                throw new IllegalArgumentException("Incompatible or duplicate reviewed MCP tool name.");
            }
            var input = ReadSchemas.input(operation);
            var output = ReadSchemas.output(operation);
            var inputValidator = ReadSchemas.compile(input);
            var outputValidator = ReadSchemas.compile(output);
            var action = "POST".equals(operation.method()) ? "POST" : "read";
            var tool = Tool.builder(name, McpEndpoint.SDK_JSON, input.toString())
                    .description(descriptions.getOrDefault(name, "Run the reviewed " + action + " " + name + "."))
                    .outputSchema(McpEndpoint.SDK_JSON, output.toString()).build();
            tools.put(name, new SyncToolSpecification(tool, (context, request) -> {
                var call = (McpEndpoint.Admitted) context.get(McpEndpoint.CONTEXT);
                if (!ReadSchemas.accepts(inputValidator, call.arguments())) {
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
                if (!ReadSchemas.accepts(outputValidator, value)) {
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

    private static CallToolResult error(RestExecutor.Code code, Integer status) {
        String message = status == null ? code.name() : code.name() + " (" + status + ")";
        return CallToolResult.builder().isError(true).content(List.of(TextContent.builder(message).build())).build();
    }
}
