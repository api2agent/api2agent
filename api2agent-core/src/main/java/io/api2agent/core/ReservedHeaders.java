package io.api2agent.core;

import java.util.Locale;
import java.util.Set;

public final class ReservedHeaders {
    private static final Set<String> NAMES = Set.of("authorization", "proxy-authorization", "cookie", "set-cookie",
            "host", "connection", "content-length", "content-type", "accept", "transfer-encoding", "expect", "upgrade",
            "te", "trailer", "keep-alive", "forwarded", "proxy-connection", "x-http-method", "x-http-method-override",
            "x-method-override", "x-original-url", "x-original-uri", "x-rewrite-url");

    private ReservedHeaders() {}

    public static boolean contains(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return NAMES.contains(lower) || lower.startsWith("x-forwarded-") || lower.startsWith("sec-");
    }
}
