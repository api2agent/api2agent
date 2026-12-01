package io.api2agent.rest;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamWriteConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Parameter;
import io.api2agent.core.OperationCatalog.RequestBody;
import io.api2agent.core.OperationCatalog.Response;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.core.ReservedHeaders;
import io.api2agent.openapi.CatalogArtifact;
import java.io.IOException;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;

record ReviewedOperation(String operationId, String method, String pathTemplate, URI serverUrl,
                         List<Parameter> parameters, RequestBody requestBody, List<Response> responses,
                         Authentication authentication) {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .build();

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(40).maxNumberLength(128).maxStringLength(1_048_576).build());
        JSON.getFactory().setStreamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(40).build());
    }

    record Authentication(Map<String, SecurityScheme> schemes, Map<String, List<String>> scopes,
                          boolean noAuthentication, boolean sourceSecurityDeclared) {}

    record Prepared(ReviewedOperation operation, RestExecutor.Binding binding,
                    List<Arguments.Mapping> mappings, Map<Integer, Reply> replies, Shapes body) {}

    record Reply(Response response, Shapes shape, Projection output) {}

    static byte[] boundedJson(JsonNode node, int maximum) throws IOException {
        var bytes = new ByteArrayOutputStream();
        JSON.writeValue(new OutputStream() {
            private void requireCapacity(int length) throws IOException {
                if (length > maximum - bytes.size()) {
                    throw new IOException("Invocation exceeds its byte limit.");
                }
            }

            @Override
            public void write(int value) throws IOException {
                requireCapacity(1);
                bytes.write(value);
            }

            @Override
            public void write(byte[] buffer, int offset, int length) throws IOException {
                requireCapacity(length);
                bytes.write(buffer, offset, length);
            }
        }, node);
        return bytes.toByteArray();
    }

    static Map<String, Prepared> load(CatalogArtifact artifact, String reviewedDigest,
                                      Map<String, RestExecutor.Binding> bindings) throws IOException {
        if (artifact.canonicalJson().length() > 1_048_576) {
            throw new IllegalArgumentException("Artifact exceeds the execution limit.");
        }
        byte[] data = artifact.canonicalJson().getBytes(StandardCharsets.UTF_8);
        String actual = sha256(data);
        if (!actual.equals(artifact.sha256()) || !actual.equals(reviewedDigest)) {
            throw new IllegalArgumentException("Artifact digest differs from the review.");
        }
        JsonNode document = JSON.readTree(data);
        if (document.path("modelVersion").intValue() != 2
                || !"REVIEW_REQUIRED".equals(document.path("deploymentPolicy").textValue())
                || !document.path("operations").isArray()) {
            throw new IllegalArgumentException("Unsupported execution artifact.");
        }
        var result = new HashMap<String, Prepared>();
        var seen = new java.util.HashSet<String>();
        for (var node : document.path("operations")) {
            String id = node.path("operationId").textValue();
            if (id == null || !seen.add(id)) {
                throw new IllegalArgumentException("Invalid operation identity.");
            }
            var binding = bindings.get(id);
            if (binding != null) {
                var fields = ((ObjectNode) node).deepCopy();
                fields.remove("sourcePointer");
                var operation = JSON.treeToValue(fields, ReviewedOperation.class);
                result.put(id, operation.prepare(binding));
            }
        }
        if (!seen.containsAll(bindings.keySet())) {
            throw new IllegalArgumentException("Review refers to an unknown operation.");
        }
        return Map.copyOf(result);
    }

    private Prepared prepare(RestExecutor.Binding binding) throws IOException {
        var auth = authentication;
        if (!auth.schemes.keySet().equals(auth.scopes.keySet())
                || !auth.schemes.keySet().equals(binding.references().keySet())
                || auth.schemes.isEmpty() != auth.noAuthentication) {
            throw new IllegalArgumentException("Credential binding differs from the selected alternative.");
        }
        verifyCredentialPlacement();
        var mappings = new java.util.ArrayList<Arguments.Mapping>();
        for (var parameter : parameters) {
            var shape = new Shapes(parameter.schema(), false);
            var document = shape.document();
            if (document.isEmpty() || document.path("items") instanceof ObjectNode items && items.isEmpty()) {
                throw new IllegalArgumentException("Unconstrained HTTP parameter schema.");
            }
            mappings.add(new Arguments.Mapping(parameter, shape));
        }
        var replies = new HashMap<Integer, Reply>();
        for (var response : responses) {
            var shape = response.schema() == null ? null : new Shapes(response.schema(), true);
            var output = shape == null ? null : Projection.create(shape.document(), binding.outputPointers());
            if (replies.putIfAbsent(response.status(), new Reply(response, shape, output)) != null) {
                throw new IllegalArgumentException("Duplicate response status.");
            }
        }
        return new Prepared(this, binding, List.copyOf(mappings), Map.copyOf(replies),
                requestBody == null ? null : new Shapes(requestBody.schema(), false));
    }

    private void verifyCredentialPlacement() {
        var positions = new java.util.HashSet<String>();
        for (var parameter : parameters) {
            positions.add(wireField(parameter.location(), parameter.name()));
        }
        for (var scheme : authentication.schemes().values()) {
            String position = scheme.location() == null ? "header:authorization" : wireField(scheme.location(), scheme.name());
            if ("header".equals(scheme.location()) && ReservedHeaders.contains(scheme.name()) || !positions.add(position)) {
                throw new IllegalArgumentException("Credential binding overlaps a reserved or occupied field.");
            }
        }
    }

    private static String wireField(String location, String name) {
        return location + ":" + ("header".equals(location) ? name.toLowerCase(Locale.ROOT) : name);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable.");
        }
    }
}
