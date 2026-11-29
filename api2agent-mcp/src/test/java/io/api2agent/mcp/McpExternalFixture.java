package io.api2agent.mcp;

import com.fasterxml.jackson.databind.json.JsonMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

class McpExternalFixture {
    @TempDir Path directory;

    @Test
    void serveIndependentClients() throws Exception {
        var control = Path.of(System.getProperty("mcp.fixture.directory"));
        var json = JsonMapper.builder().build();
        try (var fixture = new McpFixture(directory, Set.of())) {
            var settings = json.createObjectNode().put("endpoint", fixture.endpoint.toString())
                    .put("digest", fixture.digest).put("reader", fixture.bearer("reader"))
                    .put("other", fixture.bearer("other")).put("wrongAudience", fixture.bearer("reader", "wrong", ""))
                    .put("conformance", fixture.bearer("conformance"));
            Files.writeString(control.resolve("fixture.json"), settings.toString());
            long start = System.nanoTime();
            while (Files.notExists(control.resolve("stop")) && System.nanoTime() - start < Duration.ofMinutes(5).toNanos()) {
                Thread.sleep(100);
            }
            var counts = json.createObjectNode().put("credentialLookups", fixture.lookups.get())
                    .put("businessRequests", fixture.requests.get())
                    .put("validUpstreamHeaders", fixture.validUpstreamHeaders.get());
            Files.writeString(control.resolve("counts.json"), counts.toString());
            assertTrue(Files.exists(control.resolve("stop")), "Independent client run timed out");
        }
    }
}
