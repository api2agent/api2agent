package io.api2agent.security;

import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.net.ssl.SSLContext;

public final class SecurityRuntime {
    public record Configuration(CatalogArtifact artifact, String reviewedDigest,
                                Map<String, RestExecutor.Binding> operations, RestExecutor.Limits limits,
                                Set<OutboundNetwork.Route> businessRoutes, Set<OutboundNetwork.Route> tokenRoutes,
                                Set<ScopedCredentials.Binding> credentials, Set<Path> secretMounts) {
        public Configuration {
            operations = Map.copyOf(operations);
            businessRoutes = Set.copyOf(businessRoutes);
            tokenRoutes = Set.copyOf(tokenRoutes);
            credentials = Set.copyOf(credentials);
            secretMounts = Set.copyOf(secretMounts);
            if (operations.values().stream().anyMatch(RestExecutor.Binding::fixtureHttp)) {
                throw new IllegalArgumentException("Production does not permit plain HTTP fixtures.");
            }
        }

        @Override
        public String toString() {
            return "Reviewed security runtime configuration";
        }
    }

    private SecurityRuntime() {}

    public static SecuredInvocation create(Configuration configuration, JwtCallerAuthentication authentication,
                                            ReviewedResourceScope scope, System.Logger auditLogger)
            throws IOException {
        SSLContext tls;
        try {
            tls = SSLContext.getDefault();
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IOException("Default TLS context unavailable.");
        }
        var business = new OutboundNetwork(configuration.businessRoutes(), tls);
        var tokens = new OutboundNetwork(configuration.tokenRoutes(), tls);
        var secrets = SecretProviders.runtime(configuration.secretMounts());
        var credentials = new ScopedCredentials(configuration.credentials(), secrets, tokens);
        var executor = new RestExecutor(configuration.artifact(), configuration.reviewedDigest(),
                configuration.operations(), configuration.limits(), scope, credentials, business,
                new RuntimeAudit(auditLogger));
        return new SecuredInvocation(Objects.requireNonNull(authentication), executor);
    }
}
