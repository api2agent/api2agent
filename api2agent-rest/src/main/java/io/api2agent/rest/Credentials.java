package io.api2agent.rest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.TreeMap;

final class Credentials {
    static Arguments.Request apply(Arguments.Request request, ReviewedOperation.Prepared prepared,
                                   RestExecutor.CredentialProvider provider, Deadline deadline) throws Failure {
        var authentication = prepared.operation().authentication();
        if (authentication.noAuthentication()) {
            return request;
        }
        var binding = prepared.binding();
        var headers = new LinkedHashMap<>(request.headers());
        var query = new ArrayList<>(request.query());
        var cookies = new ArrayList<>(request.cookies());
        try {
            for (var entry : new TreeMap<>(authentication.schemes()).entrySet()) {
                String id = entry.getKey();
                var scheme = entry.getValue();
                String value = provider.resolve(new RestExecutor.CredentialRequest(prepared.operation().operationId(),
                        binding.identity(), request.server(), id, scheme, binding.references().get(id), authentication.scopes().get(id),
                        java.time.Duration.ofMillis(deadline.millis())));
                if (value == null || value.isBlank() || value.length() > 4096) {
                    throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
                }
                switch (scheme.type()) {
                    case "apiKey" -> {
                        switch (scheme.location()) {
                            case "header" -> putHeader(headers, scheme.name(), value);
                            case "query" -> query.add(scheme.name() + "=" + Arguments.encode(value));
                            case "cookie" -> cookies.add(scheme.name() + "=" + Arguments.encode(value));
                            default -> throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
                        }
                    }
                    case "basic" -> putHeader(headers, "Authorization", "Basic " + token(value, "[A-Za-z0-9+/]+=*"));
                    case "bearer", "clientCredentials" ->
                            putHeader(headers, "Authorization", "Bearer " + token(value, "[A-Za-z0-9._~+/-]+=*"));
                    default -> throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
                }
            }
            var authorized = new Arguments.Request(request.method(), request.server(), request.path(), query,
                    headers, cookies, request.body());
            if (!authorized.fitsWireLimits()) {
                throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
            }
            return authorized;
        } catch (java.net.SocketTimeoutException timeout) {
            throw new Failure(RestExecutor.Code.UPSTREAM_TIMEOUT);
        } catch (Exception failure) {
            throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
        }
    }

    private static String token(String value, String pattern) throws Failure {
        if (!value.matches(pattern)) {
            throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
        }
        return value;
    }

    private static void putHeader(java.util.Map<String, String> headers, String name, String value) throws Failure {
        if (!Arguments.headerValue(value) || headers.keySet().stream().anyMatch(name::equalsIgnoreCase)) {
            throw new Failure(RestExecutor.Code.UPSTREAM_AUTH_FAILED);
        }
        headers.put(name, value);
    }
}
