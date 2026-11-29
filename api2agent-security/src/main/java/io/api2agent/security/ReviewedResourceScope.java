package io.api2agent.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.rest.RestExecutor;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class ReviewedResourceScope implements RestExecutor.ScopePolicy {
    private static final Pattern PATH = Pattern.compile("/[A-Za-z0-9._~,%/-]*");
    private static final Pattern PATH_ESCAPE = Pattern.compile("%(?![A-F0-9]{2})|%(?:[01][A-F0-9]|25|2E|2F|5C|7F)");
    private static final Set<String> NON_PATH_GROUPS = Set.of("query", "headers", "cookies");

    public record Grant(String principal, String operation, String identity, String concretePath, JsonNode nonPathArguments) {
        public Grant {
            if (!JwtCallerAuthentication.validSubject(principal) || !JwtCallerAuthentication.validSubject(operation)
                    || !JwtCallerAuthentication.validSubject(identity) || !reviewablePath(concretePath)
                    || nonPathArguments == null || !nonPathArguments.isObject()
                    || nonPathArguments.properties().stream()
                    .anyMatch(group -> !NON_PATH_GROUPS.contains(group.getKey()) || !group.getValue().isObject())) {
                throw new IllegalArgumentException("Invalid resource grant.");
            }
            nonPathArguments = profile(nonPathArguments).deepCopy();
        }

        public Grant(String principal, String operation, String identity, String concretePath) {
            this(principal, operation, identity, concretePath, JsonNodeFactory.instance.objectNode());
        }

        @Override
        public JsonNode nonPathArguments() {
            return nonPathArguments.deepCopy();
        }

        @Override
        public String toString() {
            return "Reviewed resource grant";
        }
    }

    private record Resource(String principal, String operation, String identity, String path) {}

    private final Map<Resource, Set<JsonNode>> profilesByResource;
    private final Map<Entitlement, Set<Resource>> resourcesByEntitlement;

    private record Entitlement(String principal, String operation, String identity) {}

    public ReviewedResourceScope(Set<Grant> grants) {
        profilesByResource = Set.copyOf(grants).stream().collect(Collectors.groupingBy(
                grant -> new Resource(grant.principal(), grant.operation(), grant.identity(), grant.concretePath()),
                Collectors.mapping(grant -> grant.nonPathArguments, Collectors.toUnmodifiableSet())));
        resourcesByEntitlement = profilesByResource.keySet().stream().collect(Collectors.groupingBy(
                resource -> new Entitlement(resource.principal(), resource.operation(), resource.identity()),
                Collectors.toUnmodifiableSet()));
    }

    @Override
    public boolean permits(String verifiedPrincipal, String operation, String identity, JsonNode validatedArguments,
                           String requestPath) {
        var profiles = profilesByResource.get(new Resource(verifiedPrincipal, operation, identity, requestPath));
        return profiles != null && validatedArguments != null && validatedArguments.isObject()
                && !validatedArguments.has("body") && profiles.contains(profile(validatedArguments.path("parameters")));
    }

    @Override
    public boolean hasGrant(String principal, String operation, String identity, BiPredicate<String, JsonNode> applicable) {
        return resourcesByEntitlement.getOrDefault(new Entitlement(principal, operation, identity), Set.of()).stream()
                .anyMatch(resource -> profilesByResource.get(resource).stream()
                        .anyMatch(profile -> applicable.test(resource.path(), profile.deepCopy())));
    }

    private static ObjectNode profile(JsonNode parameters) {
        var result = JsonNodeFactory.instance.objectNode();
        for (String group : NON_PATH_GROUPS) {
            var values = parameters.path(group);
            if (!values.isEmpty()) {
                result.set(group, values);
            }
        }
        return result;
    }

    private static boolean reviewablePath(String path) {
        return path != null && path.length() <= 8192 && PATH.matcher(path).matches() && !path.contains("//")
                && !path.contains("/../") && !path.endsWith("/..") && !path.contains("/./") && !path.endsWith("/.")
                && !PATH_ESCAPE.matcher(path).find();
    }
}
