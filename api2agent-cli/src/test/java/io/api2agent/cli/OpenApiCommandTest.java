package io.api2agent.cli;

import io.api2agent.studio.QuickConversion;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiCommandTest {
    @TempDir Path directory;
    private static final String SPEC = """
            {"openapi":"3.0.3","info":{"title":"Health","version":"1"},
             "servers":[{"url":"https://api.example.test"}],
             "paths":{"/health":{"get":{"operationId":"getHealth","responses":{"200":{"description":"OK",
             "content":{"application/json":{"schema":{"type":"object","properties":{"status":{"type":"string"}}}}}}}}}}}
            """;

    private String invoke(int expected, String... args) {
        var bytes = new ByteArrayOutputStream();
        var stream = new PrintStream(bytes);
        assertEquals(expected, Cli.run(args, stream, stream), bytes::toString);
        return bytes.toString();
    }

    @Test
    void excludesOnlyTheSessionGeneratorTimingWarningFromChecks() {
        var record = new LogRecord(Level.WARNING, "SecureRandom initialization time");
        record.setSourceClassName("org.apache.catalina.util.SessionIdGeneratorBase");
        record.setSourceMethodName("createSecureRandom");
        assertTrue(Cli.sessionStartupTiming(record));
        record.setThrown(new IllegalStateException());
        assertFalse(Cli.sessionStartupTiming(record));
        record.setThrown(null);
        record.setLevel(Level.SEVERE);
        assertFalse(Cli.sessionStartupTiming(record));
        record.setLevel(Level.WARNING);
        record.setSourceMethodName("getDefaultAlgorithm");
        assertFalse(Cli.sessionStartupTiming(record));
    }

    @Test
    void explainsTheQuickStartWithoutOpeningAFile() {
        for (var command : new String[]{"serve", "convert"}) {
            assertTrue(invoke(0, command, "--help").contains("examples/health.yaml"));
        }
    }

    @Test
    void convertsOneNativeProjectAndProtectsExistingFiles() throws Exception {
        var source = Files.writeString(directory.resolve("my api.json"), SPEC).toString();
        var output = directory.resolve("agent.zip");
        assertTrue(invoke(0, "convert", source, "--output", output.toString()).contains("getHealth"));
        try (var zip = new ZipFile(output.toFile())) {
            assertNotNull(zip.getEntry("agent.py"));
            assertNotNull(zip.getEntry("README.md"));
            assertTrue(new String(zip.getInputStream(zip.getEntry("request.json")).readAllBytes()).contains("getHealth"));
        }
        var original = Files.readAllBytes(output);
        assertTrue(invoke(1, "convert", source, "--output", output.toString()).contains("OUTPUT_EXISTS"));
        assertArrayEquals(original, Files.readAllBytes(output));
    }

    @Test
    void listsAndSelectsAnOperationForMcp() throws Exception {
        var source = Files.writeString(directory.resolve("two.json"), SPEC.replace("\"/health\":",
                "\"/ping\":{\"get\":{\"operationId\":\"ping\",\"responses\":{\"204\":{\"description\":\"OK\"}}}},\"/health\":")).toString();
        invoke(1, "serve", "a2a", source, "--check");
        var live = QuickConversion.livePlan("two.json", Files.readString(Path.of(source)), "A2A", "getHealth");
        var selected = QuickAgent.activate(live, "8.8.8.8");
        assertEquals(1, selected.path("reviews").size());
        assertTrue(selected.at("/reviews/getHealth/liveAllowed").asBoolean());
        String list = invoke(0, "convert", source, "--list", "--json");
        assertEquals(2, PackageJson.JSON.readTree(list).path("mappings").size());
        var output = directory.resolve("tool.zip");
        invoke(1, "convert", source, "--operation", "absent", "--output", output.toString());
        assertFalse(Files.exists(output));
        invoke(0, "convert", source, "--protocol", "mcp", "--language", "node", "--operation", "ping", "--output", output.toString());
        try (var zip = new ZipFile(output.toFile())) {
            assertNotNull(zip.getEntry("agent.mjs"));
            var request = PackageJson.JSON.readTree(zip.getInputStream(zip.getEntry("request.json")));
            assertEquals("ping", request.at("/params/name").asText());
        }
    }

    @Test
    void rejectsInvalidInputsAndUnsafeLiveShortcuts() throws Exception {
        var path = directory.resolve("bad.json");
        Files.writeString(path, "private-data".repeat(6000));
        assertFalse(invoke(1, "convert", path.toString()).contains("private-data"));
        Files.write(path, new byte[]{(byte) 0xff});
        invoke(1, "convert", path.toString());
        Files.writeString(path, SPEC);
        invoke(2, "serve", "a2a", path.toString(), "--peers", "127.0.0.1");
        invoke(2, "serve", "a2a", path.toString(), "--operation", "getHealth", "--peers", "127.0.0.1", "--check");
        assertTrue(invoke(1, "serve", "mcp", path.toString(), "--operation", "getHealth", "--peers", "invalid")
                .contains("QUICK_PEERS_REQUIRED"));
        invoke(2, "convert", path.toString(), "--protocol", "other");
        invoke(2, "convert", path.toString(), "--list", "--output", "agent.zip");
        Files.writeString(path, SPEC.replace("\"get\"", "\"post\""));
        invoke(1, "serve", "a2a", path.toString(), "--check");
    }

    @Test
    void checksBothProtocolsLocallyWithNoUpstream() throws Exception {
        String source = Files.writeString(directory.resolve("health.json"), SPEC).toString();
        for (var protocol : new String[]{"a2a", "mcp"}) {
            var result = PackageJson.JSON.readTree(invoke(0, "serve", protocol, source, "--check", "--json"));
            assertEquals("MOCK_VERIFIED", result.path("code").asText());
            assertTrue(result.path("message").asText().contains("getHealth"));
        }
    }
}
