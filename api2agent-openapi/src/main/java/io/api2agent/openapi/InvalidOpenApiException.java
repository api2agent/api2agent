package io.api2agent.openapi;

import java.io.IOException;

public final class InvalidOpenApiException extends IOException {
    public enum Kind { INVALID_DOCUMENT, UNSUPPORTED_VERSION }

    private final Kind kind;

    InvalidOpenApiException(String message) {
        this(message, Kind.INVALID_DOCUMENT);
    }

    private InvalidOpenApiException(String message, Kind kind) {
        super(message);
        this.kind = kind;
    }

    static InvalidOpenApiException unsupportedVersion() {
        return new InvalidOpenApiException("Unsupported OpenAPI revision.", Kind.UNSUPPORTED_VERSION);
    }

    public Kind kind() {
        return kind;
    }
}
