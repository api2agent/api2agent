package io.api2agent.rest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.core.OperationCatalog.Parameter;
import io.api2agent.core.OperationCatalog.RequestBody;
import io.api2agent.core.OperationCatalog.SecurityScheme;
import io.api2agent.openapi.CatalogArtifact;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import javax.net.ssl.SSLContext;

public final class RestExecutor {
    public enum Code {
        INVALID_ARGUMENTS, AUTHENTICATION_REQUIRED, ACCESS_DENIED, OPERATION_NOT_FOUND, UNSUPPORTED_OPERATION,
        UPSTREAM_UNAVAILABLE, UPSTREAM_TIMEOUT, UPSTREAM_AUTH_FAILED, RATE_LIMIT_EXCEEDED, OUTCOME_UNKNOWN,
        RESPONSE_SCHEMA_MISMATCH, RESPONSE_TOO_LARGE
    }

    public enum LimitCategory { CONCURRENCY, PRINCIPAL_RATE }

    public record Result(Code code, Integer upstreamStatus, JsonNode body, LimitCategory limit) {
        static Result failure(Code code, Integer status) {
            return new Result(code, status, null, null);
        }
    }

    public record Limits(Duration connectTimeout, Duration totalTimeout, int requestBytes, int responseBytes,
                         int concurrency, int requestsPerMinute) {
        public Limits {
            if (!validTimeout(connectTimeout) || !validTimeout(totalTimeout)
                    || requestBytes < 1 || requestBytes > 1_048_576 || responseBytes < 1 || responseBytes > 1_048_576
                    || concurrency < 1 || concurrency > 1024 || requestsPerMinute < 1) {
                throw new IllegalArgumentException("Invalid execution limits.");
            }
        }

        private static boolean validTimeout(Duration value) {
            return value != null && value.compareTo(Duration.ofMillis(1)) >= 0
                    && value.compareTo(Duration.ofMinutes(5)) <= 0;
        }

        public static Limits defaults() {
            return new Limits(Duration.ofSeconds(5), Duration.ofSeconds(30), 65_536, 1_048_576, 20, 60);
        }
    }

    public record Binding(boolean enabled, boolean reviewedRead, Set<String> visibleTo, Set<String> identityGrantedTo,
                          String identity, Map<String, String> references, Set<String> outputPointers,
                          boolean fixtureHttp) {
        public Binding {
            visibleTo = Set.copyOf(visibleTo);
            identityGrantedTo = Set.copyOf(identityGrantedTo);
            references = Map.copyOf(references);
            outputPointers = Set.copyOf(outputPointers);
            if (identity == null || identity.isBlank() || !visibleTo.containsAll(identityGrantedTo)
                    || visibleTo.stream().anyMatch(principal -> !authenticated(principal))
                    || references.values().stream().anyMatch(String::isBlank)) {
                throw new IllegalArgumentException("Invalid operation binding.");
            }
        }

        @Override
        public String toString() {
            return "Reviewed operation binding";
        }
    }

    public record Event(UUID correlationId, Instant timestamp, String actor, String operation, Code outcome,
                        Integer upstreamStatus, long elapsedNanos) {}

    @FunctionalInterface
    public interface Audit {
        void record(Event event);
    }

    @FunctionalInterface
    public interface ScopePolicy {
        boolean permits(String verifiedPrincipal, String operation, String identity, JsonNode validatedArguments,
                        String requestPath);

        default boolean hasGrant(String verifiedPrincipal, String operation, String identity,
                                 BiPredicate<String, JsonNode> applicable) {
            return false;
        }
    }

    public record ToolResponse(int status, String dialect, String projectedSchema) {}

    public record ToolOperation(String name, String method, List<Parameter> parameters, RequestBody requestBody,
                                List<ToolResponse> responses) {
        public ToolOperation {
            parameters = List.copyOf(parameters);
            responses = List.copyOf(responses);
        }

        public ToolOperation(String name, List<Parameter> parameters, List<ToolResponse> responses) {
            this(name, "GET", parameters, null, responses);
        }
    }

    @FunctionalInterface
    public interface CredentialProvider {
        String resolve(CredentialRequest credential) throws IOException;
    }

    public record CredentialRequest(String operationId, String identity, URI destination, String schemeId, SecurityScheme scheme,
                                    String reference, List<String> scopes, Duration remaining) {
        public CredentialRequest {
            scopes = List.copyOf(scopes);
        }

        @Override
        public String toString() {
            return "Reviewed credential request";
        }
    }

    private final Map<String, ReviewedOperation.Prepared> operations;
    private final Limits limits;
    private final ScopePolicy scopes;
    private final CredentialProvider credentials;
    private final OutboundNetwork network;
    private final Audit audit;
    private final byte[] auditSalt = new byte[32];
    private final ThreadPoolExecutor auditDelivery = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardPolicy());
    private final Admission admission;
    private final StudioPost studioPost;

    private record StudioPost(JsonNode confirmedArguments, AtomicBoolean attempted) {}

    public RestExecutor(CatalogArtifact artifact, String reviewedDigest, Map<String, Binding> bindings, Limits limits,
                        ScopePolicy scopes, CredentialProvider credentials, SSLContext tls, Audit audit) throws IOException {
        this(artifact, reviewedDigest, bindings, limits, scopes, credentials, OutboundNetwork.fixture(tls), audit);
    }

    public RestExecutor(CatalogArtifact artifact, String reviewedDigest, Map<String, Binding> bindings, Limits limits,
                        ScopePolicy scopes, CredentialProvider credentials, OutboundNetwork network, Audit audit) throws IOException {
        this(artifact, reviewedDigest, bindings, limits, scopes, credentials, network, audit, null, null);
    }

    public static RestExecutor forStudioPost(CatalogArtifact artifact, String digest, Map<String, Binding> bindings,
                                             Limits limits, ScopePolicy scopes, CredentialProvider credentials,
                                             OutboundNetwork network, Audit audit, String operationId,
                                             JsonNode confirmedArguments) throws IOException {
        return new RestExecutor(artifact, digest, bindings, limits, scopes, credentials, network, audit,
                Objects.requireNonNull(operationId), confirmedArguments);
    }

    private RestExecutor(CatalogArtifact artifact, String reviewedDigest, Map<String, Binding> bindings, Limits limits,
                         ScopePolicy scopes, CredentialProvider credentials, OutboundNetwork network, Audit audit,
                         String studioOperationId, JsonNode confirmedArguments) throws IOException {
        operations = ReviewedOperation.load(artifact, reviewedDigest, Map.copyOf(bindings));
        this.limits = Objects.requireNonNull(limits);
        this.scopes = Objects.requireNonNull(scopes);
        this.credentials = Objects.requireNonNull(credentials);
        this.network = Objects.requireNonNull(network);
        this.audit = Objects.requireNonNull(audit);
        studioPost = studioOperationId == null ? null : studioPost(artifact, studioOperationId, confirmedArguments);
        new SecureRandom().nextBytes(auditSalt);
        admission = new Admission(limits);
    }

    private StudioPost studioPost(CatalogArtifact artifact, String operationId, JsonNode arguments) throws IOException {
        var prepared = operations.get(operationId);
        if (prepared == null || operations.size() != 1
                || ReviewedOperation.JSON.readTree(artifact.canonicalJson()).path("operations").size() != 1
                || !eligibleStudioPost(prepared)) {
            throw new IllegalArgumentException("Invalid Studio sandbox POST review.");
        }
        JsonNode confirmed = null;
        if (arguments != null) {
            try {
                confirmed = checkedArguments(arguments);
                Arguments.serialize(prepared, confirmed, limits.requestBytes());
            } catch (Failure invalid) {
                throw new IllegalArgumentException("Invalid Studio sandbox POST confirmation.");
            }
        }
        return new StudioPost(confirmed, new AtomicBoolean());
    }

    private static boolean eligibleStudioPost(ReviewedOperation.Prepared prepared) {
        var operation = prepared.operation();
        var binding = prepared.binding();
        var authentication = operation.authentication();
        return binding.enabled() && !binding.reviewedRead() && !binding.fixtureHttp()
                && binding.outputPointers().equals(Set.of("/ok"))
                && "POST".equals(operation.method()) && "https".equals(operation.serverUrl().getScheme())
                && operation.requestBody() != null && "application/json".equals(operation.requestBody().mediaType())
                && authentication.sourceSecurityDeclared() && !authentication.noAuthentication()
                && authentication.schemes().size() == 1
                && authentication.schemes().values().stream().allMatch(scheme -> "bearer".equals(scheme.type()))
                && safeStudioPostOutput(prepared);
    }

    private static boolean safeStudioPostOutput(ReviewedOperation.Prepared prepared) {
        boolean signal = false;
        for (var entry : prepared.replies().entrySet()) {
            var reply = entry.getValue();
            if (!successful(entry.getKey()) || reply.output() == null) continue;
            var schema = reply.output().schema();
            if (schema == null) continue;
            var ok = schema.at("/properties/ok");
            if (ok.isMissingNode()) continue;
            if (!"boolean".equals(ok.path("type").asText()) || ok.path("nullable").asBoolean()) return false;
            signal = true;
        }
        return signal;
    }

    public Result execute(String verifiedPrincipal, String operationId, JsonNode arguments) {
        return execute(verifiedPrincipal, operationId, arguments, result -> true);
    }

    public Result execute(String verifiedPrincipal, String operationId, JsonNode arguments,
                          Predicate<Result> acceptedResponse) {
        Objects.requireNonNull(acceptedResponse);
        long start = System.nanoTime();
        var operation = visibleOperation(verifiedPrincipal, operationId);
        Result result;
        try (var deadline = new Deadline(limits.totalTimeout())) {
            if (!authenticated(verifiedPrincipal)) {
                result = Result.failure(Code.AUTHENTICATION_REQUIRED, null);
            } else {
                result = admitted(verifiedPrincipal, operation, arguments, deadline, acceptedResponse);
            }
        }
        record(verifiedPrincipal, operation, result, start);
        return result;
    }

    public Result reject(String verifiedPrincipal, String visibleId, Code code, long start) {
        if (code != Code.ACCESS_DENIED && code != Code.INVALID_ARGUMENTS) {
            throw new IllegalArgumentException("Unsupported preflight rejection.");
        }
        var result = Result.failure(code, null);
        record(verifiedPrincipal, visibleOperation(verifiedPrincipal, visibleId), result, start);
        return result;
    }

    private void record(String verifiedPrincipal, ReviewedOperation.Prepared operation, Result result, long start) {
        var event = new Event(UUID.randomUUID(), Instant.now(), auditActor(verifiedPrincipal),
                operation == null ? null : operation.operation().operationId(), result.code(), result.upstreamStatus(),
                System.nanoTime() - start);
        auditDelivery.execute(() -> {
            try {
                audit.record(event);
            } catch (RuntimeException ignored) {
            }
        });
    }

    public JsonNode outputSchema(String verifiedPrincipal, String operationId, int status) {
        var operation = visibleOperation(verifiedPrincipal, operationId);
        if (operation == null || !reviewedExecution(operation)
                || !operation.binding().identityGrantedTo().contains(verifiedPrincipal)) {
            return null;
        }
        var reply = operation.replies().get(status);
        return reply == null || reply.output() == null ? null : reply.output().schema();
    }

    public List<ToolOperation> reviewedReadOperations() {
        return toolOperations(RestExecutor::exposableRead);
    }

    public List<ToolOperation> reviewedOperations() {
        return toolOperations(this::exposable);
    }

    private List<ToolOperation> toolOperations(Predicate<ReviewedOperation.Prepared> selected) {
        return operations.values().stream().filter(selected)
                .sorted(java.util.Comparator.comparing(prepared -> prepared.operation().operationId()))
                .map(prepared -> new ToolOperation(prepared.operation().operationId(), prepared.operation().method(),
                        prepared.operation().parameters(), prepared.operation().requestBody(),
                        prepared.replies().entrySet().stream().filter(entry -> successful(entry.getKey()))
                                .sorted(Map.Entry.comparingByKey()).map(entry -> toolResponse(entry.getKey(), entry.getValue()))
                                .toList()))
                .toList();
    }

    public boolean discoverable(String principal, String operationId) {
        var prepared = visibleOperation(principal, operationId);
        if (prepared == null || !exposable(prepared) || !prepared.binding().identityGrantedTo().contains(principal)) {
            return false;
        }
        return scopes.hasGrant(principal, operationId, prepared.binding().identity(),
                (path, profile) -> GrantArguments.resolve(prepared, path, profile, limits.requestBytes(), studioPost != null) != null);
    }

    public ObjectNode reviewedReadArguments(String principal, String operationId, String path, JsonNode profile) {
        var prepared = visibleOperation(principal, operationId);
        if (prepared == null || !exposableRead(prepared) || !prepared.binding().identityGrantedTo().contains(principal)) {
            return null;
        }
        var arguments = GrantArguments.resolve(prepared, path, profile, limits.requestBytes(), false);
        return arguments != null && scopes.permits(principal, operationId, prepared.binding().identity(), arguments, path)
                ? arguments : null;
    }

    private boolean exposable(ReviewedOperation.Prepared prepared) {
        return studioPost != null || exposableRead(prepared);
    }

    private boolean reviewedExecution(ReviewedOperation.Prepared prepared) {
        var binding = prepared.binding();
        return binding.enabled() && (studioPost != null
                || binding.reviewedRead() && DirectTransport.isRead(prepared.operation().method()));
    }

    private static boolean exposableRead(ReviewedOperation.Prepared prepared) {
        var operation = prepared.operation();
        return prepared.binding().enabled() && prepared.binding().reviewedRead() && DirectTransport.isRead(operation.method())
                && (operation.requestBody() == null || !operation.requestBody().required())
                && prepared.replies().keySet().stream().anyMatch(RestExecutor::successful);
    }

    private static boolean successful(int status) {
        return status >= 200 && status < 300;
    }

    private static ToolResponse toolResponse(int status, ReviewedOperation.Reply reply) {
        var schema = reply.output() == null ? null : reply.output().schema();
        return schema == null ? new ToolResponse(status, null, null)
                : new ToolResponse(status, reply.response().schema().dialect(), schema.toString());
    }

    private ReviewedOperation.Prepared visibleOperation(String principal, String operationId) {
        if (!authenticated(principal) || operationId == null || operationId.length() > 256) {
            return null;
        }
        var operation = operations.get(operationId);
        return operation != null && operation.binding().visibleTo().contains(principal) ? operation : null;
    }

    private static boolean authenticated(String principal) {
        return principal != null && principal.length() <= 256 && !principal.isBlank();
    }

    private String auditActor(String principal) {
        if (!authenticated(principal)) {
            return null;
        }
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(auditSalt);
            return HexFormat.of().formatHex(digest.digest(principal.getBytes(StandardCharsets.UTF_8)), 0, 16);
        } catch (NoSuchAlgorithmException unavailable) {
            return null;
        }
    }

    private Result admitted(String principal, ReviewedOperation.Prepared operation, JsonNode arguments, Deadline deadline,
                            Predicate<Result> acceptedResponse) {
        var limit = admission.acquire(principal);
        if (limit != null) {
            return new Result(Code.RATE_LIMIT_EXCEEDED, null, null, limit);
        }
        var work = new CompletableFuture<Result>();
        var dispatched = new AtomicBoolean();
        Thread worker;
        try {
            worker = Thread.startVirtualThread(() -> {
                Result result;
                try {
                    result = run(principal, operation, arguments, deadline, dispatched);
                    if (result.code() == null && !acceptedResponse.test(result)) {
                        result = Result.failure(Code.RESPONSE_SCHEMA_MISMATCH, result.upstreamStatus());
                    }
                } catch (RuntimeException failure) {
                    result = Result.failure(Code.UPSTREAM_UNAVAILABLE, null);
                } finally {
                    admission.release();
                }
                work.complete(result);
            });
        } catch (RuntimeException failure) {
            admission.release();
            throw failure;
        }
        try {
            return work.get(deadline.remaining(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException timeout) {
            worker.interrupt();
            return timeout(dispatched);
        } catch (InterruptedException interrupted) {
            worker.interrupt();
            Thread.currentThread().interrupt();
            return timeout(dispatched);
        } catch (ExecutionException failure) {
            return Result.failure(Code.UPSTREAM_UNAVAILABLE, null);
        }
    }

    private static Result timeout(AtomicBoolean dispatched) {
        return Result.failure(dispatched.get() ? Code.OUTCOME_UNKNOWN : Code.UPSTREAM_TIMEOUT, null);
    }

    private Result run(String principal, ReviewedOperation.Prepared prepared, JsonNode arguments, Deadline deadline,
                       AtomicBoolean dispatched) {
        if (prepared == null) {
            return Result.failure(Code.OPERATION_NOT_FOUND, null);
        }
        var operation = prepared.operation();
        var binding = prepared.binding();
        if (!reviewedExecution(prepared) || !binding.identityGrantedTo().contains(principal)
                || studioPost != null && studioPost.confirmedArguments() == null) {
            return Result.failure(Code.ACCESS_DENIED, null);
        }
        try {
            deadline.millis();
            var snapshot = checkedArguments(arguments);
            var request = Arguments.serialize(prepared, snapshot, limits.requestBytes());
            JsonNode scoped = snapshot;
            if (studioPost != null) {
                if (!snapshot.equals(studioPost.confirmedArguments())) {
                    return Result.failure(Code.ACCESS_DENIED, null);
                }
                var parametersOnly = (ObjectNode) snapshot.deepCopy();
                parametersOnly.remove("body");
                scoped = parametersOnly;
            }
            if (!scopes.permits(principal, operation.operationId(), binding.identity(), scoped, request.path())) {
                return Result.failure(Code.ACCESS_DENIED, null);
            }
            if (studioPost != null && !studioPost.attempted().compareAndSet(false, true)) {
                return Result.failure(Code.ACCESS_DENIED, null);
            }
            var socket = network.connect(request.server(), request.target(), binding.fixtureHttp(), deadline,
                    Math.toIntExact(limits.connectTimeout().toMillis()));
            var authorized = Credentials.apply(request, prepared, credentials, deadline);
            if (studioPost != null) {
                deadline.millis();
                dispatched.set(true);
            }
            return DirectTransport.exchange(socket, authorized, deadline,
                    response -> Responses.handle(response, prepared, limits.responseBytes()));
        } catch (Failure failure) {
            return Result.failure(failure.code(), null);
        } catch (SocketTimeoutException timeout) {
            return Result.failure(Code.UPSTREAM_TIMEOUT, null);
        } catch (IOException failure) {
            return Result.failure(Code.UPSTREAM_UNAVAILABLE, null);
        }
    }

    private JsonNode checkedArguments(JsonNode arguments) throws Failure {
        try {
            return ReviewedOperation.JSON.readTree(ReviewedOperation.boundedJson(arguments, limits.requestBytes()));
        } catch (IOException malformed) {
        }
        throw new Failure(Code.INVALID_ARGUMENTS);
    }

    private static final class Admission {
        private final Semaphore slots;
        private final int requestsPerMinute;
        private final Map<String, Integer> counts = new java.util.HashMap<>();
        private long windowStart = System.nanoTime();

        Admission(Limits limits) {
            slots = new Semaphore(limits.concurrency());
            requestsPerMinute = limits.requestsPerMinute();
        }

        synchronized LimitCategory acquire(String principal) {
            long now = System.nanoTime();
            if (now - windowStart >= TimeUnit.MINUTES.toNanos(1)) {
                windowStart = now;
                counts.clear();
            }
            int count = counts.getOrDefault(principal, 0);
            if (count >= requestsPerMinute || count == 0 && counts.size() >= 4096) {
                return LimitCategory.PRINCIPAL_RATE;
            }
            if (!slots.tryAcquire()) {
                return LimitCategory.CONCURRENCY;
            }
            counts.put(principal, count + 1);
            return null;
        }

        void release() {
            slots.release();
        }
    }
}
