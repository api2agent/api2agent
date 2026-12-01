package io.api2agent.a2a;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.api2agent.security.SecuredInvocation;
import io.api2agent.transport.BoundedUpload;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import org.springframework.boot.web.servlet.ServletRegistrationBean;

public final class A2aEndpoint extends HttpServlet {
    public static final String PATH = "/a2a";
    public static final String CARD_PATH = "/.well-known/agent-card.json";
    public static final String CATALOG_PATH = "/a2a/catalog";
    public static final String EXTENSION = "https://github.com/api2agent/api2agent/blob/main/docs/extensions/structured-invocation/v1.md";
    public static final String STUDIO_POST_EXTENSION = "urn:api2agent:studio:sandbox-post:1";
    static final String MEDIA = "application/json";
    private static final String VERSION = "A2A-Version";
    private static final String EXTENSIONS = "A2A-Extensions";
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).build();

    static {
        JSON.getFactory().setStreamReadConstraints(StreamReadConstraints.builder()
                .maxNestingDepth(40).maxNumberLength(128).maxStringLength(1_048_576).build());
    }

    public record Configuration(URI resource, URI issuer, Set<String> allowedOrigins, Map<String, String> descriptions,
                                int maxMessageBytes, int concurrency, Duration uploadTimeout) {
        public Configuration {
            allowedOrigins = Set.copyOf(allowedOrigins);
            descriptions = Map.copyOf(descriptions);
            if (!https(resource) || !PATH.equals(resource.getRawPath()) || !https(issuer)
                    || maxMessageBytes < 1 || maxMessageBytes > 1_048_576 || concurrency < 1 || concurrency > 1024
                    || uploadTimeout == null || uploadTimeout.compareTo(Duration.ofMillis(1)) < 0
                    || uploadTimeout.compareTo(Duration.ofMinutes(1)) > 0
                    || allowedOrigins.stream().map(URI::create).anyMatch(origin -> !https(origin) || !origin.getRawPath().isEmpty())
                    || descriptions.values().stream().anyMatch(description -> description.isBlank()
                    || description.length() > 256 || description.codePoints().anyMatch(Character::isISOControl))) {
                throw new IllegalArgumentException("Invalid A2A endpoint configuration.");
            }
        }

        private static boolean https(URI uri) {
            return uri != null && "https".equals(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getPort() != 0
                    && uri.getPort() <= 65_535 && uri.toString().length() <= 2048;
        }
    }

    private final Configuration configuration;
    private final SecuredInvocation invocation;
    private final String extension;
    private final A2aReads reads;
    private final A2aRpc rpc;
    private final String card;
    private final Semaphore admission;

    public A2aEndpoint(Configuration configuration, SecuredInvocation invocation) throws IOException {
        this(configuration, invocation, EXTENSION);
    }

    public static A2aEndpoint forStudioPost(Configuration configuration, SecuredInvocation invocation) throws IOException {
        return new A2aEndpoint(configuration, invocation, STUDIO_POST_EXTENSION);
    }

    private A2aEndpoint(Configuration configuration, SecuredInvocation invocation, String extension) throws IOException {
        this.configuration = configuration;
        this.invocation = invocation;
        this.extension = extension;
        if (!invocation.matchesResource(configuration.issuer(), configuration.resource())) {
            throw new IllegalArgumentException("A2A configuration must match the JWT issuer and audience.");
        }
        reads = new A2aReads(invocation, configuration.descriptions(), extension);
        rpc = new A2aRpc(reads, extension);
        card = A2aCard.create(configuration.resource(), extension);
        admission = new Semaphore(configuration.concurrency());
    }

    public ServletRegistrationBean<A2aEndpoint> registration() {
        var registration = new ServletRegistrationBean<>(this, CARD_PATH, CATALOG_PATH, PATH);
        registration.setName("api2agentA2a");
        registration.setAsyncSupported(true);
        return registration;
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("Cache-Control", "private, no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        var path = request.getServletPath();
        if (!Set.of(CARD_PATH, CATALOG_PATH, PATH).contains(path)) {
            response.setStatus(404);
            return;
        }
        var origins = headers(request, "Origin");
        if (!origins.isEmpty() && (origins.size() != 1 || !configuration.allowedOrigins().contains(origins.getFirst()))) {
            response.setStatus(403);
            return;
        }
        if (CARD_PATH.equals(path)) {
            if (allowedMethod(request, response, "GET")) {
                sendJson(response, 200, card);
            }
            return;
        }
        if (!admission.tryAcquire()) {
            response.setStatus(429);
            return;
        }
        boolean async = false;
        try {
            var authorization = headers(request, "Authorization");
            var caller = invocation.authenticate(authorization);
            if (caller == null || !caller.current()) {
                unauthorized(response, !authorization.isEmpty());
                return;
            }
            boolean catalog = CATALOG_PATH.equals(path);
            if (!allowedMethod(request, response, catalog ? "GET" : "POST")) {
                return;
            }
            boolean version = headers(request, VERSION).equals(List.of("1.0"));
            boolean activated = headers(request, EXTENSIONS).stream().flatMap(value -> Arrays.stream(value.split(",")))
                    .map(String::strip).anyMatch(extension::equals);
            if (version && activated) {
                response.setHeader(EXTENSIONS, extension);
            }
            if (catalog) {
                if (version && activated) {
                    sendJson(response, 200, reads.catalog(caller).toString());
                } else {
                    response.setStatus(400);
                }
                return;
            }
            if (!validContent(request)) {
                response.setStatus(415);
                return;
            }
            if (request.getContentLengthLong() > configuration.maxMessageBytes()) {
                response.setStatus(413);
                return;
            }
            var upload = new BoundedUpload(request, configuration.maxMessageBytes(), configuration.uploadTimeout(),
                    bytes -> dispatch(response, caller, authorization, version, activated, bytes), admission::release);
            upload.start(response);
            async = true;
        } finally {
            if (!async) {
                admission.release();
            }
        }
    }

    private void dispatch(HttpServletResponse response, SecuredInvocation.Caller caller, List<String> authorization,
                          boolean version, boolean activated, byte[] bytes) throws IOException {
        if (!caller.current()) {
            unauthorized(response, true);
            return;
        }
        var reply = rpc.dispatch(caller, authorization, version, activated, bytes);
        if (reply.status() == 401) {
            unauthorized(response, true);
        } else if (reply.body() == null) {
            response.setStatus(reply.status());
        } else {
            sendJson(response, reply.status(), reply.body().toString());
        }
    }

    private static boolean allowedMethod(HttpServletRequest request, HttpServletResponse response, String method) {
        if (method.equals(request.getMethod())) {
            return true;
        }
        response.setHeader("Allow", method);
        response.setStatus(405);
        return false;
    }

    private static boolean validContent(HttpServletRequest request) {
        var values = headers(request, "Content-Type");
        return headers(request, "Content-Encoding").isEmpty() && values.size() == 1 && values.getFirst()
                .matches("(?i)application/json(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?");
    }

    private static List<String> headers(HttpServletRequest request, String name) {
        return Collections.list(request.getHeaders(name));
    }

    private static void unauthorized(HttpServletResponse response, boolean invalid) {
        response.setHeader("WWW-Authenticate", invalid ? "Bearer error=\"invalid_token\"" : "Bearer");
        response.setStatus(401);
    }

    private static void sendJson(HttpServletResponse response, int status, String payload) throws IOException {
        response.setStatus(status);
        response.setContentType(MEDIA);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(payload);
    }
}
