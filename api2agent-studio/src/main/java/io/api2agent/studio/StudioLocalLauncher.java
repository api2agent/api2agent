package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.OutputStream;

public interface StudioLocalLauncher {
    enum PackageFormat {
        PORTABLE_ZIP("api2agent-local.zip", "application/zip"),
        WINDOWS_EXECUTABLE("api2agent-local.exe", "application/octet-stream");

        private final String filename;
        private final String mediaType;

        PackageFormat(String filename, String mediaType) {
            this.filename = filename;
            this.mediaType = mediaType;
        }

        public String filename() {
            return filename;
        }

        public String mediaType() {
            return mediaType;
        }
    }

    StudioLocalAgent start(JsonNode review) throws Exception;

    boolean canArchive();

    PackageFormat archive(JsonNode review, OutputStream output) throws IOException;
}
