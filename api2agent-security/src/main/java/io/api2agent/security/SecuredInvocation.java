package io.api2agent.security;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.rest.RestExecutor;
import java.util.List;
import java.util.Objects;

public final class SecuredInvocation {
    private final JwtCallerAuthentication authentication;
    private final RestExecutor executor;

    public SecuredInvocation(JwtCallerAuthentication authentication, RestExecutor executor) {
        this.authentication = Objects.requireNonNull(authentication);
        this.executor = Objects.requireNonNull(executor);
    }

    public RestExecutor.Result execute(List<String> authorizationHeaders, String operationId, JsonNode arguments) {
        var principal = authentication.authenticate(authorizationHeaders);
        return executor.execute(principal == null ? null : principal.subject(), operationId, arguments);
    }

    public JsonNode outputSchema(List<String> authorizationHeaders, String operationId, int status) {
        var principal = authentication.authenticate(authorizationHeaders);
        return principal == null ? null : executor.outputSchema(principal.subject(), operationId, status);
    }
}
