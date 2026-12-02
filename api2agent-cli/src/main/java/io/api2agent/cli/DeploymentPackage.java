package io.api2agent.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.openapi.CatalogArtifact;
import io.api2agent.security.JwtCallerAuthentication;
import io.api2agent.studio.StudioDeployment;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static io.api2agent.cli.PackageJson.*;
import static io.api2agent.studio.StudioDeployment.Problem.*;

record DeploymentPackage(ObjectNode config, ObjectNode policy, CatalogArtifact artifact) {
    private static final String CONFIG = "config.json";
    private static final String POLICY = "policy.json";
    private static final String OPERATIONS = "operations.json";
    private static final String SNAPSHOT = "openapi-snapshot.json";
    private static final String COMPOSE = "compose.yaml";
    private static final String README = "README.md";
    private static final String LOCK = "lock.json";
    private static final Set<String> FILES = Set.of(CONFIG, POLICY, OPERATIONS, SNAPSHOT, COMPOSE, README);

    static void initialize(Path reviewPath, Path output) throws IOException {
        var review = review(reviewPath);
        var settings = JSON.createObjectNode().put("version", 1).put("publicOrigin", "").put("issuer", "")
                .put("publicKeyPem", "").put("runtimeImage", "");
        settings.putArray("requiredMcpScopes");
        settings.putArray("tokenRoutes");
        settings.putObject("oauthClients");
        var operations = settings.putObject("operations");
        review.selections().properties().forEach(selection -> {
            var operator = operations.putObject(selection.getKey()).put("serviceIdentity", "");
            operator.putArray("subjects");
            operator.set("peers", selection.getValue().path("peers"));
            var refs = operator.putObject("credentials");
            selection.getValue().path("credentials").forEach(scheme -> refs.put(scheme.textValue(), ""));
        });
        Files.write(output, bytes(settings), StandardOpenOption.CREATE_NEW);
    }

    static void export(Path reviewPath, Path deployment, Path directory) throws IOException {
        writeDirectory(directory, files(review(reviewPath), object(readFile(deployment))));
    }

    static byte[] archive(JsonNode review, JsonNode deployment) throws IOException {
        var files = files(review(object(review).deepCopy()), object(deployment).deepCopy());
        var encoded = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(encoded, StandardCharsets.UTF_8)) {
            for (var entry : files.entrySet()) {
                var item = new ZipEntry(entry.getKey());
                item.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
                zip.putNextEntry(item);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return encoded.toByteArray();
    }

    static byte[] archiveForStudio(JsonNode review, JsonNode deployment) throws IOException {
        try {
            return archive(review, deployment);
        } catch (CliProblem failure) {
            if (failure.deploymentProblem() == null) throw failure;
            throw new StudioDeployment.Rejected(failure.deploymentProblem());
        }
    }

    private static Map<String, byte[]> files(Review review, ObjectNode config) throws IOException {
        fields(config, "version", "publicOrigin", "issuer", "publicKeyPem", "runtimeImage", "requiredMcpScopes",
                "tokenRoutes", "oauthClients", "operations");
        version(config, "version", 1);
        var image = image(config);
        var configurationPolicy = object(config.remove("operations"));
        if (!keys(configurationPolicy).equals(keys(review.selections()))) {
            throw invalid();
        }
        var policy = JSON.createObjectNode().put("version", 1);
        var operations = policy.putObject("operations");
        review.selections().properties().forEach(selection -> operations.set(selection.getKey(),
                operation(selection.getValue(), configurationPolicy.get(selection.getKey()))));
        var artifact = artifact(review.artifact(), review.artifactHash());
        try {
            DeploymentRuntime.validate(config, policy, artifact);
        } catch (CliProblem failure) {
            throw failure;
        } catch (Exception failure) {
            throw invalid();
        }

        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put(CONFIG, bytes(config));
        files.put(POLICY, bytes(policy));
        files.put(OPERATIONS, bytes(review.artifact()));
        files.put(SNAPSHOT, bytes(snapshot(review.artifact(), review.artifactHash())));
        boolean usesSecrets = operations.valueStream().anyMatch(operation -> !operation.path("credentials").isEmpty());
        files.put(COMPOSE, compose(image, usesSecrets).getBytes(StandardCharsets.UTF_8));
        files.put(README, readme(usesSecrets).getBytes(StandardCharsets.UTF_8));
        var lock = JSON.createObjectNode().put("version", 1).put("sourceReviewSha256", review.sha256())
                .put("runtimeImage", image);
        var hashes = lock.putObject("sha256");
        files.forEach((name, contents) -> hashes.put(name, sha256(contents)));
        files.put(LOCK, bytes(lock));
        return files;
    }

    static DeploymentPackage load(Path directory) throws IOException {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw packageIntegrity();
        }
        try {
            var lock = object(readFile(directory.resolve(LOCK)));
            fields(lock, "version", "runtimeImage", "sourceReviewSha256", "sha256");
            version(lock, "version", 1);
            digest(lock, "sourceReviewSha256");
            var hashes = object(lock.path("sha256"));
            if (!keys(hashes).equals(FILES)) {
                throw packageIntegrity();
            }
            Map<String, byte[]> files = new LinkedHashMap<>();
            for (var name : FILES) {
                var contents = readFile(directory.resolve(name));
                if (!sha256(contents).equals(digest(hashes, name))) {
                    throw packageIntegrity();
                }
                files.put(name, contents);
            }
            var config = object(files.get(CONFIG));
            var policy = object(files.get(POLICY));
            version(config, "version", 1);
            version(policy, "version", 1);
            if (!image(lock).equals(image(config))) {
                throw packageIntegrity();
            }
            var model = object(files.get(OPERATIONS));
            return new DeploymentPackage(config, policy, artifact(model, digest(hashes, OPERATIONS)));
        } catch (CliProblem failure) {
            if ("UNSUPPORTED_VERSION".equals(failure.code())) {
                throw failure;
            }
            throw packageIntegrity();
        } catch (IOException failure) {
            throw packageIntegrity();
        }
    }

    private static Review review(Path file) throws IOException {
        return review(object(readFile(file)));
    }

    static Review review(ObjectNode document) throws IOException {
        fields(document, "version", "artifactSha256", "artifact", "reviews", "digest");
        version(document, "version", 1);
        var reviewHash = digest(document, "digest");
        document.remove("digest");
        var artifact = object(document.path("artifact"));
        var artifactHash = digest(document, "artifactSha256");
        if (!reviewHash.equals(sha256(bytes(document))) || !artifactHash.equals(sha256(bytes(artifact)))) {
            throw new CliProblem("REVIEW_INTEGRITY_FAILED", "Download a fresh Studio review and verify its digest.");
        }
        validateArtifact(artifact);
        var selections = object(document.path("reviews"));
        var catalog = artifact.path("operations");
        if (selections.isEmpty() || selections.size() > 24 || !catalog.isArray() || catalog.size() != selections.size()) {
            throw invalid();
        }
        var catalogIds = new TreeSet<String>();
        for (var operation : catalog) {
            var id = text(operation, "operationId");
            var selected = selections.path(id);
            fields(selected, "serverUrl", "confirmedNoAuthentication", "securityAlternative", "resourcePath", "liveAllowed",
                    "allowNonHeaderApiKeys", "protocols", "outputPointers", "argumentProfile", "peers", "credentials");
            var auth = operation.path("authentication");
            if (!catalogIds.add(id) || !text(selected, "serverUrl").equals(text(operation, "serverUrl"))
                    || !keys(object(auth.path("schemes"))).equals(Set.copyOf(strings(selected, "credentials", 16)))
                    || flag(selected, "confirmedNoAuthentication") != flag(auth, "noAuthentication")) {
                throw invalid();
            }
            flag(selected, "liveAllowed");
            strings(selected, "peers", 32);
        }
        return new Review(artifact, selections, artifactHash, reviewHash);
    }

    private static ObjectNode operation(JsonNode selected, JsonNode operator) {
        fields(operator, "peers", "subjects", "serviceIdentity", "credentials");
        var peers = strings(operator, "peers", 32);
        var reviewedPeers = strings(selected, "peers", 32);
        if (peers.isEmpty() || !reviewedPeers.isEmpty() && !Set.copyOf(peers).equals(Set.copyOf(reviewedPeers))) {
            throw invalid();
        }
        var destination = text(selected, "serverUrl");
        var protocols = strings(selected, "protocols", 2);
        if (protocols.isEmpty() || !Set.of("MCP", "A2A").containsAll(protocols)) {
            throw invalid();
        }
        var subjects = callerSubjects(operator);
        var identity = operator.path("serviceIdentity").textValue();
        if (!JwtCallerAuthentication.validSubject(identity)) {
            throw new CliProblem(INVALID_SERVICE_IDENTITY);
        }
        if (!(operator.path("credentials") instanceof ObjectNode refs)
                || !keys(refs).equals(Set.copyOf(strings(selected, "credentials", 16)))
                || refs.valueStream().anyMatch(ref -> !ref.isTextual() || !ref.textValue().matches("file:[A-Za-z0-9][A-Za-z0-9._-]{0,127}"))) {
            throw new CliProblem(INVALID_CREDENTIAL_REFERENCE);
        }
        var operation = JSON.createObjectNode().put("serverUrl", destination).put("resourcePath", text(selected, "resourcePath"))
                .put("serviceIdentity", identity)
                .put("allowNonHeaderApiKeys", flag(selected, "allowNonHeaderApiKeys"));
        operation.set("protocols", JSON.valueToTree(protocols));
        operation.set("subjects", JSON.valueToTree(subjects));
        operation.set("peers", JSON.valueToTree(peers));
        operation.set("outputPointers", JSON.valueToTree(strings(selected, "outputPointers", 32)));
        operation.set("argumentProfile", object(selected.path("argumentProfile")));
        operation.set("credentials", refs);
        return operation;
    }

    private static List<String> callerSubjects(JsonNode operator) {
        try {
            var subjects = strings(operator, "subjects", 64);
            if (subjects.isEmpty() || !subjects.stream().allMatch(JwtCallerAuthentication::validSubject)) throw invalid();
            return subjects;
        } catch (CliProblem invalid) {
            throw new CliProblem(INVALID_CALLER_SUBJECTS);
        }
    }

    static CatalogArtifact artifact(ObjectNode model, String digest) throws IOException {
        validateArtifact(model);
        var contents = bytes(model);
        if (!sha256(contents).equals(digest)) {
            throw packageIntegrity();
        }
        return new CatalogArtifact(new String(contents, StandardCharsets.UTF_8), digest);
    }

    private static void validateArtifact(ObjectNode model) {
        fields(model, "modelVersion", "openApiVersion", "deploymentPolicy", "operations");
        version(model, "modelVersion", 2);
        if (!text(model, "openApiVersion").matches("3\\.[01]\\.(0|[1-9][0-9]{0,2})")
                || !"REVIEW_REQUIRED".equals(text(model, "deploymentPolicy")) || !model.path("operations").isArray()) {
            throw invalid();
        }
        for (var operation : model.path("operations")) {
            fields(operation, "operationId", "sourcePointer", "method", "pathTemplate", "parameters", "requestBody",
                    "responses", "serverUrl", "authentication");
            var method = text(operation, "method").toLowerCase(Locale.ROOT);
            var path = text(operation, "pathTemplate").replace("~", "~0").replace("/", "~1");
            if (!text(operation, "sourcePointer").equals("/paths/" + path + "/" + method)
                    || !operation.path("responses").isArray()) {
                throw invalid();
            }
            operation.path("responses").forEach(response -> fields(response, "status", "mediaType", "schema"));
        }
    }

    private static ObjectNode snapshot(ObjectNode artifact, String digest) {
        var result = JSON.createObjectNode().put("version", 1).put("openApiVersion", text(artifact, "openApiVersion"))
                .put("artifactSha256", digest);
        var operations = result.putArray("operations");
        artifact.path("operations").forEach(operation -> operations.addObject()
                .put("operationId", text(operation, "operationId")).put("method", text(operation, "method"))
                .put("path", text(operation, "pathTemplate")));
        return result;
    }

    private static Set<String> keys(ObjectNode node) {
        var names = new TreeSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static void writeDirectory(Path destination, Map<String, byte[]> files) throws IOException {
        var absolute = destination.toAbsolutePath().normalize();
        if (Files.exists(absolute, LinkOption.NOFOLLOW_LINKS) || absolute.getParent() == null) {
            throw new CliProblem("OUTPUT_EXISTS", "Choose a new output directory in an existing parent.");
        }
        var staging = Files.createTempDirectory(absolute.getParent(), ".api2agent-export-");
        try {
            for (var file : files.entrySet()) {
                Files.write(staging.resolve(file.getKey()), file.getValue(), StandardOpenOption.CREATE_NEW);
            }
            Files.move(staging, absolute);
        } finally {
            if (Files.isDirectory(staging, LinkOption.NOFOLLOW_LINKS)) {
                for (var file : files.keySet()) {
                    Files.deleteIfExists(staging.resolve(file));
                }
                Files.delete(staging);
            }
        }
    }

    private static CliProblem packageIntegrity() {
        return new CliProblem("PACKAGE_INTEGRITY_FAILED", "Check the package file digests against the trusted lock or export a fresh package.");
    }

    private static String compose(String image, boolean usesSecrets) {
        var compose = """
                services:
                  runtime:
                    image: %s
                    user: "10001:10001"
                    read_only: true
                    cap_drop: [ALL]
                    security_opt: [no-new-privileges:true]
                    pids_limit: 128
                    mem_limit: 512m
                    cpus: 2.0
                    ports:
                      - "127.0.0.1:8080:8080"
                    tmpfs:
                      - /tmp:rw,size=64m,mode=1777
                    healthcheck:
                      test: [CMD, java, -jar, /opt/api2agent/api2agent.jar, health, --port, "8080"]
                      interval: 30s
                      timeout: 5s
                      retries: 3
                      start_period: 15s
                    volumes:
                      - type: bind
                        source: .
                        target: /opt/api2agent/package
                        read_only: true
                        bind:
                          create_host_path: false
                """.formatted(image);
        return usesSecrets ? compose + """
                      - type: bind
                        source: ${API2AGENT_SECRET_DIR:?Set API2AGENT_SECRET_DIR to a private absolute directory}
                        target: /run/secrets
                        read_only: true
                        bind:
                          create_host_path: false
                """ : compose;
    }

    private static String readme(boolean usesSecrets) {
        var secrets = usesSecrets
                ? "Set `API2AGENT_SECRET_DIR` to a private absolute directory outside this package. Put credentials there using the filenames in `policy.json`. Give the host UID or GID mapped to container UID 10001 read access to that mount. Restart to rotate credentials. Keep secret values outside the package."
                : "This package has anonymous upstream reads and starts without a secret mount.";
        return """
                # Deploy the reviewed API2Agent package

                Verify the package and image against their trusted release records before starting. `lock.json` identifies the pinned image and the package file digests. The lock detects file changes and requires independent authentication for package integrity against an active attacker.

                %s

                Give the host UID or GID mapped to container UID 10001 read access to the package.

                Run `docker compose config --quiet` and `docker compose up -d` from this directory. The published HTTP port is bound to loopback. Configure a trusted TLS reverse proxy at `publicOrigin` with restricted ingress and enforce an independent egress policy to the reviewed peers. Ensure the application trust store validates HTTPS for approved upstreams and token endpoints. The identity provider must mint RS256 access tokens with the configured issuer and audience ending in `/mcp` or `/a2a`. The production listener serves no Studio routes.

                Use `docker compose ps` to review health. Configure clients using `/mcp`, `/.well-known/agent-card.json` and `/a2a` on the TLS public origin. `openapi-snapshot.json` is a sanitized inventory of reviewed operations. `operations.json` is the normalized model and `policy.json` contains the exact grants. Use synthetic values when sharing a package for review.
                """.formatted(secrets);
    }

    record Review(ObjectNode artifact, ObjectNode selections, String artifactHash, String sha256) {}
}
