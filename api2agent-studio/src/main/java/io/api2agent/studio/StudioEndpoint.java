package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.openapi.InvalidOpenApiException;
import io.api2agent.rest.SpecificationSource.NonPublicSourceException;
import io.api2agent.rest.SpecificationSource.UnreviewedPeersException;
import io.api2agent.security.AdminBoundary;
import io.api2agent.transport.BoundedUpload;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;

import static io.api2agent.studio.StudioJson.*;

final class StudioEndpoint extends HttpServlet {
    private static final String COOKIE = "API2AGENT_STUDIO";
    private static final String CSRF = "X-Studio-CSRF";
    private static final String LOCAL_PACKAGE = "/api/local-package";
    private static final String QUICK_CONVERSION = "/api/quick-convert";
    private static final int MAX_BODY = 400_000;
    private static final int MAX_SESSIONS = 8;
    private static final String CSP = "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; "
            + "img-src 'self'; font-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'";

    private record LocalPackage(Path file, StudioLocalLauncher.PackageFormat format) implements AutoCloseable {
        @Override
        public void close() {
            discardArchive(file);
        }
    }

    private record Session(AdminBoundary.Session guard, StudioWorkspace workspace, ReentrantLock lock,
                           AtomicReference<LocalPackage> pendingPackage) implements AutoCloseable {
        @Override
        public void close() {
            guard.close();
            lock.lock();
            try {
                var pending = pendingPackage.getAndSet(null);
                if (pending != null) {
                    pending.close();
                }
                workspace.close();
            } finally {
                lock.unlock();
            }
        }
    }

    private final AdminBoundary boundary;
    private final Function<String, List<String>> bootstrap;
    private final StudioConnections connections;
    private final boolean loadDemo;
    private final StudioDeployment deployment;
    private final StudioLocalLauncher local;
    private final String runtimeImage;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Semaphore admission = new Semaphore(4);
    private final ConversionQuota quickQuota = new ConversionQuota();
    private final ConversionQuota checkoutQuota = new ConversionQuota();
    private final HomepageSettings homepage = HomepageSettings.fromEnvironment();
    private final ProjectCheckout projectCheckout;
    private final ScheduledThreadPoolExecutor cleanup = new ScheduledThreadPoolExecutor(1, Thread.ofVirtual().factory());

    StudioEndpoint(AdminBoundary boundary, Function<String, List<String>> bootstrap, StudioConnections connections) {
        this(boundary, bootstrap, connections, false);
    }

    StudioEndpoint(AdminBoundary boundary, Function<String, List<String>> bootstrap, StudioConnections connections,
                   boolean loadDemo) {
        this(boundary, bootstrap, connections, loadDemo, null);
    }

    StudioEndpoint(AdminBoundary boundary, Function<String, List<String>> bootstrap, StudioConnections connections,
                   boolean loadDemo, StudioDeployment deployment) {
        this(boundary, bootstrap, connections, loadDemo, deployment, null);
    }

    StudioEndpoint(AdminBoundary boundary, Function<String, List<String>> bootstrap, StudioConnections connections,
                   boolean loadDemo, StudioDeployment deployment, StudioLocalLauncher local) {
        this(boundary, bootstrap, connections, loadDemo, deployment, local, null);
    }

    StudioEndpoint(AdminBoundary boundary, Function<String, List<String>> bootstrap, StudioConnections connections,
                   boolean loadDemo, StudioDeployment deployment, StudioLocalLauncher local, String runtimeImage) {
        this(boundary, bootstrap, connections, loadDemo, deployment, local, runtimeImage, ProjectCheckout.fromEnvironment());
    }

    StudioEndpoint(AdminBoundary boundary, Function<String, List<String>> bootstrap, StudioConnections connections,
                   boolean loadDemo, StudioDeployment deployment, StudioLocalLauncher local, String runtimeImage,
                   ProjectCheckout projectCheckout) {
        this.boundary = boundary;
        this.bootstrap = bootstrap;
        this.connections = connections;
        this.loadDemo = loadDemo;
        this.deployment = deployment;
        this.local = local;
        this.runtimeImage = runtimeImage;
        this.projectCheckout = projectCheckout;
        cleanup.setRemoveOnCancelPolicy(true);
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        headers(response);
        String path = "/".equals(request.getRequestURI()) ? "/home.html"
                : request.getPathInfo() == null ? "/" : request.getPathInfo();
        var admin = admin(request);
        if (!boundary.local(admin)) {
            response.setStatus(404);
            return;
        }
        if (!path.startsWith("/api/")) {
            serveInterface(path, admin, response);
            return;
        }
        boolean login = path.equals("/api/session") && request.getMethod().equals("POST");
        boolean quick = path.equals(QUICK_CONVERSION);
        var sessionId = cookie(request);
        var session = sessionId == null ? null : sessions.get(sessionId);
        var guard = session == null ? null : session.guard();
        var csrf = Collections.list(request.getHeaders(CSRF));
        if (login || quick ? !boundary.permitsLogin(admin) : !boundary.permits(admin, guard, csrf)) {
            error(response, login || quick || boundary.active(guard) ? 403 : 401, "ACCESS_REQUIRED",
                    quick ? "Use the converter from its local Studio page." : "An authorized local Studio session is required.");
            return;
        }
        if (path.equals(LOCAL_PACKAGE) && admin.method().equals("GET")
                && !Collections.list(request.getHeaders("Sec-Fetch-Site")).equals(List.of("same-origin"))) {
            error(response, 403, "ACCESS_REQUIRED", "Download the ZIP from the active Studio page.");
            return;
        }
        if (quick && !quickQuota.tryAcquire()) {
            response.setHeader("Retry-After", "1");
            error(response, 429, "CONVERSION_LIMIT", "Too many conversions. Wait a moment and try again.");
            return;
        }
        if (!admission.tryAcquire()) {
            error(response, 429, "STUDIO_BUSY", "Wait for the current Studio request to finish.");
            return;
        }
        boolean async = false;
        try {
            if (request.getMethod().equals("POST")) {
                if (!jsonContent(request)) {
                    error(response, 415, "JSON_REQUIRED", "Send one UTF-8 JSON object.");
                } else if (request.getContentLengthLong() > MAX_BODY) {
                    error(response, 413, "REQUEST_TOO_LARGE", "The request exceeds the Studio limit.");
                } else {
                    var authorization = Collections.list(request.getHeaders("Authorization"));
                    var upload = new BoundedUpload(request, MAX_BODY, Duration.ofSeconds(5), bytes ->
                            dispatch(path, admin, sessionId, session, csrf, authorization, bytes, response), admission::release);
                    upload.start(response);
                    async = true;
                }
            } else {
                dispatch(path, admin, sessionId, session, csrf, List.of(), new byte[0], response);
            }
        } finally {
            if (!async) {
                admission.release();
            }
        }
    }

    private void dispatch(String path, AdminBoundary.Request admin, String id, Session session, List<String> csrf,
                          List<String> authorization, byte[] bytes, HttpServletResponse response) throws IOException {
        ObjectNode input;
        try {
            input = request(bytes);
        } catch (IOException | IllegalArgumentException malformed) {
            error(response, 400, "INVALID_REQUEST", "Check the JSON request and its size.");
            return;
        }
        if (path.equals("/api/session") && admin.method().equals("POST")) {
            login(admin, response, authorization, input);
            return;
        }
        if (path.equals(QUICK_CONVERSION)) {
            try {
                json(response, 200, QuickConversion.preview(input));
            } catch (InvalidOpenApiException invalid) {
                error(response, 400, invalid.kind() == InvalidOpenApiException.Kind.UNSUPPORTED_VERSION
                        ? "IMPORT_UNSUPPORTED_VERSION" : "INVALID_OPENAPI", "Use a valid OpenAPI 3.0 or 3.1 file up to 64 KiB.");
            } catch (IllegalArgumentException invalid) {
                error(response, 400, "INVALID_QUICK_CONVERSION", "Check the document size and choose one protocol.");
            } catch (Exception unavailable) {
                error(response, 500, "STUDIO_UNAVAILABLE", "Studio could not process the conversion.");
            }
            return;
        }
        if (!session.lock().tryLock()) {
            error(response, 409, "SESSION_BUSY", "Wait for the current session operation to finish.");
            return;
        }
        boolean locked = true;
        try {
            if (sessions.get(id) != session || !boundary.permits(admin, session.guard(), csrf)) {
                error(response, 401, "SESSION_EXPIRED", "Start a new Studio session.");
                return;
            }
            try {
                if (path.equals(LOCAL_PACKAGE) && admin.method().equals("POST")) {
                    fields(input);
                    if (local == null || !local.canArchive() || !session.workspace().canStartLocal()) {
                        throw new IllegalArgumentException();
                    }
                    prepareLocalPackage(session, admin, csrf, response);
                    return;
                }
                if (path.equals(LOCAL_PACKAGE) && admin.method().equals("GET")) {
                    var archive = session.pendingPackage().getAndSet(null);
                    if (archive == null) {
                        error(response, 404, "LOCAL_PACKAGE_NOT_READY", "Click Download agent to prepare a new package.");
                        return;
                    }
                    session.lock().unlock();
                    locked = false;
                    deliverLocalPackage(archive, response);
                    return;
                }
                if ((path.equals("/api/project-checkout") || path.equals("/api/examples.zip")) && admin.method().equals("POST")) {
                    projectExport(path, input, session.workspace(), admin.origins().getFirst(), projectCheckout,
                            checkoutQuota, () -> boundary.permits(admin, session.guard(), csrf), response);
                    return;
                }
                if (path.equals("/api/deployment") && admin.method().equals("POST")) {
                    var workspace = session.workspace();
                    boolean pending = workspace.canExportPendingLiveTemplate();
                    if (deployment == null || !pending && !workspace.hasDeploymentEvidence()) {
                        error(response, 400, "DEPLOYMENT_NOT_READY", "Complete verification for all reviewed operations and protocols in the selected mode.");
                        return;
                    }
                    var review = workspace.configuration();
                    boolean template = pending || "MOCK".equals(workspace.verificationMode());
                    if (template) fields(input);
                    byte[] archive;
                    try {
                        archive = template ? StudioDeploymentTemplate.archive(review, pending) : deployment.export(review, input);
                    } catch (StudioDeployment.Rejected rejected) {
                        var problem = rejected.problem();
                        error(response, 400, problem.name(), problem.guidance());
                        return;
                    }
                    if (!boundary.permits(admin, session.guard(), csrf)) {
                        error(response, 401, "SESSION_EXPIRED", "Start a new Studio session.");
                        return;
                    }
                    response.setContentType("application/zip");
                    response.setHeader("Content-Disposition", "attachment; filename="
                            + (template ? "api2agent-deployment-template.zip" : "api2agent-deployment.zip"));
                    response.setContentLength(archive.length);
                    response.getOutputStream().write(archive);
                    return;
                }
                var result = operation(path, admin.method(), id, session, input, response);
                if (result != null) {
                    if (boundary.permits(admin, session.guard(), csrf)) {
                        json(response, 200, result);
                    } else {
                        error(response, 401, "SESSION_EXPIRED", "Start a new Studio session.");
                    }
                }
            } catch (NonPublicSourceException denied) {
                error(response, 400, "IMPORT_URL_NOT_PUBLIC", "Enter a public HTTP or HTTPS OpenAPI URL, or upload a file.");
            } catch (UnreviewedPeersException denied) {
                error(response, 400, "IMPORT_PEERS_CHANGED",
                        "This OpenAPI URL resolved outside its reviewed HTTPS peers. Verify the destination and update its peers in the Studio sandbox configuration.");
            } catch (IllegalArgumentException | IOException invalid) {
                if (response.isCommitted()) {
                    throw invalid;
                }
                if (path.equals("/api/import") && invalid instanceof InvalidOpenApiException document
                        && document.kind() == InvalidOpenApiException.Kind.UNSUPPORTED_VERSION) {
                    error(response, 400, "IMPORT_UNSUPPORTED_VERSION", "This document version is unsupported. Use OpenAPI 3.0 or 3.1.");
                } else {
                    error(response, 400, "REVIEW_REQUIRED", guidance(path));
                }
            } catch (Exception unavailable) {
                error(response, 500, "STUDIO_UNAVAILABLE", "Studio could not process the request.");
            }
        } finally {
            if (locked) session.lock().unlock();
        }
    }

    private void prepareLocalPackage(Session session, AdminBoundary.Request admin, List<String> csrf,
                                     HttpServletResponse response) throws Exception {
        var review = session.workspace().configuration();
        Path archive = null;
        try {
            StudioLocalLauncher.PackageFormat format;
            try {
                archive = Files.createTempFile("api2agent-local-package-", ".download");
                try (var output = Files.newOutputStream(archive)) {
                    format = local.archive(review, output);
                }
            } catch (IOException unavailable) {
                error(response, 503, "LOCAL_PACKAGE_UNAVAILABLE", "Studio could not prepare the local agent. Check available disk space and try again.");
                return;
            }
            if (!boundary.permits(admin, session.guard(), csrf)) {
                error(response, 401, "SESSION_EXPIRED", "Start a new Studio session.");
                return;
            }
            var previous = session.pendingPackage().getAndSet(new LocalPackage(archive, format));
            archive = null;
            if (previous != null) {
                previous.close();
            }
            response.setStatus(204);
        } finally {
            discardArchive(archive);
        }
    }

    private static void deliverLocalPackage(LocalPackage archive, HttpServletResponse response) throws IOException {
        try (archive; var input = Files.newInputStream(archive.file())) {
            response.setContentType(archive.format().mediaType());
            response.setHeader("Content-Disposition", "attachment; filename=" + archive.format().filename());
            response.setContentLengthLong(Files.size(archive.file()));
            input.transferTo(response.getOutputStream());
        }
    }

    private static void discardArchive(Path archive) {
        if (archive != null) {
            try {
                Files.deleteIfExists(archive);
            } catch (IOException unavailable) {
                archive.toFile().deleteOnExit();
            }
        }
    }

    private JsonNode operation(String path, String method, String id, Session session, ObjectNode input,
                               HttpServletResponse response) throws Exception {
        var workspace = session.workspace();
        if (method.equals("GET")) {
            return switch (path) {
                case "/api/state" -> state(session);
                case "/api/configuration" -> workspace.configuration();
                default -> missing(response);
            };
        }
        if (method.equals("DELETE") && path.equals("/api/session")) {
            expire(id, session);
            response.setHeader("Set-Cookie", COOKIE + "=; Path=/studio; HttpOnly; SameSite=Strict; Max-Age=0");
            response.setStatus(204);
            return null;
        }
        if (!method.equals("POST")) {
            return missing(response);
        }
        return switch (path) {
            case "/api/demo" -> {
                fields(input);
                workspace.demo();
                yield state(session);
            }
            case "/api/import" -> {
                workspace.importFile(input);
                yield state(session);
            }
            case "/api/review" -> {
                workspace.approve(input);
                yield state(session);
            }
            case "/api/reviews" -> {
                workspace.approvals(input);
                yield state(session);
            }
            case "/api/wizard" -> {
                workspace.wizard(input);
                yield state(session);
            }
            case "/api/invalidate-results" -> {
                workspace.invalidate(input);
                yield state(session);
            }
            case "/api/reset" -> {
                fields(input);
                workspace.reset();
                yield state(session);
            }
            case "/api/check-connection" -> workspace.checkConnection(input);
            case "/api/secret" -> {
                var ttl = Duration.between(Instant.now(), session.guard().expiresAt());
                workspace.secret(input, ttl);
                response.setStatus(204);
                yield null;
            }
            case "/api/verify" -> workspace.verify(input);
            case "/api/inspect" -> workspace.inspect(input);
            case "/api/local-start" -> {
                fields(input);
                if (local == null) throw new IllegalArgumentException();
                workspace.startLocal(local);
                yield state(session);
            }
            case "/api/local-stop" -> {
                fields(input);
                workspace.stopLocal();
                yield state(session);
            }
            case "/api/local-connection" -> {
                fields(input);
                yield workspace.localConnection(Duration.between(Instant.now(), session.guard().expiresAt()));
            }
            case "/api/local-call" -> workspace.callLocal(input);
            default -> missing(response);
        };
    }

    private synchronized void login(AdminBoundary.Request request, HttpServletResponse response, List<String> authorization,
                                    ObjectNode input) throws IOException {
        if (sessions.size() >= MAX_SESSIONS) {
            error(response, 429, "STUDIO_BUSY", "Close an existing Studio session.");
            return;
        }
        if ((!input.isEmpty() && !(input.size() == 1 && input.path("bootstrap").isTextual() && authorization.isEmpty()))
                || !boundary.permitsLogin(request)) {
            error(response, 400, "INVALID_REQUEST", "Use the local Studio launch link or an administrator bearer.");
            return;
        }
        var session = boundary.openSession(request, input.isEmpty() ? authorization : bootstrap.apply(input.path("bootstrap").textValue()));
        if (session.isEmpty()) {
            error(response, 401, "ACCESS_REQUIRED", "Start Studio on this device to open a new session.");
            return;
        }
        var guard = session.orElseThrow();
        var id = StudioLogin.nonce();
        var active = new Session(guard, new StudioWorkspace(connections), new ReentrantLock(), new AtomicReference<>());
        if (loadDemo) {
            try {
                active.workspace().demo();
            } catch (IOException failure) {
                active.close();
                error(response, 500, "STUDIO_UNAVAILABLE", "Studio could not start the demo fixture.");
                return;
            }
        }
        sessions.put(id, active);
        var remaining = Duration.between(Instant.now(), guard.expiresAt());
        cleanup.schedule(() -> expire(id, active), Math.max(0, remaining.toMillis()), TimeUnit.MILLISECONDS);
        response.setHeader("Set-Cookie", COOKIE + "=" + id + "; Path=/studio; HttpOnly; SameSite=Strict; Max-Age="
                + Math.max(0, remaining.toSeconds()) + ("https".equals(request.scheme()) ? "; Secure" : ""));
        json(response, 200, state(active));
    }

    private ObjectNode state(Session session) {
        var state = session.workspace().state(session.guard().csrfToken()).put("deploymentEnabled", deployment != null)
                .put("projectCheckoutEnabled", projectCheckout != null)
                .put("localAgentAvailable", local != null && session.workspace().canStartLocal())
                .put("localPackageAvailable", local != null && session.workspace().canStartLocal() && local.canArchive());
        if (deployment != null && runtimeImage != null) {
            state.put("runtimeImage", runtimeImage);
        }
        return state;
    }

    static void projectExport(String path, ObjectNode input, StudioWorkspace workspace, String origin,
                              ProjectCheckout projectCheckout, ConversionQuota checkoutQuota,
                              java.util.function.BooleanSupplier authorized, HttpServletResponse response) throws IOException {
        if (projectCheckout == null) {
            error(response, 503, "CHECKOUT_UNAVAILABLE", "Studio Pro payment is not configured on this server.");
            return;
        }
        boolean start = path.equals("/api/project-checkout");
        if (!checkoutQuota.tryAcquire()) {
            response.setHeader("Retry-After", "1");
            error(response, 429, "CHECKOUT_BUSY", "Wait a moment before retrying checkout.");
            return;
        }
        if (start) fields(input, "protocol", "language", "operations", "orderToken");
        else fields(input, "protocol", "language", "operations", "orderToken", "sessionId");
        String token = text(input, "orderToken");
        if (!token.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("Invalid export reference.");
        var project = workspace.projectSelection(input);
        String order = StudioWorkspace.digest((token + project.fingerprint()).getBytes(StandardCharsets.US_ASCII));
        if (start) {
            workspace.exportExamples(project);
            if (!authorized.getAsBoolean()) {
                error(response, 401, "SESSION_EXPIRED", "Start a new Studio session.");
                return;
            }
            ProjectCheckout.Receipt receipt;
            try {
                receipt = projectCheckout.start(project.fingerprint(), order, origin + "/studio/payment");
            } catch (IOException unavailable) {
                error(response, 502, "CHECKOUT_UNAVAILABLE", "Stripe could not open checkout. Try again with the same selection.");
                return;
            }
            json(response, 200, JSON.createObjectNode().put("sessionId", receipt.sessionId()).put("url", receipt.url().toASCIIString()));
            return;
        }
        ProjectCheckout.Delivery delivery;
        try {
            delivery = projectCheckout.deliver(text(input, "sessionId"), project.fingerprint(), order,
                    () -> workspace.exportExamples(project));
        } catch (IOException unavailable) {
            error(response, 502, "PAYMENT_UNAVAILABLE", "Stripe could not verify your payment. Try again using the same checkout.");
            return;
        }
        switch (delivery.status()) {
            case READY -> { }
            case PENDING -> error(response, 402, "PAYMENT_REQUIRED", "Complete the £5 payment for this selection before downloading.");
            case EXPIRED -> error(response, 410, "CHECKOUT_EXPIRED", "This checkout expired. Open a new £5 checkout.");
            case REFUNDED -> error(response, 410, "CHECKOUT_REFUNDED", "This payment has been refunded to the original payment method.");
            case REFUND_PENDING -> error(response, 409, "REFUND_PENDING", "Studio could not prepare your project. Stripe is processing the £5 refund.");
            case REFUND_RETRY -> error(response, 503, "REFUND_RETRY", "Studio could not prepare your project or confirm the refund. Check the refund status again.");
            case REFUND_FAILED -> error(response, 502, "REFUND_FAILED", "Stripe could not complete the refund. Contact the Studio operator with your Stripe receipt.");
            case RETRY_DOWNLOAD -> error(response, 503, "PROJECT_DOWNLOAD_RETRY", "Studio could not prepare the repeat download. Retry with your existing payment.");
            case DOWNLOAD_LIMIT_REACHED -> error(response, 409, "DOWNLOAD_LIMIT_REACHED", "All 3 downloads for this payment have been used.");
        }
        if (delivery.status() != ProjectCheckout.DeliveryStatus.READY) return;
        if (!authorized.getAsBoolean()) {
            error(response, 401, "SESSION_EXPIRED", "Start a new Studio session and reimport the same document to resume your download.");
            return;
        }
        response.setContentType("application/zip");
        response.setHeader("Content-Disposition", "attachment; filename=api2agent-projects.zip");
        response.setHeader("X-Project-Downloads-Remaining", Integer.toString(delivery.downloadsRemaining()));
        response.setContentLength(delivery.archive().length);
        response.getOutputStream().write(delivery.archive());
    }

    private void expire(String id, Session session) {
        if (sessions.remove(id, session)) {
            session.close();
        }
    }

    private void serveInterface(String path, AdminBoundary.Request admin, HttpServletResponse response) throws IOException {
        if (!boundary.permitsShell(admin)) {
            response.setStatus(404);
            return;
        }
        serveAsset(path, admin.method(), homepage, response);
    }

    static void serveAsset(String path, String method, HomepageSettings homepage, HttpServletResponse response) throws IOException {
        boolean html = path.equals("/") || path.equals("/home.html") || path.equals("/payment");
        if (!html && !path.matches("/assets/[A-Za-z0-9_-]+\\.(js|css|png)")) {
            response.setStatus(404);
            return;
        }
        var suffix = switch (path) {
            case "/" -> "/index.html";
            case "/payment" -> "/payment.html";
            default -> path;
        };
        try (var content = StudioEndpoint.class.getResourceAsStream("/studio-web" + suffix)) {
            if (content == null) {
                response.setStatus(404);
                return;
            }
            response.setContentType(html ? "text/html;charset=UTF-8"
                    : path.endsWith(".js") ? "text/javascript;charset=UTF-8"
                    : path.endsWith(".png") ? "image/png" : "text/css;charset=UTF-8");
            if (method.equals("GET")) {
                if (path.equals("/home.html")) {
                    var page = new String(content.readAllBytes(), StandardCharsets.UTF_8);
                    response.getOutputStream().write(homepage.render(page).getBytes(StandardCharsets.UTF_8));
                } else {
                    content.transferTo(response.getOutputStream());
                }
            }
        }
    }

    private static String guidance(String path) {
        return switch (path) {
            case "/api/import" -> "Choose a valid OpenAPI JSON or YAML file or a public URL that returns one directly (64 KiB maximum).";
            case "/api/project-checkout", "/api/examples.zip" -> "Choose a protocol and language compatible with the selected operations. Project archives are limited to 16 MiB.";
            case "/api/review", "/api/reviews" -> "Check the selected operations, approved resources and response fields.";
            case "/api/secret" -> "Enter a value for a credential in the reviewed authentication alternative.";
            case "/api/wizard" -> "Check the agent name, enabled protocols and approved connection.";
            case "/api/check-connection" -> "Check the approved destination, authentication settings and credentials.";
            case "/api/deployment" -> "Check the deployment inputs, including protected access and durable file references for Live.";
            case "/api/local-start", "/api/local-package" -> "Use the packaged CLI and review anonymous Live reads. Starting a local agent requires JDK 25.";
            case "/api/local-call", "/api/local-connection" -> "Start the local agent and check the reviewed operation.";
            case "/api/verify", "/api/inspect" -> "Check the operation review, selected protocol, sandbox credentials and Live confirmation.";
            default -> "Complete the operation review first.";
        };
    }

    private static JsonNode missing(HttpServletResponse response) {
        response.setStatus(404);
        return null;
    }

    private static AdminBoundary.Request admin(HttpServletRequest request) {
        return new AdminBoundary.Request(new InetSocketAddress(InetAddress.ofLiteral(request.getLocalAddr()), request.getLocalPort()),
                new InetSocketAddress(InetAddress.ofLiteral(request.getRemoteAddr()), request.getRemotePort()), request.getScheme(),
                Collections.list(request.getHeaders("Host")), Collections.list(request.getHeaders("Origin")), request.getMethod());
    }

    private static String cookie(HttpServletRequest request) {
        if (request.getCookies() == null) {
            return null;
        }
        var values = Arrays.stream(request.getCookies()).filter(cookie -> COOKIE.equals(cookie.getName()))
                .map(Cookie::getValue).toList();
        return values.size() == 1 && values.getFirst().matches("[A-Za-z0-9_-]{43}") ? values.getFirst() : null;
    }

    static boolean jsonContent(HttpServletRequest request) {
        var content = Collections.list(request.getHeaders("Content-Type"));
        return request.getHeader("Content-Encoding") == null && content.size() == 1
                && content.getFirst().matches("(?i)application/json(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?");
    }

    static void headers(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Content-Security-Policy", CSP);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("Referrer-Policy", "no-referrer");
    }

    static void json(HttpServletResponse response, int status, JsonNode body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write(body.toString());
    }

    static void error(HttpServletResponse response, int status, String code, String message) throws IOException {
        json(response, status, JSON.createObjectNode().put("code", code).put("message", message));
    }

    @Override
    public void destroy() {
        cleanup.shutdownNow();
        sessions.forEach(this::expire);
        super.destroy();
    }
}
