package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static io.api2agent.studio.StudioJson.JSON;

final class StudioDeploymentTemplate {
    private static final String README = """
            # API2Agent deployment template

            %s

            Generate operator settings with `java -jar api2agent.jar init --review review.json --output deployment.json`.
            Review the upstream HTTPS destination and pinned peers. If the review uses the synthetic
            `https://mock.invalid` destination, import a document with the intended HTTPS server and create a new review.
            Fill each empty `peers` list in deployment.json with the reviewed numeric IP addresses.
            Example configuration `"peers": ["REPLACE_ME"]`. Replace `REPLACE_ME` before exporting.
            Complete the protected caller policy, runtime image and scoped credential file references.

            Run Live verification against the intended upstream before deploying. Use
            `java -jar api2agent.jar export --review review.json --deployment deployment.json --output package`
            to create the runnable deployment package.
            """;

    private StudioDeploymentTemplate() {}

    static byte[] archive(JsonNode review, boolean pending) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            String status = pending
                    ? "Live verification is pending. Configure the upstream destination and credentials before testing."
                    : "Studio verified this review in Mock mode using synthetic responses. Live verification remains pending.";
            write(zip, "README.md", README.formatted(status).getBytes(StandardCharsets.UTF_8));
            write(zip, "review.json", JSON.writeValueAsBytes(review));
        }
        return bytes.toByteArray();
    }

    private static void write(ZipOutputStream zip, String filename, byte[] contents) throws IOException {
        var entry = new ZipEntry(filename);
        entry.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
        zip.putNextEntry(entry);
        zip.write(contents);
        zip.closeEntry();
    }
}
