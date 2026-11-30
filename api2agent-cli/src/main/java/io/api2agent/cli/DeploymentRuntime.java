package io.api2agent.cli;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.a2a.A2aEndpoint;
import io.api2agent.mcp.McpEndpoint;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.security.ScopedCredentials;
import io.api2agent.security.SecretProviders;
import io.api2agent.security.SecurityRuntime;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.apache.coyote.http11.AbstractHttp11Protocol;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServer;
import org.springframework.boot.web.servlet.ServletRegistrationBean;

final class DeploymentRuntime {
    private static final System.Logger AUDIT = System.getLogger("io.api2agent.runtime.audit");
    private static final RestExecutor.Limits LIMITS = RestExecutor.Limits.defaults();
    private static final Duration UPLOAD_TIMEOUT = Duration.ofSeconds(5);

    private final McpEndpoint mcp;
    private final A2aEndpoint a2a;

    private DeploymentRuntime(DeploymentReview review, Set<Path> mounts) throws IOException {
        var mcpResource = review.origin().resolve(McpEndpoint.PATH);
        var a2aResource = review.origin().resolve(A2aEndpoint.PATH);
        var clock = Clock.systemUTC();
        var mcpAuthentication = new JwtCallerAuthentication(review.issuer(), mcpResource.toASCIIString(), review.key(), clock);
        var a2aAuthentication = new JwtCallerAuthentication(review.issuer(), a2aResource.toASCIIString(), review.key(), clock);
        var origins = Set.of(review.origin().toASCIIString());
        var a2aInvocation = SecurityRuntime.create(review.security("A2A", mounts, LIMITS), a2aAuthentication, review.scope(), AUDIT);
        a2a = new A2aEndpoint(new A2aEndpoint.Configuration(a2aResource, review.issuer(), origins, Map.of(),
                LIMITS.requestBytes(), LIMITS.concurrency(), UPLOAD_TIMEOUT), a2aInvocation);
        var mcpInvocation = SecurityRuntime.create(review.security("MCP", mounts, LIMITS), mcpAuthentication, review.scope(), AUDIT);
        mcp = new McpEndpoint(new McpEndpoint.Configuration(mcpResource, review.issuer(), origins, review.mcpScopes(), Map.of(),
                LIMITS.requestBytes(), LIMITS.concurrency(), UPLOAD_TIMEOUT), mcpInvocation);
    }

    static void validate(JsonNode config, JsonNode policy, CatalogArtifact artifact) throws Exception {
        var review = DeploymentReview.parse(config, policy, artifact, LIMITS);
        var runtime = new DeploymentRuntime(review, Set.of());
        runtime.mcp.destroy();
    }

    static DeploymentRuntime prepare(JsonNode config, JsonNode policy, CatalogArtifact artifact, Path secretRoot) throws Exception {
        var review = DeploymentReview.parse(config, policy, artifact, LIMITS);
        Set<Path> mounts = Set.of();
        if (!review.references().isEmpty()) {
            try {
                mounts = Set.of(secretRoot.toAbsolutePath());
                var provider = SecretProviders.runtime(mounts);
                ScopedCredentials.checkRequiredSecrets(review.security(null, mounts, LIMITS).credentials(), provider);
            } catch (IOException | IllegalArgumentException failure) {
                throw new CredentialsUnavailable();
            }
        }
        return new DeploymentRuntime(review, mounts);
    }

    Listener start(String address, int port) {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("Invalid deployment listener port.");
        }
        var factory = new TomcatServletWebServerFactory(port);
        factory.setAddress(InetAddress.ofLiteral(address));
        factory.addConnectorCustomizers(connector -> {
            var protocol = (AbstractHttp11Protocol<?>) connector.getProtocolHandler();
            protocol.setMaxThreads(48);
            protocol.setMaxConnections(96);
            protocol.setAcceptCount(48);
            protocol.setConnectionTimeout(5_000);
        });
        var health = new ServletRegistrationBean<>(new HealthEndpoint(), "/healthz");
        health.setName("api2agentHealth");
        var server = factory.getWebServer(mcp.registration(), a2a.registration(), health);
        try {
            server.start();
            return new Listener(server);
        } catch (RuntimeException failure) {
            server.destroy();
            throw failure;
        }
    }

    static final class CredentialsUnavailable extends IOException {
        CredentialsUnavailable() {
            super("A required mounted credential is unavailable.");
        }
    }

    record Listener(WebServer server) implements AutoCloseable {
        int port() {
            return server.getPort();
        }

        @Override
        public void close() {
            server.destroy();
        }
    }

    private static final class HealthEndpoint extends HttpServlet {
        @Override
        protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
            response.setHeader("Cache-Control", "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            if (!"GET".equals(request.getMethod())) {
                response.setHeader("Allow", "GET");
                response.setStatus(405);
                return;
            }
            response.setContentType("application/json");
            response.getWriter().write("{\"status\":\"UP\"}");
        }
    }
}
