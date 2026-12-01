package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.OutputStream;

public interface StudioLocalLauncher {
    StudioLocalAgent start(JsonNode review) throws Exception;

    boolean canArchive();

    void archive(JsonNode review, OutputStream output) throws IOException;
}
