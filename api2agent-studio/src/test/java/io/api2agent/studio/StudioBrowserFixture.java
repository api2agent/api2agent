package io.api2agent.studio;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class StudioBrowserFixture {
    @Test
    void servesTheBundledStudioToAnIndependentBrowser() throws Exception {
        var directory = Path.of(System.getProperty("studio.browser.directory"));
        try (var studio = StudioServer.start(0, Set.of(), Set.of())) {
            var details = StudioJson.JSON.createObjectNode().put("origin", studio.origin().toString())
                    .put("launch", studio.launchUri().toString());
            Files.writeString(directory.resolve("studio.json"), details.toString());
            long start = System.nanoTime();
            while (Files.notExists(directory.resolve("stop")) && System.nanoTime() - start < Duration.ofMinutes(5).toNanos()) {
                Thread.sleep(100);
            }
            assertTrue(Files.exists(directory.resolve("stop")), "Browser verification timed out");
        }
    }
}
