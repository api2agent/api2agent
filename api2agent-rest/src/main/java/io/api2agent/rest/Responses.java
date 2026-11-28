package io.api2agent.rest;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.Header;

final class Responses {
    static RestExecutor.Result handle(ClassicHttpResponse response, ReviewedOperation.Prepared prepared, int maximum)
            throws IOException {
        int status = response.getCode();
        if (status < 200 || status >= 300) {
            var code = switch (status) {
                case 401, 403 -> RestExecutor.Code.UPSTREAM_AUTH_FAILED;
                case 429 -> RestExecutor.Code.RATE_LIMIT_EXCEEDED;
                default -> RestExecutor.Code.UPSTREAM_UNAVAILABLE;
            };
            return RestExecutor.Result.failure(code, status);
        }
        var model = prepared.replies().get(status);
        var entity = response.getEntity();
        if (model == null || model.shape() == null && entity != null && entity.getContentLength() != 0) {
            return mismatch(status);
        }
        if (model.shape() == null) {
            if (status == 204 && (response.containsHeader("Transfer-Encoding")
                    || response.containsHeader("Content-Length") && !"0".equals(single(response, "Content-Length")))) {
                return mismatch(status);
            }
            return new RestExecutor.Result(null, status, null, null);
        }
        if (entity == null || !jsonMedia(single(response, "Content-Type"), model.response().mediaType())) {
            return mismatch(status);
        }
        String coding = response.containsHeader("Content-Encoding") ? single(response, "Content-Encoding") : "identity";
        if (coding == null || !coding.equalsIgnoreCase("identity") && !coding.equalsIgnoreCase("gzip")) {
            return mismatch(status);
        }
        var raw = entity.getContent();
        byte[] bytes;
        if (coding.equalsIgnoreCase("gzip")) {
            try (var input = new GZIPInputStream(new java.io.FilterInputStream(raw) {
                @Override
                public void close() {
                }
            })) {
                bytes = input.readNBytes(maximum + 1);
            }
        } else {
            bytes = raw.readNBytes(maximum + 1);
        }
        if (bytes.length > maximum) {
            return RestExecutor.Result.failure(RestExecutor.Code.RESPONSE_TOO_LARGE, status);
        }
        try {
            String document = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            var node = ReviewedOperation.JSON.readTree(document);
            if (node != null && !node.isMissingNode() && model.shape().accepts(node)) {
                return new RestExecutor.Result(null, status, model.output().project(node), null);
            }
        } catch (IOException invalid) {
            return mismatch(status);
        }
        return mismatch(status);
    }

    private static String single(ClassicHttpResponse response, String name) {
        Header[] headers = response.getHeaders(name);
        return headers.length == 1 ? headers[0].getValue() : null;
    }

    private static boolean jsonMedia(String value, String expected) {
        return value != null && expected != null
                && value.strip().toLowerCase(Locale.ROOT).matches("application/json(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?")
                && expected.equals("application/json");
    }

    private static RestExecutor.Result mismatch(int status) {
        return RestExecutor.Result.failure(RestExecutor.Code.RESPONSE_SCHEMA_MISMATCH, status);
    }
}
