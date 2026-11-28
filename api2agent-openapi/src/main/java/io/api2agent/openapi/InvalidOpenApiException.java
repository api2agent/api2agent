package io.api2agent.openapi;

import java.io.IOException;

public final class InvalidOpenApiException extends IOException {
    InvalidOpenApiException(String message) {
        super(message);
    }
}
