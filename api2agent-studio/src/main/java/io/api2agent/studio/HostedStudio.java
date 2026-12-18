package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.transport.BoundedUpload;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSessionBindingEvent;
import jakarta.servlet.http.HttpSessionBindingListener;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;

import static io.api2agent.studio.StudioEndpoint.*;

final class HostedStudio extends HttpServlet {
    private static final String ORIGIN = "https://studio.api2agents.com";
    private static final int MAX_BODY = 400_000;
    private static final Set<String> POSTS = Set.of("/api/session", "/api/import", "/api/project-checkout", "/api/examples.zip");
    private final ConversionQuota checkoutQuota = new ConversionQuota();
    private final ConversionQuota importQuota = new ConversionQuota();
    private final Semaphore available = new Semaphore(4);
    private final ProjectCheckout checkout;

    HostedStudio(ProjectCheckout checkout) {
        this.checkout = checkout;
    }

    private static final class Visitor implements HttpSessionBindingListener {
        private final StudioWorkspace workspace = new StudioWorkspace(new StudioConnections(Set.of(), Set.of(), Map.of()));
        private final String csrf = StudioLogin.nonce();
        private boolean active = true;

        @Override
        public synchronized void valueUnbound(HttpSessionBindingEvent event) {
            active = false;
            workspace.close();
        }

        ObjectNode state() {
            return workspace.state(csrf).put("hosted", true).put("projectCheckoutEnabled", true);
        }
    }

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        headers(response);
        String path = request.getPathInfo();
        String method = request.getMethod();
        if (request.getRequestURI().equals("/")) {
            response.sendRedirect("https://api2agents.com/");
            return;
        }
        if (path == null || !request.getRequestURI().equals("/studio" + path)) {
            response.setStatus(404);
            return;
        }
        if (method.equals("GET") || method.equals("HEAD")) {
            if (path.equals("/api/state")) {
                var visitor = visitor(request);
                if (visitor == null) response.setStatus(401);
                else synchronized (visitor) {
                    if (visitor.active) json(response, 200, visitor.state());
                    else response.setStatus(401);
                }
            } else if (path.equals("/") || path.equals("/payment") || path.startsWith("/assets/")) {
                serveAsset(path, method, new HomepageSettings(""), response);
            } else response.setStatus(404);
            return;
        }
        if (!Collections.list(request.getHeaders("Origin")).equals(List.of(ORIGIN))) {
            response.setStatus(403);
            return;
        }
        if (method.equals("DELETE") && path.equals("/api/session")) {
            var visitor = visitor(request);
            if (visitor == null || !visitor.csrf.equals(request.getHeader("X-Studio-CSRF"))) {
                response.setStatus(403);
                return;
            }
            request.getSession(false).invalidate();
            response.setStatus(204);
            return;
        }
        if (!method.equals("POST") || !POSTS.contains(path)) {
            response.setStatus(404);
            return;
        }
        if (!jsonContent(request) || request.getContentLengthLong() > MAX_BODY) {
            response.setStatus(400);
            return;
        }
        if (!available.tryAcquire()) {
            error(response, 429, "STUDIO_BUSY", "Please retry in a moment.");
            return;
        }
        try {
            new BoundedUpload(request, MAX_BODY, java.time.Duration.ofSeconds(5), bytes ->
                    dispatch(request, response, path, bytes), available::release).start(response);
        } catch (IOException | RuntimeException failure) {
            available.release();
            throw failure;
        }
    }

    private static Visitor visitor(HttpServletRequest request) {
        var session = request.getSession(false);
        return session == null ? null : (Visitor) session.getAttribute("visitor");
    }

    private void dispatch(HttpServletRequest request, HttpServletResponse response, String path, byte[] bytes) throws IOException {
        try {
            var input = StudioJson.request(bytes);
            var visitor = visitor(request);
            if (path.equals("/api/session")) {
                StudioJson.fields(input);
                if (visitor == null) {
                    if (!importQuota.tryAcquire()) {
                        response.setStatus(429);
                        return;
                    }
                    var session = request.getSession(true);
                    visitor = new Visitor();
                    session.setAttribute("visitor", visitor);
                }
                synchronized (visitor) {
                    if (visitor.active) json(response, 200, visitor.state());
                    else response.setStatus(401);
                }
                return;
            }
            if (visitor == null) {
                error(response, 401, "SESSION_EXPIRED", "Reload Studio and import the same API to resume.");
                return;
            }
            if (!Collections.list(request.getHeaders("X-Studio-CSRF")).equals(List.of(visitor.csrf))) {
                response.setStatus(403);
                return;
            }
            synchronized (visitor) {
                if (!visitor.active) {
                    response.setStatus(401);
                } else if (path.equals("/api/import")) {
                    if (!importQuota.tryAcquire()) {
                        response.setStatus(429);
                        return;
                    }
                    visitor.workspace.importFile(input);
                    json(response, 200, visitor.state());
                } else {
                    var owner = visitor;
                    projectExport(path, input, visitor.workspace, ORIGIN, checkout, checkoutQuota, () -> owner.active, response);
                }
            }
        } catch (IllegalArgumentException | IOException invalid) {
            if (response.isCommitted()) throw invalid;
            error(response, 400, "INVALID_REQUEST", "Check your OpenAPI document, public URL or project selection.");
        } catch (Exception failure) {
            error(response, 503, "STUDIO_BUSY", "Please retry in a moment.");
        }
    }
}
