package io.api2agent.core;

import java.util.List;
import java.util.Map;

public record OperationModel(int modelVersion, String openApiVersion, Operation operation) {
    public record Operation(String operationId, String sourcePointer, String method, String pathTemplate,
                            PathParameter pathParameter, Response response) {}

    public record PathParameter(String name, String location, String style, boolean explode, boolean required,
                                ScalarSchema schema) {}

    public record ScalarSchema(String type) {}

    public record Response(int status, String mediaType, String description, ObjectSchema schema) {}

    public record ObjectSchema(String type, Map<String, ScalarSchema> properties, List<String> required) {
        public ObjectSchema {
            properties = Map.copyOf(properties);
            required = List.copyOf(required);
        }
    }
}
