package io.api2agent.security;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class MountedSecrets {
    private static final int MAX_BYTES = 8_192;
    private static final int MAX_COMPONENTS = 64;

    private record Root(Path configured, Path real) {}

    private final List<Root> roots;

    MountedSecrets(Set<Path> configuredRoots) throws IOException {
        var reviewed = new ArrayList<Root>();
        for (Path configured : Set.copyOf(configuredRoots)) {
            if (!validPath(configured) || !configured.isAbsolute() || configured.getNameCount() == 0) {
                throw new IllegalArgumentException("Invalid mounted secret root.");
            }
            try {
                Path real = configured.toRealPath();
                if (!Files.isDirectory(real, NOFOLLOW_LINKS) || real.getNameCount() == 0) {
                    throw SecretProviders.unavailable();
                }
                reviewed.add(new Root(configured, real));
            } catch (IOException | RuntimeException failure) {
                throw SecretProviders.unavailable();
            }
        }
        reviewed.sort(Comparator.comparingInt((Root root) -> root.configured().getNameCount()).reversed());
        roots = List.copyOf(reviewed);
    }

    String resolve(String location) throws IOException {
        Path path = Path.of(location);
        if (!validPath(path) || (!path.isAbsolute() && (path.getRoot() != null || roots.size() != 1))) {
            throw SecretProviders.unavailable();
        }
        Path absolute = path.isAbsolute() ? path : roots.getFirst().configured().resolve(path);
        Root root = roots.stream().filter(candidate -> absolute.startsWith(candidate.configured()))
                .findFirst().orElseThrow(SecretProviders::unavailable);
        Path real = absolute.toRealPath();
        if (!real.startsWith(root.real()) || real.equals(root.real()) || real.getNameCount() > MAX_COMPONENTS) {
            throw SecretProviders.unavailable();
        }
        try (var directory = Files.newDirectoryStream(real.getRoot())) {
            if (directory instanceof SecureDirectoryStream<Path> secure) {
                return readRelative(secure, real, 0);
            }
        }
        return readCanonical(real);
    }

    private static boolean validPath(Path path) {
        if (path.getNameCount() > MAX_COMPONENTS) {
            return false;
        }
        for (Path component : path) {
            String name = component.toString();
            if (name.isEmpty() || name.equals(".") || name.equals("..") || name.indexOf(':') >= 0
                    || name.endsWith(".") || name.endsWith(" ")) {
                return false;
            }
        }
        return true;
    }

    private static String readRelative(SecureDirectoryStream<Path> directory, Path path, int component)
            throws IOException {
        Path name = path.getName(component);
        if (component < path.getNameCount() - 1) {
            try (var next = directory.newDirectoryStream(name, NOFOLLOW_LINKS)) {
                return readRelative(next, path, component + 1);
            }
        }
        requireRegular(directory.getFileAttributeView(name, BasicFileAttributeView.class, NOFOLLOW_LINKS)
                .readAttributes());
        try (var channel = directory.newByteChannel(name, Set.of(READ, NOFOLLOW_LINKS))) {
            return decode(Channels.newInputStream(channel));
        }
    }

    private static String readCanonical(Path real) throws IOException {
        BasicFileAttributes before = Files.readAttributes(real, BasicFileAttributes.class, NOFOLLOW_LINKS);
        requireRegular(before);
        if (!real.equals(real.toRealPath())) {
            throw SecretProviders.unavailable();
        }
        try (var stream = Files.newInputStream(real, READ, NOFOLLOW_LINKS)) {
            String value = decode(stream);
            BasicFileAttributes after = Files.readAttributes(real, BasicFileAttributes.class, NOFOLLOW_LINKS);
            requireRegular(after);
            if (!real.equals(real.toRealPath()) || !Objects.equals(before.fileKey(), after.fileKey())
                    || !before.creationTime().equals(after.creationTime())) {
                throw SecretProviders.unavailable();
            }
            return value;
        }
    }

    private static void requireRegular(BasicFileAttributes attributes) throws IOException {
        if (!attributes.isRegularFile() || attributes.size() < 1 || attributes.size() > MAX_BYTES) {
            throw SecretProviders.unavailable();
        }
    }

    private static String decode(InputStream stream) throws IOException {
        byte[] bytes = stream.readNBytes(MAX_BYTES + 1);
        try {
            if (bytes.length == 0 || bytes.length > MAX_BYTES) {
                throw SecretProviders.unavailable();
            }
            int length = bytes.length;
            if (bytes[length - 1] == '\n') {
                length--;
                if (length > 0 && bytes[length - 1] == '\r') {
                    length--;
                }
            }
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, length)).toString();
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
