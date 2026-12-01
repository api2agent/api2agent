package io.api2agent.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.util.JsonFormat;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.SecuredInvocation;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.a2aproject.sdk.grpc.CancelTaskRequest;
import org.a2aproject.sdk.grpc.GetTaskRequest;
import org.a2aproject.sdk.grpc.ListTasksRequest;
import org.a2aproject.sdk.grpc.Message;
import org.a2aproject.sdk.grpc.Part;
import org.a2aproject.sdk.grpc.Role;
import org.a2aproject.sdk.grpc.SendMessageRequest;
import org.a2aproject.sdk.grpc.SendMessageResponse;

import static io.api2agent.a2a.A2aEndpoint.JSON;
import static io.api2agent.a2a.A2aEndpoint.MEDIA;

final class A2aRpc {
    private static final Set<String> ENVELOPE = Set.of("jsonrpc", "id", "method", "params");
    private static final JsonFormat.Parser PROTO = JsonFormat.parser();
    private static final JsonFormat.Printer WIRE = JsonFormat.printer().omittingInsignificantWhitespace();
    private final A2aReads reads;
    private final String extension;

    record Reply(int status, ObjectNode body) {}

    A2aRpc(A2aReads reads, String extension) {
        this.reads = reads;
        this.extension = extension;
    }

    Reply dispatch(SecuredInvocation.Caller caller, List<String> authorization, boolean version, boolean activated,
                   byte[] bytes) throws IOException {
        JsonNode request;
        try {
            request = JSON.readTree(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
        } catch (IOException malformed) {
            return error(400, null, -32700, "Parse error.");
        }
        if (request == null || request.isMissingNode()) {
            return error(400, null, -32700, "Parse error.");
        }
        var id = request.get("id");
        var method = request.path("method");
        boolean validId = id != null && (id.isTextual() || id.isNumber() || id.isNull());
        if (!request.isObject() || !"2.0".equals(request.path("jsonrpc").textValue())
                || !method.isTextual() || method.textValue().isBlank() || id != null && !validId
                || request.properties().stream().anyMatch(field -> !ENVELOPE.contains(field.getKey()))) {
            return error(400, validId ? id : null, -32600, "Invalid request.");
        }
        var params = request.path("params");
        if (!params.isMissingNode() && !params.isObject() && !params.isArray()) {
            return error(400, id, -32600, "Invalid request.");
        }
        if (id == null) {
            return new Reply(204, null);
        }
        if (!version) {
            return standard(id, -32009, "Use A2A version 1.0.", "VERSION_NOT_SUPPORTED");
        }
        if (!activated) {
            return standard(id, -32008, "Declare the required structured invocation extension.", "EXTENSION_SUPPORT_REQUIRED");
        }
        if (params.isArray()) {
            return invalid(id);
        }
        if (params.isMissingNode()) {
            params = JSON.createObjectNode();
        }
        try {
            return switch (method.textValue()) {
                case "SendMessage" -> send(id, params, caller, authorization);
                case "GetTask" -> task(id, params, false);
                case "CancelTask" -> task(id, params, true);
                case "ListTasks" -> list(id, params);
                case "SendStreamingMessage", "SubscribeToTask", "GetExtendedAgentCard" ->
                        standard(id, -32004, "Operation is unsupported by this agent.", "UNSUPPORTED_OPERATION");
                case "CreateTaskPushNotificationConfig", "GetTaskPushNotificationConfig",
                     "ListTaskPushNotificationConfigs", "DeleteTaskPushNotificationConfig" ->
                        standard(id, -32003, "Push notifications are unsupported.", "PUSH_NOTIFICATION_NOT_SUPPORTED");
                default -> error(200, id, -32601, "Method not found.");
            };
        } catch (InvalidProtocolBufferException invalid) {
            return invalid(id);
        }
    }

    private Reply send(JsonNode id, JsonNode params, SecuredInvocation.Caller caller, List<String> authorization)
            throws IOException {
        var message = params.path("message");
        var parts = message.path("parts");
        var part = parts.path(0);
        if (!message.isObject() || !"ROLE_USER".equals(message.path("role").textValue())
                || !nonblankText(message.path("messageId")) || !parts.isArray() || parts.size() != 1 || !part.isObject()) {
            return invalid(id);
        }
        if (!part.has("data") || !MEDIA.equals(part.path("mediaType").textValue())
                || part.has("text") || part.has("url") || part.has("raw")) {
            return standard(id, -32005, "Send one application/json data part.", "CONTENT_TYPE_NOT_SUPPORTED");
        }
        if (!(part.get("data") instanceof ObjectNode data) || !nonblankText(data.path("operation"))) {
            return invalid(id);
        }
        var shape = (ObjectNode) params.deepCopy();
        ((ObjectNode) shape.at("/message/parts/0")).putObject("data");
        var typed = SendMessageRequest.newBuilder();
        PROTO.merge(shape.toString(), typed);
        var submitted = typed.getMessage();
        if (!submitted.getExtensionsList().contains(extension)) {
            return invalid(id);
        }
        if (!submitted.getTaskId().isEmpty()) {
            return taskMissing(id);
        }
        if (!submitted.getContextId().isEmpty() || submitted.getReferenceTaskIdsCount() != 0 || !typed.getTenant().isEmpty()) {
            return standard(id, -32004, "Send a single synchronous message without conversation state.", "UNSUPPORTED_OPERATION");
        }
        var configuration = typed.getConfiguration();
        if (configuration.hasTaskPushNotificationConfig()) {
            return standard(id, -32003, "Push notifications are unsupported.", "PUSH_NOTIFICATION_NOT_SUPPORTED");
        }
        var modes = configuration.getAcceptedOutputModesList();
        if (!modes.isEmpty() && !modes.contains(MEDIA)) {
            return standard(id, -32005, "Accept application/json output.", "CONTENT_TYPE_NOT_SUPPORTED");
        }
        if (configuration.hasHistoryLength() && configuration.getHistoryLength() < 0) {
            return invalid(id);
        }
        var arguments = data.deepCopy();
        var result = reads.invoke(caller, authorization, arguments.remove("operation").textValue(), arguments);
        if (result.code() != null) {
            return invocationError(id, result);
        }
        var reply = Message.newBuilder().setMessageId(UUID.randomUUID().toString()).setContextId(UUID.randomUUID().toString())
                .setRole(Role.ROLE_AGENT).addExtensions(extension).addParts(Part.newBuilder().setMediaType(MEDIA));
        var wire = envelope(id);
        var payload = JSON.readTree(WIRE.print(SendMessageResponse.newBuilder().setMessage(reply)));
        ((ObjectNode) payload.at("/message/parts/0")).set("data", A2aReads.projected(result));
        wire.set("result", payload);
        return new Reply(200, wire);
    }

    private static Reply task(JsonNode id, JsonNode params, boolean cancel) throws InvalidProtocolBufferException {
        if (!nonblankText(params.path("id"))) {
            return invalid(id);
        }
        if (cancel) {
            var task = CancelTaskRequest.newBuilder();
            PROTO.merge(params.toString(), task);
        } else {
            var task = GetTaskRequest.newBuilder();
            PROTO.merge(params.toString(), task);
            if (task.hasHistoryLength() && task.getHistoryLength() < 0) {
                return invalid(id);
            }
        }
        return taskMissing(id);
    }

    private static Reply list(JsonNode id, JsonNode params) throws InvalidProtocolBufferException {
        var query = ListTasksRequest.newBuilder();
        PROTO.merge(params.toString(), query);
        int pageSize = query.hasPageSize() ? query.getPageSize() : 50;
        if (pageSize < 1 || pageSize > 100 || !query.getPageToken().isEmpty()
                || !query.getTenant().isEmpty() || query.hasHistoryLength() && query.getHistoryLength() < 0) {
            return invalid(id);
        }
        var reply = envelope(id);
        var page = reply.putObject("result").put("nextPageToken", "").put("pageSize", pageSize).put("totalSize", 0);
        page.putArray("tasks");
        return new Reply(200, reply);
    }

    private static boolean nonblankText(JsonNode value) {
        return value.isTextual() && !value.textValue().isBlank();
    }

    private static Reply taskMissing(JsonNode id) {
        return standard(id, -32001, "Task not found.", "TASK_NOT_FOUND");
    }

    private static Reply invalid(JsonNode id) {
        return error(200, id, -32602, "Invalid parameters. Use the reviewed structured invocation contract.");
    }

    private static Reply invocationError(JsonNode id, RestExecutor.Result failure) {
        return switch (failure.code()) {
            case AUTHENTICATION_REQUIRED -> new Reply(401, null);
            case OPERATION_NOT_FOUND, ACCESS_DENIED -> extension(403, id, 1001, "Access denied.",
                    RestExecutor.Code.ACCESS_DENIED, null);
            case INVALID_ARGUMENTS -> invalid(id);
            case UNSUPPORTED_OPERATION ->
                    standard(id, -32004, "Operation is unsupported by this agent.", "UNSUPPORTED_OPERATION");
            case RATE_LIMIT_EXCEEDED -> failure.limit() == null
                    ? extension(200, id, 1002, "Reviewed read failed.", failure.code(), failure.upstreamStatus())
                    : extension(429, id, 1003, "Execution limit reached.", failure.code(), null);
            default -> extension(200, id, 1002, "Reviewed read failed.", failure.code(), failure.upstreamStatus());
        };
    }

    private static Reply extension(int http, JsonNode id, int code, String message, RestExecutor.Code outcome, Integer status) {
        var reply = error(http, id, code, message);
        var data = ((ObjectNode) reply.body().get("error")).putObject("data").put("code", outcome.name());
        if (status != null) {
            data.put("upstreamStatus", status);
        }
        return reply;
    }

    private static Reply standard(JsonNode id, int code, String message, String reason) {
        var reply = error(200, id, code, message);
        ((ObjectNode) reply.body().get("error")).putArray("data").addObject()
                .put("@type", "type.googleapis.com/google.rpc.ErrorInfo").put("reason", reason).put("domain", "a2a-protocol.org");
        return reply;
    }

    private static Reply error(int http, JsonNode id, int code, String message) {
        var response = envelope(id);
        response.putObject("error").put("code", code).put("message", message);
        return new Reply(http, response);
    }

    private static ObjectNode envelope(JsonNode id) {
        var response = JSON.createObjectNode().put("jsonrpc", "2.0");
        response.set("id", id);
        return response;
    }
}
