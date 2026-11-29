package io.api2agent.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.OS;

class SecretProvidersTest {
    @TempDir Path directory;

    @Test
    void resolvesOnlyWellFormedEnvironmentReferences() throws IOException {
        var providers = new SecretProviders(Set.of(), null, name -> name.equals("CATALOG_KEY") ? "sample-key" : null);

        assertEquals("sample-key", providers.resolve("env:CATALOG_KEY"));
        for (String invalid : Set.of("env:OTHER_KEY", "env:CATALOG-KEY", "other:CATALOG_KEY", "sample-key")) {
            var failure = assertThrows(IOException.class, () -> providers.resolve(invalid));
            assertFalse(failure.toString().contains(invalid));
        }
    }

    @Test
    void resolvesBoundedUtf8FilesInsideAnApprovedRoot() throws IOException {
        Path root = Files.createDirectory(directory.resolve("mount"));
        Path allowed = Files.writeString(root.resolve("catalog"), "sample-é\r\n");
        var providers = SecretProviders.runtime(Set.of(root));

        assertEquals("sample-é", providers.resolve("file:" + allowed));
        assertEquals("sample-é", providers.resolve("file:catalog"));
        Files.write(allowed, new byte[8_193]);
        assertThrows(IOException.class, () -> providers.resolve("file:catalog"));
        Files.write(allowed, new byte[] {(byte) 0xc3, (byte) 0x28});
        assertThrows(IOException.class, () -> providers.resolve("file:catalog"));
    }

    @Test
    void deniesOutsideFilesTraversalAndDirectories() throws IOException {
        Path root = Files.createDirectory(directory.resolve("mount"));
        Path outside = Files.writeString(directory.resolve("outside"), "synthetic-outside");
        var providers = SecretProviders.runtime(Set.of(root));

        for (String path : Set.of(outside.toString(), "../outside", root.toString(), "./catalog")) {
            assertThrows(IOException.class, () -> providers.resolve("file:" + path));
        }
    }

    @Test
    void resolvesManagedLinksOnlyWithinTheApprovedMount() throws IOException, InterruptedException {
        Path root = Files.createDirectory(directory.resolve("mount"));
        Path version = Files.createDirectory(root.resolve("version"));
        Files.writeString(version.resolve("allowed"), "synthetic-inside");
        Path external = Files.createDirectory(directory.resolve("external"));
        Files.writeString(external.resolve("outside"), "synthetic-outside");
        Path managed = root.resolve("managed");
        Path forbidden = root.resolve("forbidden");
        try {
            linkDirectory(managed, version);
            linkDirectory(forbidden, external);
            var providers = SecretProviders.runtime(Set.of(root));

            assertEquals("synthetic-inside", providers.resolve("file:managed/allowed"));
            assertThrows(IOException.class, () -> providers.resolve("file:forbidden/outside"));
        } finally {
            Files.deleteIfExists(managed);
            Files.deleteIfExists(forbidden);
        }
    }

    @Test
    void memoryReferencesAreSessionLocalExpiringAndRevocable() throws IOException {
        var clock = new TestClock(Instant.parse("2026-01-01T00:00:00Z"));
        try (var session = new MemorySecrets(clock, 1); var other = new MemorySecrets()) {
            var local = SecretProviders.local(Set.of(), session);
            var otherLocal = SecretProviders.local(Set.of(), other);
            var runtime = SecretProviders.runtime(Set.of());
            char[] value = "sample-temporary".toCharArray();
            session.put("catalog", value, Duration.ofSeconds(10));
            value[0] = 'z';

            assertEquals("sample-temporary", local.resolve("memory:catalog"));
            assertThrows(IOException.class, () -> otherLocal.resolve("memory:catalog"));
            assertThrows(IOException.class, () -> runtime.resolve("memory:catalog"));
            assertThrows(IllegalStateException.class,
                    () -> session.put("other", value, Duration.ofSeconds(10)));
            clock.advance(Duration.ofSeconds(10));
            assertThrows(IOException.class, () -> local.resolve("memory:catalog"));
            session.put("catalog", value, Duration.ofSeconds(10));
            session.revoke("catalog");
            assertThrows(IOException.class, () -> local.resolve("memory:catalog"));
            session.put("catalog", value, Duration.ofSeconds(10));
            session.close();
            assertThrows(IOException.class, () -> local.resolve("memory:catalog"));
        }
    }

    private static void linkDirectory(Path link, Path target) throws IOException, InterruptedException {
        if (!OS.WINDOWS.isCurrentOs()) {
            Files.createSymbolicLink(link, target);
            return;
        }
        var process = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "$null = New-Item -ItemType Junction -Path $env:API2AGENT_TEST_LINK -Target $env:API2AGENT_TEST_TARGET -ErrorAction Stop");
        process.environment().put("API2AGENT_TEST_LINK", link.toString());
        process.environment().put("API2AGENT_TEST_TARGET", target.toString());
        var junction = process.start();
        if (!junction.waitFor(10, TimeUnit.SECONDS)) {
            junction.destroyForcibly();
            throw new IOException("Timed out creating junction fixture.");
        }
        if (junction.exitValue() != 0) {
            throw new IOException("Could not create junction fixture.");
        }
    }
}
