package io.api2agent.studio;

import io.api2agent.rest.OutboundNetwork;
import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import org.apache.catalina.startup.Tomcat;

public final class StudioServer implements AutoCloseable {
    private final Tomcat tomcat;
    private final Path base;
    private final URI origin;
    private final StudioLogin login;

    private StudioServer(Tomcat tomcat, Path base, URI origin, StudioLogin login) {
        this.tomcat = tomcat;
        this.base = base;
        this.origin = origin;
        this.login = login;
    }

    public static void main(String[] args) throws Exception {
        if (java.util.Arrays.equals(args, new String[]{"hosted"})) {
            try (var studio = hosted(8080, ProjectCheckout.fromEnvironment())) {
                studio.tomcat.getServer().await();
            }
            return;
        }
        if (args.length != 0) {
            throw new IllegalArgumentException("Configure Studio through its documented Java system properties.");
        }
        openStudio(null);
    }

    public static void openStudio(StudioDeployment deployment) throws Exception {
        openStudio(deployment, null);
    }

    public static void openStudio(StudioDeployment deployment, StudioLocalLauncher local) throws Exception {
        openStudio(deployment, local, null);
    }

    public static void openStudio(StudioDeployment deployment, StudioLocalLauncher local, String runtimeImage) throws Exception {
        var provisioned = System.getProperty("api2agent.studio.sandbox");
        var connections = StudioConnections.load(provisioned == null ? null : Path.of(provisioned));
        open(connections, false, deployment, local, runtimeImage);
    }

    public static void openDemo() throws Exception {
        open(new StudioConnections(Set.of(), Set.of(), Map.of()), true, null, null, null);
    }

    public static void verifyDemo() throws Exception {
        try (var workspace = new StudioWorkspace(new StudioConnections(Set.of(), Set.of(), Map.of()))) {
            workspace.verifyDemo();
        }
    }

    private static void open(StudioConnections connections, boolean demo, StudioDeployment deployment,
                             StudioLocalLauncher local, String runtimeImage) throws Exception {
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            throw new IllegalStateException("A local desktop browser is required to open Studio.");
        }
        try (var studio = start(Integer.getInteger("api2agent.studio.port", 0), connections, demo, deployment, local, runtimeImage)) {
            var launch = studio.launchUri();
            Desktop.getDesktop().browse(demo ? launch : studio.origin().resolve("/#" + launch.getRawFragment()));
            studio.tomcat.getServer().await();
        }
    }

    static StudioServer start(int port, Set<OutboundNetwork.Route> business, Set<OutboundNetwork.Route> tokens) throws Exception {
        return start(port, new StudioConnections(business, tokens, Map.of()));
    }

    static StudioServer start(int port, StudioConnections connections) throws Exception {
        return start(port, connections, false);
    }

    static StudioServer start(int port, StudioConnections connections, boolean demo) throws Exception {
        return start(port, connections, demo, null);
    }

    static StudioServer start(int port, StudioConnections connections, boolean demo, StudioDeployment deployment) throws Exception {
        return start(port, connections, demo, deployment, null);
    }

    static StudioServer start(int port, StudioConnections connections, boolean demo, StudioDeployment deployment,
                              StudioLocalLauncher local) throws Exception {
        return start(port, connections, demo, deployment, local, null);
    }

    static StudioServer start(int port, StudioConnections connections, boolean demo, StudioDeployment deployment,
                              StudioLocalLauncher local, String runtimeImage) throws Exception {
        return start(port, connections, demo, deployment, local, runtimeImage, ProjectCheckout.fromEnvironment());
    }

    static StudioServer start(int port, StudioConnections connections, boolean demo, StudioDeployment deployment,
                              StudioLocalLauncher local, String runtimeImage, ProjectCheckout checkout) throws Exception {
        return listen(port, connections, demo, deployment, local, runtimeImage, checkout, false);
    }

    static StudioServer hosted(int port, ProjectCheckout checkout) throws Exception {
        if (checkout == null || !checkout.live()) {
            throw new IllegalStateException("Hosted Studio requires live Stripe checkout.");
        }
        return listen(port, null, false, null, null, null, checkout, true);
    }

    private static StudioServer listen(int port, StudioConnections connections, boolean demo, StudioDeployment deployment,
                                       StudioLocalLauncher local, String runtimeImage, ProjectCheckout checkout,
                                       boolean hosted) throws Exception {
        if (port < 0 || port > 65_535) {
            throw new IllegalArgumentException("Invalid local Studio port.");
        }
        var base = Files.createTempDirectory("api2agent-studio-");
        var tomcat = new Tomcat();
        try {
            tomcat.setBaseDir(base.toString());
            tomcat.setPort(port);
            var connector = tomcat.getConnector();
            connector.setProperty("address", "127.0.0.1");
            connector.setProperty("maxThreads", "16");
            connector.setProperty("maxConnections", "32");
            connector.setProperty("connectionTimeout", "5000");
            tomcat.init();
            var origin = URI.create("http://127.0.0.1:" + connector.getLocalPort());
            var login = hosted ? null : new StudioLogin(origin);
            var endpoint = hosted ? new HostedStudio(checkout)
                    : new StudioEndpoint(login.boundary(), login::consume, connections, demo, deployment, local, runtimeImage, checkout);
            var context = tomcat.addContext("", base.toString());
            context.setParentClassLoader(StudioServer.class.getClassLoader());
            if (hosted) {
                var manager = new org.apache.catalina.session.StandardManager();
                manager.setPathname(null);
                manager.setMaxActiveSessions(128);
                context.setManager(manager);
                context.setSessionTimeout(30);
                context.setSessionCookieName("__Host-API2AGENT");
                context.setUseHttpOnly(true);
                var processor = new org.apache.tomcat.util.http.Rfc6265CookieProcessor();
                processor.setSameSiteCookies("strict");
                context.setCookieProcessor(processor);
                connector.setSecure(true);
                connector.setScheme("https");
            }
            var servlet = Tomcat.addServlet(context, "api2agentStudio", endpoint);
            servlet.setAsyncSupported(true);
            context.addServletMappingDecoded("/studio/*", "api2agentStudio", false);
            context.addServletMappingDecoded("", "api2agentStudio", false);
            tomcat.start();
            return new StudioServer(tomcat, base, origin, login);
        } catch (Exception failure) {
            try {
                tomcat.destroy();
                deleteTemporaryFiles(base);
            } catch (Exception cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    URI origin() {
        return origin;
    }

    URI launchUri() {
        return login.launchUri(origin);
    }

    @Override
    public void close() throws Exception {
        try {
            tomcat.stop();
        } finally {
            try {
                tomcat.destroy();
            } finally {
                deleteTemporaryFiles(base);
            }
        }
    }

    private static void deleteTemporaryFiles(Path base) throws IOException {
        java.util.List<Path> paths;
        try (var files = Files.walk(base)) {
            paths = files.sorted(Comparator.reverseOrder()).toList();
        }
        for (var path : paths) {
            Files.deleteIfExists(path);
        }
    }
}
