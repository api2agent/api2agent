package io.api2agent.security;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

public final class SecretProviders implements SecretProvider {
    static final int MAX_CHARACTERS = 4_096;
    private static final Pattern ENV_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,127}");
    private static final Pattern MEMORY_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");

    private final MountedSecrets mounted;
    private final MemorySecrets memory;
    private final Function<String, String> environment;

    public static SecretProviders runtime(Set<Path> roots) throws IOException {
        return new SecretProviders(roots, null, System::getenv);
    }

    public static SecretProviders local(Set<Path> roots, MemorySecrets session) throws IOException {
        return new SecretProviders(roots, Objects.requireNonNull(session), System::getenv);
    }

    SecretProviders(Set<Path> roots, MemorySecrets memory, Function<String, String> environment) throws IOException {
        this.mounted = new MountedSecrets(roots);
        this.memory = memory;
        this.environment = Objects.requireNonNull(environment);
    }

    @Override
    public String resolve(String reference) throws IOException {
        if (!validReference(reference)) {
            throw unavailable();
        }
        int separator = reference.indexOf(':');
        String id = reference.substring(separator + 1);
        try {
            String value = switch (reference.substring(0, separator)) {
                case "env" -> environment.apply(id);
                case "file" -> mounted.resolve(id);
                case "memory" -> memory == null ? null : memory.resolve(id);
                default -> null;
            };
            if (value == null || value.isBlank() || value.length() > MAX_CHARACTERS) {
                throw unavailable();
            }
            return value;
        } catch (IOException | RuntimeException failure) {
            throw unavailable();
        }
    }

    static boolean validReference(String reference) {
        if (reference == null || reference.length() < 5 || reference.length() > 4_096) {
            return false;
        }
        if (reference.startsWith("env:")) {
            return ENV_NAME.matcher(reference.substring(4)).matches();
        }
        if (reference.startsWith("memory:")) {
            return memoryId(reference.substring(7));
        }
        return reference.startsWith("file:") && reference.length() > 5
                && reference.substring(5).chars().noneMatch(Character::isISOControl);
    }

    static boolean memoryId(String id) {
        return id != null && MEMORY_ID.matcher(id).matches();
    }

    static IOException unavailable() {
        return new IOException("Secret unavailable.");
    }
}
