package io.api2agent.rest;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import javax.net.ssl.SSLContext;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;

public final class SpecificationSource {
    private static final int MAX_BYTES = 65_536;
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final Semaphore SLOTS = new Semaphore(4);
    private final OutboundNetwork network;
    private final Set<URI> approved;

    public static final class NonPublicSourceException extends IOException {
        NonPublicSourceException() {
            super("Enter a public HTTP or HTTPS OpenAPI URL, or upload the document.");
        }
    }

    public static final class UnreviewedPeersException extends IOException {
        private UnreviewedPeersException() {
            super("The OpenAPI URL resolved outside its reviewed HTTPS peers.");
        }
    }

    public record Document(String filename, byte[] bytes) {
        public Document {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public SpecificationSource(Set<OutboundNetwork.Route> routes, SSLContext tls) {
        network = new OutboundNetwork(routes, tls);
        approved = routes.stream().map(OutboundNetwork.Route::address).collect(Collectors.toUnmodifiableSet());
    }

    public Document read(URI source) throws IOException {
        boolean provisioned = source != null && approved.contains(source);
        if (!provisioned && !validPublicUrl(source)) {
            throw new NonPublicSourceException();
        }
        if (!SLOTS.tryAcquire()) {
            throw new IOException("OpenAPI import capacity exceeded.");
        }
        try (var deadline = new Deadline(TIMEOUT)) {
            var transfer = new FutureTask<>(() -> {
                String path = source.getRawPath().isEmpty() ? "/" : source.getRawPath();
                var request = new BasicClassicHttpRequest("GET", path
                        + (source.getRawQuery() == null ? "" : "?" + source.getRawQuery()));
                request.setHeader("Host", source.getRawAuthority());
                request.setHeader("Connection", "close");
                request.setHeader("Accept", "application/json, application/yaml, text/yaml, application/vnd.oai.openapi+json, application/vnd.oai.openapi+yaml");
                request.setHeader("Accept-Encoding", "identity");
                var socket = provisioned ? network.connect(source, source, false, deadline, 3_000)
                        : network.connectPublicSource(source, deadline);
                return DirectTransport.exchange(socket, request, deadline, response -> document(response, source.getPath()));
            });
            start(transfer);
            try {
                return transfer.get(deadline.remaining(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException failure) {
                transfer.cancel(true);
                throw new SocketTimeoutException("OpenAPI download timed out.");
            } catch (InterruptedException failure) {
                transfer.cancel(true);
                Thread.currentThread().interrupt();
                throw new IOException("OpenAPI download interrupted.");
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof OutboundNetwork.UnreviewedPeers) {
                    throw new UnreviewedPeersException();
                }
                if (failure.getCause() instanceof NonPublicSourceException denied) throw denied;
                throw new IOException("The OpenAPI URL did not return an accepted document.");
            }
        }
    }

    private static boolean validPublicUrl(URI uri) {
        if (uri == null || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getRawFragment() != null
                || uri.toASCIIString().length() > 2048) return false;
        int port = uri.getPort();
        return ("https".equalsIgnoreCase(uri.getScheme()) && (port == -1 || port == 443))
                || ("http".equalsIgnoreCase(uri.getScheme()) && (port == -1 || port == 80));
    }

    private static void start(FutureTask<Document> transfer) {
        try {
            Thread.startVirtualThread(() -> {
                try {
                    transfer.run();
                } finally {
                    SLOTS.release();
                }
            });
        } catch (RuntimeException | Error failure) {
            SLOTS.release();
            throw failure;
        }
    }

    private static Document document(ClassicHttpResponse response, String path) throws IOException {
        var entity = response.getEntity();
        var media = response.getHeaders("Content-Type");
        var coding = response.getHeaders("Content-Encoding");
        if (response.getCode() != 200 || entity == null || media.length != 1 || entity.getContentLength() > MAX_BYTES
                || coding.length > 1 || coding.length == 1 && !"identity".equalsIgnoreCase(coding[0].getValue())) {
            throw new IOException("Unsupported OpenAPI response.");
        }
        var contentType = media[0].getValue().strip().toLowerCase(Locale.ROOT)
                .replaceFirst("\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\")$", "");
        var filename = switch (contentType) {
            case "application/json", "application/vnd.oai.openapi+json" -> "openapi.json";
            case "application/yaml", "application/x-yaml", "text/yaml", "text/x-yaml",
                    "application/vnd.oai.openapi+yaml" -> "openapi.yaml";
            case "text/plain", "application/octet-stream" -> filenameFromPath(path);
            default -> throw new IOException("Unsupported OpenAPI media type.");
        };
        try (var stream = entity.getContent()) {
            var bytes = stream.readNBytes(MAX_BYTES + 1);
            if (bytes.length == 0 || bytes.length > MAX_BYTES) {
                throw new IOException("Invalid OpenAPI response size.");
            }
            return new Document(filename, bytes);
        }
    }

    private static String filenameFromPath(String path) throws IOException {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".json")) return "openapi.json";
        if (lower.endsWith(".yaml") || lower.endsWith(".yml")) return "openapi.yaml";
        throw new IOException("Download must identify an OpenAPI JSON or YAML file.");
    }
}
