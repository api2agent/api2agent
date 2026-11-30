package io.api2agent.core;

import java.util.List;
import java.util.Map;
import java.util.Set;

public record OperationCatalog(int modelVersion, String openApiVersion, List<Operation> operations) {
    public OperationCatalog {
        operations = List.copyOf(operations);
    }

    public enum Status {
        SUPPORTED, REQUIRES_CONFIGURATION, UNSUPPORTED
    }

    public record Diagnostic(String code, String message) {}

    public record Operation(String operationId, String sourcePointer, String method, String pathTemplate,
                            String summary, String description, List<String> serverOptions,
                            List<Parameter> parameters, RequestBody requestBody, List<Response> responses,
                            Security security, Status status, List<Diagnostic> diagnostics) {
        public Operation {
            serverOptions = List.copyOf(serverOptions);
            parameters = List.copyOf(parameters);
            responses = List.copyOf(responses);
            diagnostics = List.copyOf(diagnostics);
        }
    }

    public record Parameter(String name, String location, String style, boolean explode, boolean required,
                            Schema schema) {}

    public record RequestBody(boolean required, String mediaType, Schema schema) {}

    public record Response(int status, String mediaType, String description, Schema schema) {}

    public record Schema(String dialect, String json) {
        public static final Set<String> STRING_FORMATS = Set.of("uri", "date", "date-time");
    }

    public record Security(boolean declared, List<Map<String, List<String>>> alternatives,
                           Map<String, SecurityScheme> schemes) {
        public Security {
            alternatives = alternatives.stream().map(Security::copyAlternative).toList();
            schemes = Map.copyOf(schemes);
        }

        private static Map<String, List<String>> copyAlternative(Map<String, List<String>> alternative) {
            var copy = new java.util.TreeMap<String, List<String>>();
            alternative.forEach((name, scopes) -> copy.put(name, List.copyOf(scopes)));
            return Map.copyOf(copy);
        }
    }

    public record SecurityScheme(String type, String location, String name, String tokenUrl) {}
}
