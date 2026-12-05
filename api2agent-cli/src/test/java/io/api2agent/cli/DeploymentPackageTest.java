package io.api2agent.cli;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.openapi.LocalOpenApiConverter;
import io.api2agent.studio.StudioDeployment;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.HashMap;
import java.util.Set;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static io.api2agent.cli.PackageJson.*;
import static org.junit.jupiter.api.Assertions.*;

class DeploymentPackageTest {
    private static final String SOURCE = """
            {"openapi":"3.1.0","info":{"title":"Products","version":"1"},
             "servers":[{"url":"https://api.example.test"}],"paths":{"/demo":{"get":{
             "operationId":"getDemo","description":"Excluded upstream prose",
             "responses":{"200":{"description":"Demo","content":{"application/json":{"schema":{
             "type":"object","properties":{"id":{"type":"string","default":"omitted metadata"}}}}}}}}}}}
            """;
    private static final String IMAGE = "example.test/team/api2agent@sha256:" + "a".repeat(64);

    @TempDir Path temporary;

    @Test
    void exportsIdenticalPortablePackagesAndValidatesStartupInputs() throws Exception {
        var review = write("review.json", review());
        var settings = settings(review);
        var one = temporary.resolve("one");
        var two = temporary.resolve("two");
        assertEquals(0, run("export", "--review", review.toString(), "--deployment", settings.toString(), "--output", one.toString()).code());
        assertEquals(0, run("export", "--review", review.toString(), "--deployment", settings.toString(), "--output", two.toString()).code());
        var expected = Set.of("config.json", "policy.json", "operations.json", "openapi-snapshot.json", "compose.yaml", "README.md", "lock.json");
        try (var files = Files.list(one)) {
            assertEquals(expected, Set.copyOf(files.map(path -> path.getFileName().toString()).toList()));
        }
        for (var name : expected) {
            assertArrayEquals(Files.readAllBytes(one.resolve(name)), Files.readAllBytes(two.resolve(name)));
            assertFalse(Files.readString(one.resolve(name)).contains("omitted metadata"));
            assertFalse(Files.readString(one.resolve(name)).contains("Excluded upstream prose"));
        }
        var compose = Files.readString(one.resolve("compose.yaml"));
        assertTrue(compose.contains(IMAGE));
        assertFalse(compose.contains("API2AGENT_SECRET_DIR"));
        assertFalse(compose.contains("target: /run/secrets"));
        var secrets = Files.createDirectory(temporary.resolve("secrets"));
        var doctor = run("doctor", "--package", one.toString(), "--secrets", secrets.toString(), "--json");
        assertEquals(0, doctor.code(), doctor::output);
        assertEquals("PACKAGE_READY", JSON.readTree(doctor.output()).path("code").textValue());
        Files.writeString(one.resolve("policy.json"), "{}");
        var serve = run("serve", "--package", one.toString(), "--secrets", secrets.toString(), "--json");
        assertEquals(1, serve.code());
        assertEquals("PACKAGE_INTEGRITY_FAILED", JSON.readTree(serve.output()).path("code").textValue());
    }

    @Test
    void rejectsChangedReviewAndUnrecognizedRuntimeConfiguration() throws Exception {
        var valid = write("valid.json", review());
        var settings = settings(valid);
        var changed = review().put("secret", "ignored input must never appear");
        var rejected = temporary.resolve("rejected");
        var command = run("export", "--review", write("changed.json", changed).toString(), "--deployment", settings.toString(),
                "--output", rejected.toString(), "--json");
        assertEquals(1, command.code());
        assertFalse(Files.exists(rejected));
        assertFalse(command.output().contains("ignored input"));
        var extra = (ObjectNode) JSON.readTree(Files.readAllBytes(settings));
        extra.put("unchecked", "credential-shaped input");
        command = run("export", "--review", valid.toString(), "--deployment", write("extra.json", extra).toString(),
                "--output", rejected.toString(), "--json");
        assertEquals(1, command.code());
        assertFalse(Files.exists(rejected));
        assertFalse(command.output().contains("credential-shaped input"));
    }

    @Test
    void rejectsUnreviewedArtifactMetadataEvenWhenDigestsWereRecomputed() throws Exception {
        var review = write("valid.json", review());
        var settings = settings(review);
        var injected = review();
        var artifact = (ObjectNode) injected.path("artifact");
        artifact.put("metadata", "private metadata fixture");
        injected.put("artifactSha256", sha256(bytes(artifact))).remove("digest");
        injected.put("digest", sha256(bytes(injected)));
        var output = temporary.resolve("package");
        var result = run("export", "--review", write("injected.json", injected).toString(), "--deployment",
                settings.toString(), "--output", output.toString(), "--json");
        assertEquals(1, result.code(), result::output);
        assertFalse(Files.exists(output));
        assertFalse(result.output().contains("private metadata fixture"));
    }

    @Test
    void rejectsInvalidPackageVersionBeforeRuntimeStarts() throws Exception {
        var original = review();
        var review = write("review.json", original);
        var settings = settings(review);
        var configured = (ObjectNode) JSON.readTree(Files.readAllBytes(settings));
        configured.put("version", 2);
        var result = run("export", "--review", review.toString(), "--deployment", write("unsupported.json", configured).toString(),
                "--output", temporary.resolve("unused").toString(), "--json");
        assertEquals(1, result.code());
        assertEquals("UNSUPPORTED_VERSION", JSON.readTree(result.output()).path("code").textValue());
        assertEquals(2, run("doctor", "--secrets", "unused", "--json").code());
        assertEquals(2, run("serve", "--package", "unused", "--port", "65536", "--json").code());
    }

    @Test
    void identifiesInvalidProtectedServiceFieldsWithoutEchoingTheirValues() throws Exception {
        var source = review();
        var operator = object(Files.readAllBytes(settings(write("review.json", source))));
        assertRejectedField(source, operator.deepCopy().put("publicOrigin", "https://agent.example.test/untrusted-fixture"),
                "INVALID_PUBLIC_ORIGIN", "Public HTTPS origin");
        assertRejectedField(source, operator.deepCopy().put("issuer", "http://untrusted-fixture.example.test"),
                "INVALID_TRUSTED_ISSUER", "Trusted issuer");
        assertRejectedField(source, operator.deepCopy().put("publicKeyPem", "-----BEGIN PUBLIC KEY-----\nuntrusted-fixture\n-----END PUBLIC KEY-----"),
                "INVALID_RSA_PUBLIC_KEY", "RSA public key");
        assertRejectedField(source, operator.deepCopy().put("runtimeImage", "example.test/api2agent:untrusted-fixture"),
                "IMAGE_DIGEST_REQUIRED", "Pinned runtime image");

        var subjects = operator.deepCopy();
        ((ObjectNode) subjects.at("/operations/getDemo")).putArray("subjects").add("untrusted-fixture\n");
        assertRejectedField(source, subjects, "INVALID_CALLER_SUBJECTS", "Authorized caller subjects");

        var identity = operator.deepCopy();
        ((ObjectNode) identity.at("/operations/getDemo")).put("serviceIdentity", "untrusted-fixture\n");
        assertRejectedField(source, identity, "INVALID_SERVICE_IDENTITY", "Upstream service identity");

        var credentials = operator.deepCopy();
        ((ObjectNode) credentials.at("/operations/getDemo")).putObject("credentials").put("extra", "untrusted-fixture");
        assertRejectedField(source, credentials, "INVALID_CREDENTIAL_REFERENCE", "file:<filename>");
    }

    private static void assertRejectedField(ObjectNode review, ObjectNode operator, String code, String field) {
        var problem = assertThrows(CliProblem.class, () -> DeploymentPackage.archive(review, operator));
        assertEquals(code, problem.code());
        assertTrue(problem.getMessage().contains(field), problem::getMessage);
        assertFalse(problem.getMessage().contains("untrusted-fixture"));
        var studio = assertThrows(StudioDeployment.Rejected.class, () -> DeploymentPackage.archiveForStudio(review, operator));
        assertEquals(code, studio.problem().name());
        assertEquals(problem.getMessage(), studio.problem().guidance());
    }

    @Test
    void verifiesBothSyntheticProtocolsHeadlessly() throws Exception {
        var result = run("demo", "--check", "--json");
        assertEquals(0, result.code(), result::output);
        assertEquals("DEMO_VERIFIED", JSON.readTree(result.output()).path("code").textValue());
    }

    @Test
    void quickPreviewRequiresPeerApprovalAndStartsOnlyItsSelectedProtocol() throws Exception {
        var plan = review();
        var selection = (ObjectNode) plan.at("/reviews/getDemo");
        plan.remove("digest");
        selection.putArray("protocols").add("A2A");
        plan.put("digest", sha256(bytes(plan)));
        assertThrows(CliProblem.class, () -> QuickAgent.activate(plan, "127.0.0.1"));
        assertThrows(CliProblem.class, () -> QuickAgent.activate(plan, "192.0.2.10,192.0.2.10"));
        assertThrows(CliProblem.class, () -> QuickAgent.activate(plan.deepCopy().put("digest", "0".repeat(64)), "192.0.2.10"));
        var active = QuickAgent.activate(plan, "192.0.2.10");
        assertFalse(selection.path("liveAllowed").asBoolean());
        assertTrue(active.at("/reviews/getDemo/liveAllowed").asBoolean());
        assertEquals("192.0.2.10", active.at("/reviews/getDemo/peers/0").asText());
        assertThrows(CliProblem.class, () -> QuickAgent.activate(active, "192.0.2.10"));
        try (var agent = new LocalAgent().start(active)) {
            assertTrue(agent.addresses().path("a2a").asText().matches("https://127\\.0\\.0\\.1:\\d+/a2a"));
            assertFalse(agent.addresses().has("mcp"));
        }
        selection.putArray("protocols").add("MCP");
        plan.remove("digest");
        plan.put("digest", sha256(bytes(plan)));
        try (var agent = new LocalAgent().start(QuickAgent.activate(plan, "192.0.2.10"))) {
            assertTrue(agent.addresses().path("mcp").asText().matches("https://127\\.0\\.0\\.1:\\d+/mcp"));
            assertFalse(agent.addresses().has("a2a"));
        }
    }

    @Test
    void studioDownloadContainsTheSameDeploymentAsTheCliExport() throws Exception {
        var document = review();
        var review = write("review.json", document);
        var settings = settings(review);
        var operator = object(Files.readAllBytes(settings));
        var zip = DeploymentPackage.archive(document, operator);
        assertArrayEquals(zip, DeploymentPackage.archive(document, operator));
        var directory = temporary.resolve("deployment");
        DeploymentPackage.export(review, settings, directory);
        var files = new HashMap<String, byte[]>();
        try (var input = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var item = input.getNextEntry(); item != null; item = input.getNextEntry()) {
                files.put(item.getName(), input.readAllBytes());
            }
        }
        try (var exported = Files.list(directory)) {
            for (var file : exported.toList()) {
                assertArrayEquals(Files.readAllBytes(file), files.remove(file.getFileName().toString()));
            }
        }
        assertTrue(files.isEmpty());
    }

    private Path settings(Path review) throws Exception {
        var destination = temporary.resolve("deployment.json");
        var generated = run("init", "--review", review.toString(), "--output", destination.toString());
        assertEquals(0, generated.code(), generated::output);
        var config = (ObjectNode) JSON.readTree(Files.readAllBytes(destination));
        var keys = KeyPairGenerator.getInstance("RSA").generateKeyPair();
        var publicKey = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(keys.getPublic().getEncoded());
        config.put("publicOrigin", "https://agent.example.test").put("issuer", "https://login.example.test")
                .put("runtimeImage", IMAGE).put("publicKeyPem", "-----BEGIN PUBLIC KEY-----\n" + publicKey + "\n-----END PUBLIC KEY-----");
        var operation = (ObjectNode) config.at("/operations/getDemo");
        operation.put("serviceIdentity", "read-only");
        operation.putArray("subjects").add("reviewer");
        operation.putArray("peers").add("192.0.2.10");
        Files.write(destination, bytes(config));
        return destination;
    }

    private static ObjectNode review() throws Exception {
        var parser = new LocalOpenApiConverter();
        var selected = JSON.createObjectNode().put("version", 1).put("metadataReviewed", true);
        selected.putObject("operations").putObject("getDemo").put("serverUrl", "https://api.example.test")
                .put("confirmedNoAuthentication", true);
        var artifact = parser.exportReviewed(parser.inspectUpload("products.json", SOURCE.getBytes(StandardCharsets.UTF_8)), selected);
        var document = JSON.createObjectNode().put("version", 1).put("artifactSha256", artifact.sha256());
        document.set("artifact", JSON.readTree(artifact.canonicalJson()));
        var review = document.putObject("reviews").putObject("getDemo").put("serverUrl", "https://api.example.test")
                .put("confirmedNoAuthentication", true).put("resourcePath", "/demo").put("liveAllowed", false)
                .put("allowNonHeaderApiKeys", false);
        review.putArray("protocols").add("MCP").add("A2A");
        review.putArray("outputPointers").add("/id");
        review.putArray("peers");
        review.putArray("credentials");
        review.putObject("argumentProfile");
        return document.put("digest", sha256(bytes(document)));
    }

    private Path write(String name, ObjectNode value) throws Exception {
        return Files.write(temporary.resolve(name), bytes(value));
    }

    private record Result(int code, String output) {}

    private static Result run(String... arguments) {
        var output = new ByteArrayOutputStream();
        var stream = new PrintStream(output, true, StandardCharsets.UTF_8);
        return new Result(Cli.run(arguments, stream, stream), output.toString(StandardCharsets.UTF_8));
    }
}
