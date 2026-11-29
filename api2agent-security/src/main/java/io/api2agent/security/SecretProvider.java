package io.api2agent.security;

import java.io.IOException;

@FunctionalInterface
public interface SecretProvider {
    String resolve(String reference) throws IOException;
}
