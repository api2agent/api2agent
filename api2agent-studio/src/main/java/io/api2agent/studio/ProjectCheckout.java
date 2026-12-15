package io.api2agent.studio;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

final class ProjectCheckout {
    private static final int PRICE_PENCE = 500;
    private static final URI SESSIONS = URI.create("https://api.stripe.com/v1/checkout/sessions");

    record Receipt(String sessionId, URI url) {}
    enum Payment { PAID, PENDING, EXPIRED }

    @FunctionalInterface
    interface StripeApi {
        JsonNode send(String sessionId, Map<String, String> form, String idempotencyKey) throws IOException;
    }

    private final boolean live;
    private final StripeApi stripe;

    ProjectCheckout(boolean live, StripeApi stripe) {
        this.live = live;
        this.stripe = stripe;
    }

    static ProjectCheckout fromEnvironment() {
        var key = System.getenv("API2AGENT_STRIPE_SECRET_KEY");
        if (key == null || !key.matches("(?:sk|rk)_(?:test|live)_[A-Za-z0-9]+")) return null;
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build();
        return new ProjectCheckout(key.contains("_live_"), (id, form, idempotencyKey) ->
                request(client, key, id, form, idempotencyKey));
    }

    Receipt start(String project, String order, String returnUrl) throws IOException {
        var form = new TreeMap<String, String>();
        form.put("mode", "payment");
        form.put("adaptive_pricing[enabled]", "false");
        form.put("payment_method_types[0]", "card");
        form.put("line_items[0][quantity]", "1");
        form.put("line_items[0][price_data][currency]", "gbp");
        form.put("line_items[0][price_data][unit_amount]", Integer.toString(PRICE_PENCE));
        form.put("line_items[0][price_data][product_data][name]", "Api2Agent Studio Pro project export");
        form.put("metadata[project]", project);
        form.put("metadata[order]", order);
        form.put("success_url", returnUrl + "#payment-complete");
        form.put("cancel_url", returnUrl + "#payment-cancelled");
        var session = stripe.send(null, form, order);
        String id = session.path("id").asText();
        var url = URI.create(session.path("url").asText());
        if (!validId(id) || !"https".equals(url.getScheme()) || !"checkout.stripe.com".equals(url.getHost())
                || url.getRawUserInfo() != null || url.getPort() != -1) {
            throw new IOException("Unexpected response from Stripe.");
        }
        return new Receipt(id, url);
    }

    Payment payment(String id, String project, String order) throws IOException {
        if (!validId(id)) return Payment.PENDING;
        var session = stripe.send(id, Map.of(), null);
        boolean matches = id.equals(session.path("id").asText())
                && session.path("livemode").isBoolean() && live == session.path("livemode").asBoolean()
                && "payment".equals(session.path("mode").asText())
                && session.path("amount_total").asInt(-1) == PRICE_PENCE
                && "gbp".equals(session.path("currency").asText())
                && project.equals(session.at("/metadata/project").asText())
                && order.equals(session.at("/metadata/order").asText());
        if (!matches) return Payment.PENDING;
        if ("expired".equals(session.path("status").asText())) return Payment.EXPIRED;
        return "complete".equals(session.path("status").asText()) && "paid".equals(session.path("payment_status").asText())
                ? Payment.PAID : Payment.PENDING;
    }

    private boolean validId(String id) {
        return id.matches("cs_" + (live ? "live" : "test") + "_[A-Za-z0-9]{1,240}");
    }

    private static JsonNode request(HttpClient client, String key, String id, Map<String, String> form,
                                    String idempotencyKey) throws IOException {
        var builder = HttpRequest.newBuilder(id == null ? SESSIONS : URI.create(SESSIONS + "/" + id))
                .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + key)
                .header("Accept", "application/json");
        if (id == null) {
            var body = form.entrySet().stream().map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
                    .collect(Collectors.joining("&"));
            builder.header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Idempotency-Key", idempotencyKey).POST(HttpRequest.BodyPublishers.ofString(body));
        }
        try {
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode() != 200) throw new IOException("Stripe could not verify the checkout.");
                var bytes = stream.readNBytes(131_073);
                if (bytes.length > 131_072) throw new IOException("Stripe response exceeds the limit.");
                return StudioJson.request(bytes);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Stripe request interrupted.", interrupted);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
