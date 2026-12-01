package io.api2agent.a2a;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.SecuredInvocation;
import io.api2agent.transport.ReadSchemas;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class A2aReads {
    private record Read(ObjectNode description, Schema input, Schema output) {}

    private final SecuredInvocation invocation;
    private final Map<String, Read> reads;

    A2aReads(SecuredInvocation invocation, Map<String, String> descriptions) throws IOException {
        this.invocation = invocation;
        var reviewed = new TreeMap<String, Read>();
        for (var operation : invocation.reviewedOperations()) {
            var name = operation.name();
            var input = ReadSchemas.input(operation);
            var output = ReadSchemas.output(operation);
            var action = "POST".equals(operation.method()) ? "POST" : "read";
            var entry = A2aEndpoint.JSON.createObjectNode().put("operationId", name)
                    .put("description", descriptions.getOrDefault(name, "Run the reviewed " + action + " " + name + "."));
            entry.set("inputSchema", input);
            entry.set("outputSchema", output);
            reviewed.put(name, new Read(entry, ReadSchemas.compile(input), ReadSchemas.compile(output)));
        }
        if (!reviewed.keySet().containsAll(descriptions.keySet())) {
            throw new IllegalArgumentException("Description refers to an unavailable A2A operation.");
        }
        reads = Collections.unmodifiableMap(reviewed);
    }

    ObjectNode catalog(SecuredInvocation.Caller caller) {
        var document = A2aEndpoint.JSON.createObjectNode().put("extension", A2aEndpoint.EXTENSION);
        var operations = document.putArray("operations");
        reads.forEach((name, read) -> {
            if (caller.discoverable(name)) {
                operations.add(read.description());
            }
        });
        return document;
    }

    RestExecutor.Result invoke(SecuredInvocation.Caller caller, List<String> authorization, String name, ObjectNode arguments) {
        long started = System.nanoTime();
        var read = reads.get(name);
        if (!caller.discoverable(name) || read == null) {
            return caller.reject(null, RestExecutor.Code.ACCESS_DENIED, started);
        }
        if (!A2aNumbers.representable(arguments) || !ReadSchemas.accepts(read.input(), arguments)) {
            return caller.reject(name, RestExecutor.Code.INVALID_ARGUMENTS, started);
        }
        return invocation.execute(authorization, name, arguments, result -> {
            var value = projected(result);
            return A2aNumbers.representable(value) && ReadSchemas.accepts(read.output(), value);
        });
    }

    static ObjectNode projected(RestExecutor.Result result) {
        var value = A2aEndpoint.JSON.createObjectNode().put("status", result.upstreamStatus());
        if (result.body() != null) {
            value.set("body", result.body());
        }
        return value;
    }
}
