package io.api2agent.security;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.rest.RestExecutor;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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

    public boolean matchesResource(URI issuer, URI resource) {
        return authentication.matches(issuer, resource);
    }

    public Caller authenticate(List<String> authorizationHeaders) {
        var principal = authentication.authenticate(authorizationHeaders);
        return principal == null ? null : new Caller(principal);
    }

    public List<RestExecutor.ToolOperation> reviewedReadOperations() {
        return executor.reviewedReadOperations();
    }

    public final class Caller {
        private final JwtCallerAuthentication.VerifiedPrincipal principal;

        private Caller(JwtCallerAuthentication.VerifiedPrincipal principal) {
            this.principal = principal;
        }

        public boolean discoverable(String operation) {
            return current() && executor.discoverable(principal.subject(), operation);
        }

        public boolean hasScopes(Set<String> required) {
            return current() && principal.scopes().containsAll(required);
        }

        public boolean current() {
            return principal.expiresAt().isAfter(authentication.now());
        }
    }
}
