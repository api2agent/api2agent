package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

@FunctionalInterface
public interface StudioDeployment {
    byte[] export(JsonNode review, JsonNode deployment) throws IOException;
}
