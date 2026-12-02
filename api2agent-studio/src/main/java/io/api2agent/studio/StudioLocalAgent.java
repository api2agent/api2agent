package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.a2a.A2aEndpoint;
import io.api2agent.rest.RestExecutor;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.api2agent.studio.StudioJson.JSON;

public final class StudioLocalAgent implements AutoCloseable {
    public static final String CALLER = StudioProtocolRuntime.CALLER;
    private static final Duration EXCHANGE_TIMEOUT = Duration.ofSeconds(12);
    private final StudioProtocolRuntime runtime;
    private final AtomicBoolean closed = new AtomicBoolean();

    private StudioLocalAgent(StudioProtocolRuntime runtime) {
        this.runtime = runtime;
    }

    public static StudioLocalAgent start(RestExecutor executor, Set<String> protocols) throws IOException {
        return new StudioLocalAgent(new StudioProtocolRuntime(executor, protocols, false, true));
    }

    public ObjectNode addresses() throws IOException {
        return runtime.connection(0);
    }

    public ObjectNode connection() throws IOException {
        return connection(Duration.ofMinutes(15));
    }

    ObjectNode connection(Duration remaining) throws IOException {
        long seconds = Math.min(900, remaining.toSeconds());
        if (seconds < 1) throw new IOException("The local agent session has expired.");
        return runtime.connection(seconds);
    }

    public ObjectNode verify(String protocol, String operation, ObjectNode arguments) {
        return runtime.verify(protocol, operation, arguments);
    }

    ObjectNode inspect(String operation) throws IOException {
        return runtime.inspect(operation);
    }

    public static JsonNode callA2a(JsonNode connection, String operation, JsonNode arguments)
            throws IOException, InterruptedException {
        var endpoint = URI.create(connection.path("a2a").asText());
        if (!"https".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost())
                || endpoint.getPort() < 1 || endpoint.getPort() > 65_535 || endpoint.getRawUserInfo() != null
                || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                || !A2aEndpoint.PATH.equals(endpoint.getRawPath()) || !(arguments instanceof ObjectNode data)
                || data.has("operation")) {
            throw new IOException("Use a local A2A connection and object arguments.");
        }
        try (var client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(EXCHANGE_TIMEOUT)
                .sslContext(LocalTls.trust(connection.path("certificate").asText())).build()) {
            var cardRequest = HttpRequest.newBuilder(endpoint.resolve(A2aEndpoint.CARD_PATH)).timeout(EXCHANGE_TIMEOUT).GET().build();
            var card = exchange(client, cardRequest);
            if (card.path("supportedInterfaces").valueStream().noneMatch(item -> endpoint.toASCIIString().equals(item.path("url").asText())
                    && "1.0".equals(item.path("protocolVersion").asText()) && "JSONRPC".equals(item.path("protocolBinding").asText()))
                    || card.at("/capabilities/extensions").valueStream().noneMatch(item -> A2aEndpoint.EXTENSION.equals(item.path("uri").asText()))) {
                throw new IOException("The local Agent Card is incompatible.");
            }
            String id = UUID.randomUUID().toString();
            var request = StudioProtocolRuntime.a2aInvocation(id, operation, data, A2aEndpoint.EXTENSION);
            var builder = HttpRequest.newBuilder(endpoint).timeout(EXCHANGE_TIMEOUT).header("Content-Type", "application/json")
                    .header("Accept", "application/json").header("A2A-Version", "1.0").header("A2A-Extensions", A2aEndpoint.EXTENSION);
            var token = connection.path("a2aToken").asText();
            if (!token.isEmpty()) builder.header("Authorization", "Bearer " + token);
            var call = builder.POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(request))).build();
            var result = exchange(client, call);
            var response = result.at("/result/message/parts/0/data");
            if (!id.equals(result.path("id").asText()) || !response.isObject() || !response.path("status").isIntegralNumber()) {
                throw new IOException("The local A2A call did not return a successful operation result.");
            }
            return response;
        }
    }

    private static JsonNode exchange(HttpClient client, HttpRequest request) throws IOException, InterruptedException {
        var response = StudioProtocolRuntime.boundedExchange(client, request);
        if (response.statusCode() != 200) throw new IOException("The local agent rejected the request.");
        var body = JSON.readTree(response.body());
        if (body == null || !body.isObject()) throw new IOException("The local agent returned an invalid response.");
        return body;
    }

    @Override
    public void close() throws IOException {
        if (closed.compareAndSet(false, true)) runtime.close();
    }
}
