package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

@FunctionalInterface
public interface StudioDeployment {
    byte[] export(JsonNode review, JsonNode deployment) throws IOException;

    enum Problem {
        INVALID_PUBLIC_ORIGIN("Public HTTPS origin must use HTTPS and contain only the host and optional port, without a trailing slash."),
        INVALID_TRUSTED_ISSUER("Trusted issuer must be the exact HTTPS issuer URL of your identity provider, without query or fragment."),
        INVALID_RSA_PUBLIC_KEY("RSA public key must be a PEM public key of 2048 to 8192 bits, including the BEGIN PUBLIC KEY and END PUBLIC KEY lines."),
        INVALID_CALLER_SUBJECTS("Authorized caller subjects must contain the exact JWT sub values of the allowed callers. Remove duplicate or invalid entries."),
        INVALID_SERVICE_IDENTITY("Upstream service identity must contain a label of up to 256 characters without surrounding whitespace or control characters."),
        IMAGE_DIGEST_REQUIRED("Pinned runtime image must include a registry image reference and its SHA-256 manifest digest."),
        INVALID_CREDENTIAL_REFERENCE("Use file:<filename> for each reviewed credential scheme in Protected service.");

        private final String guidance;

        Problem(String guidance) {
            this.guidance = guidance;
        }

        public String guidance() {
            return guidance;
        }
    }

    final class Rejected extends IOException {
        private final Problem problem;

        public Rejected(Problem problem) {
            super(problem.guidance());
            this.problem = problem;
        }

        public Problem problem() {
            return problem;
        }
    }
}
