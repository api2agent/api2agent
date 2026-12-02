package io.api2agent.cli;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class WindowsAgentPackageTest {
    @Test
    void preservesTheLauncherAndEncodesTheReviewedPayload(@TempDir Path directory) throws Exception {
        var launcher = new byte[]{'M', 'Z', 1};
        var jar = new byte[]{'P', 'K', 2, 3};
        var review = "{}".getBytes(StandardCharsets.UTF_8);
        var output = new ByteArrayOutputStream();
        WindowsAgentPackage.write(Files.write(directory.resolve("template.exe"), launcher),
                Files.write(directory.resolve("api2agent.jar"), jar), review, output);

        var bytes = ByteBuffer.wrap(output.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        var receivedLauncher = new byte[launcher.length];
        bytes.get(receivedLauncher);
        assertArrayEquals(launcher, receivedLauncher);
        var receivedJar = new byte[jar.length];
        var receivedReview = new byte[review.length];
        bytes.get(receivedJar).get(receivedReview);
        assertArrayEquals(jar, receivedJar);
        assertArrayEquals(review, receivedReview);
        assertEquals(jar.length, bytes.getInt());
        assertEquals(review.length, bytes.getInt());
        var signature = new byte[8];
        bytes.get(signature);
        assertEquals("API2AG01", new String(signature, StandardCharsets.US_ASCII));
        assertEquals(0, bytes.remaining());
    }
}
