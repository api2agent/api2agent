package io.api2agent.security;

import io.api2agent.rest.RestExecutor;
import java.util.Objects;

public final class RuntimeAudit implements RestExecutor.Audit {
    private final System.Logger logger;

    public RuntimeAudit(System.Logger logger) {
        this.logger = Objects.requireNonNull(logger);
    }

    @Override
    public void record(RestExecutor.Event event) {
        String operation = safe(event.operation(), "[A-Za-z0-9_.-]{1,128}");
        String actor = safe(event.actor(), "[0-9a-f]{32}");
        String outcome = event.outcome() == null ? "SUCCESS" : event.outcome().name();
        logger.log(System.Logger.Level.INFO,
                "timestamp={0} correlation={1} actor={2} operation={3} outcome={4} status={5} elapsedNanos={6}",
                event.timestamp(), event.correlationId(), actor, operation, outcome, event.upstreamStatus(),
                event.elapsedNanos());
    }

    private static String safe(String value, String pattern) {
        return value != null && value.matches(pattern) ? value : "-";
    }
}
