package io.api2agent.cli;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

final class WindowsAgentPackage {
    private static final String TEMPLATE = "api2agent-windows-template.exe";
    private static final byte[] MARKER = "API2AG01".getBytes(StandardCharsets.US_ASCII);
    static final int MAX_JAR_BYTES = 128 * 1024 * 1024;
    private static final int MAX_TEMPLATE_BYTES = 256 * 1024 * 1024;

    private WindowsAgentPackage() {}

    static Path templateBeside(Path jar) {
        if (!System.getProperty("os.name").startsWith("Windows")
                || !Set.of("amd64", "x86_64").contains(System.getProperty("os.arch").toLowerCase(Locale.ROOT))) {
            return null;
        }
        var template = jar.toAbsolutePath().resolveSibling(TEMPLATE);
        return Files.isRegularFile(template) ? template : null;
    }

    static void write(Path launcher, Path jar, byte[] review, OutputStream output) throws IOException {
        int jarSize = size(jar, MAX_JAR_BYTES);
        int launcherSize = size(launcher, MAX_TEMPLATE_BYTES);
        if (review.length < 1 || review.length > PackageJson.MAX_DOCUMENT) {
            throw new IOException("The local review exceeds the package size limit.");
        }
        try (var source = Files.newInputStream(launcher)) {
            if (source.read() != 'M' || source.read() != 'Z') {
                throw new IOException("The Windows launcher is invalid.");
            }
            output.write('M');
            output.write('Z');
            copy(source, launcherSize - 2, output);
        }
        try (var source = Files.newInputStream(jar)) {
            copy(source, jarSize, output);
        }
        output.write(review);
        output.write(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(jarSize).putInt(review.length).put(MARKER).array());
    }

    private static int size(Path file, int maximum) throws IOException {
        long length = Files.size(file);
        if (length < 1 || length > maximum) {
            throw new IOException("The Windows package input exceeds its size limit.");
        }
        return (int) length;
    }

    private static void copy(java.io.InputStream input, int length, OutputStream output) throws IOException {
        byte[] buffer = new byte[65_536];
        int remaining = length;
        while (remaining > 0) {
            int count = input.read(buffer, 0, Math.min(buffer.length, remaining));
            if (count < 0) {
                throw new IOException("The Windows package input changed during export.");
            }
            output.write(buffer, 0, count);
            remaining -= count;
        }
        if (input.read() >= 0) {
            throw new IOException("The Windows package input changed during export.");
        }
    }
}
