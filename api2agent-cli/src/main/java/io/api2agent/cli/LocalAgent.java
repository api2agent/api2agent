package io.api2agent.cli;

import com.fasterxml.jackson.databind.JsonNode;
import io.api2agent.rest.OutboundNetwork;
import io.api2agent.rest.RestExecutor;
import io.api2agent.security.RuntimeAudit;
import io.api2agent.security.ReviewedResourceScope;
import io.api2agent.studio.StudioLocalAgent;
import io.api2agent.studio.StudioLocalLauncher;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryFlag;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.net.ssl.SSLContext;

import static io.api2agent.cli.PackageJson.*;

final class LocalAgent implements StudioLocalLauncher {
    private static final String IDENTITY = "local-reviewed-read";
    private static final Duration LEASE = Duration.ofMinutes(15);
    private static final String README = """
            # Run the reviewed API2Agent agent

            With JDK 25 on PATH, run `.\\start.ps1` on Windows or `sh start.sh` on Linux or macOS.
            The equivalent command is `java -jar api2agent.jar local --review review.json --ui`.
            Select an operation and protocol in the window, then click Run test.
            The local session closes after 15 minutes or when the window closes.

            To use the command-line agent, run `java -jar api2agent.jar local --review review.json`.
            When A2A is enabled, call a reviewed operation using the printed connection file.
            Replace the file path and operation name with the corresponding values for this agent.

            ```text
            java -jar api2agent.jar local-call --connection CONNECTION_FILE --operation OPERATION_ID
            ```

            For an operation with path arguments, add `--arguments FILE` with a JSON object such as
            `{"parameters":{"path":{"id":"example"}}}`. Use the exact path approved in Studio.
            The connection file contains temporary credentials. Keep it private.
            """;

    @Override
    public StudioLocalAgent start(JsonNode document) throws Exception {
        var review = reviewed(document);
        return StudioLocalAgent.start(executor(review), protocols(review));
    }

    private static Set<String> protocols(DeploymentPackage.Review review) {
        var protocols = Set.copyOf(strings(review.selections().elements().next(), "protocols", 2));
        if (protocols.isEmpty() || !Set.of("A2A", "MCP").containsAll(protocols)) throw invalid();
        return protocols;
    }

    private static RestExecutor executor(DeploymentPackage.Review review) throws Exception {
        var grants = new HashSet<ReviewedResourceScope.Grant>();
        var bindings = new HashMap<String, RestExecutor.Binding>();
        var routes = new HashMap<URI, OutboundNetwork.Route>();
        var protocols = protocols(review);
        var callers = Set.of(StudioLocalAgent.CALLER);
        for (var entry : review.selections().properties()) {
            var name = entry.getKey();
            var settings = entry.getValue();
            if (!protocols.equals(Set.copyOf(strings(settings, "protocols", 2)))) throw invalid();
            var address = URI.create(text(settings, "serverUrl"));
            var peers = new HashSet<InetAddress>();
            for (var peer : strings(settings, "peers", 32)) {
                if (peer.contains("%") || !peers.add(InetAddress.ofLiteral(peer))) throw invalid();
            }
            var route = new OutboundNetwork.Route(address, peers);
            var previous = routes.putIfAbsent(address, route);
            if (previous != null && !previous.equals(route)) throw invalid();
            grants.add(new ReviewedResourceScope.Grant(StudioLocalAgent.CALLER, name, IDENTITY,
                    text(settings, "resourcePath"), object(settings.path("argumentProfile"))));
            bindings.put(name, new RestExecutor.Binding(true, true, callers, callers, IDENTITY, Map.of(),
                    Set.copyOf(strings(settings, "outputPointers", 32)), false));
        }
        var model = DeploymentPackage.artifact(review.artifact(), review.artifactHash());
        var executor = new RestExecutor(model, model.sha256(), bindings, RestExecutor.Limits.defaults(),
                new ReviewedResourceScope(grants), request -> { throw new IOException("Unexpected upstream credential."); },
                new OutboundNetwork(Set.copyOf(routes.values()), SSLContext.getDefault()),
                new RuntimeAudit(System.getLogger("io.api2agent.local.audit")));
        if (bindings.keySet().stream().anyMatch(name -> !executor.discoverable(StudioLocalAgent.CALLER, name))) throw invalid();
        return executor;
    }

    private static DeploymentPackage.Review reviewed(JsonNode document) throws IOException {
        var review = DeploymentPackage.review(object(document).deepCopy());
        if (review.selections().valueStream().anyMatch(settings -> !flag(settings, "liveAllowed")
                || !flag(settings, "confirmedNoAuthentication") || !strings(settings, "credentials", 16).isEmpty()
                || strings(settings, "peers", 32).isEmpty())) {
            throw new CliProblem("LOCAL_REVIEW_REQUIRED", "Review anonymous Live reads with an approved HTTPS destination and pinned peers.");
        }
        return review;
    }

    @Override
    public boolean canArchive() {
        return executable() != null;
    }

    @Override
    public PackageFormat archive(JsonNode review, OutputStream output) throws IOException {
        reviewed(review);
        var reviewedBytes = bytes(review);
        if (reviewedBytes.length > MAX_DOCUMENT) throw new IOException("The local review exceeds the package size limit.");
        var executable = executable();
        if (executable == null) throw new IOException("Open Studio from the packaged CLI.");
        var template = WindowsAgentPackage.templateBeside(executable);
        if (template != null) {
            WindowsAgentPackage.write(template, executable, reviewedBytes, output);
            return PackageFormat.WINDOWS_EXECUTABLE;
        }
        try (var zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            entry(zip, "api2agent.jar");
            Files.copy(executable, zip);
            zip.closeEntry();
            add(zip, "review.json", reviewedBytes);
            add(zip, "start.ps1", """
                    & java -jar (Join-Path $PSScriptRoot 'api2agent.jar') local --review (Join-Path $PSScriptRoot 'review.json') --ui
                    exit $LASTEXITCODE
                    """.getBytes(StandardCharsets.UTF_8));
            add(zip, "start.sh", """
                    root=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd) || exit 1
                    exec java -jar "$root/api2agent.jar" local --review "$root/review.json" --ui
                    """.getBytes(StandardCharsets.UTF_8));
            add(zip, "README.md", README.getBytes(StandardCharsets.UTF_8));
        }
        return PackageFormat.PORTABLE_ZIP;
    }

    private static Path executable() {
        try {
            var path = Path.of(System.getProperty("java.class.path"));
            if (!Files.isRegularFile(path) || Files.size(path) > WindowsAgentPackage.MAX_JAR_BYTES) return null;
            try (var jar = new JarFile(path.toFile())) {
                if (Cli.class.getName().equals(jar.getManifest().getMainAttributes().getValue("Start-Class"))
                        && jar.getJarEntry("BOOT-INF/classes/io/api2agent/cli/Cli.class") != null) return path;
            }
        } catch (IOException | RuntimeException unavailable) {
            return null;
        }
        return null;
    }

    private static void add(ZipOutputStream zip, String name, byte[] contents) throws IOException {
        entry(zip, name);
        zip.write(contents);
        zip.closeEntry();
    }

    private static void entry(ZipOutputStream zip, String name) throws IOException {
        var entry = new ZipEntry(name);
        entry.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
        zip.putNextEntry(entry);
    }

    void runWindow(Path file) throws Exception {
        var review = reviewed(object(readFile(file)));
        var executor = executor(review);
        var protocols = protocols(review);
        var cases = new ArrayList<LocalAgentWindow.Operation>();
        for (var operation : review.artifact().path("operations")) {
            var id = text(operation, "operationId");
            var selected = review.selections().path(id);
            var path = text(selected, "resourcePath");
            var args = executor.reviewedReadArguments(StudioLocalAgent.CALLER, id, path, selected.path("argumentProfile"));
            if (args == null) throw invalid();
            cases.add(new LocalAgentWindow.Operation(id, text(operation, "method"), path, args));
        }
        try (var agent = StudioLocalAgent.start(executor, protocols)) {
            LocalAgentWindow.open(cases, protocols.stream().sorted().toList(), agent, LEASE);
        }
    }

    void run(Path review, PrintStream output, boolean json) throws Exception {
        run(object(readFile(review)), output, json);
    }

    void run(JsonNode review, PrintStream output, boolean json) throws Exception {
        try (var agent = start(review)) {
            listen(agent, output, json, null, null);
        }
    }

    static void listen(StudioLocalAgent agent, PrintStream output, boolean json, String mode, String operation) throws Exception {
        var home = Path.of(System.getProperty("user.home"));
        var directory = Files.createTempDirectory(home, ".api2agent-local-");
        var connection = directory.resolve("connection.json");
        var shutdown = Thread.ofPlatform().unstarted(() -> {
            try {
                agent.close();
            } catch (IOException ignored) {
            } finally {
                removeConnection(connection, directory);
            }
        });
        try {
            Runtime.getRuntime().addShutdownHook(shutdown);
            var acl = Files.getFileAttributeView(directory, AclFileAttributeView.class);
            if (acl != null) {
                var owner = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                        .setPermissions(EnumSet.allOf(AclEntryPermission.class)).setFlags(AclEntryFlag.FILE_INHERIT).build();
                acl.setAcl(List.of(owner));
            }
            Files.write(connection, bytes(agent.connection()), StandardOpenOption.CREATE_NEW);
            var addresses = agent.addresses().put("connectionFile", connection.toString());
            if (mode != null) addresses.put("mode", mode).put("operation", operation).put("expiresInSeconds", LEASE.toSeconds());
            if (json) output.println(addresses);
            else addresses.properties().forEach(entry -> output.println(entry.getKey() + ": " + entry.getValue().asText()));
            output.flush();
            Thread.sleep(LEASE);
        } finally {
            Runtime.getRuntime().removeShutdownHook(shutdown);
            removeConnection(connection, directory);
        }
    }

    private static void removeConnection(Path file, Path directory) {
        try {
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        } catch (IOException ignored) {
        }
    }
}
