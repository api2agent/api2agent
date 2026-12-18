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
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

final class ProjectCheckout {
    private static final int PRICE_PENCE = 500;
    private static final int DOWNLOAD_LIMIT = 3;
    private static final String API = "https://api.stripe.com/v1";
    private static final String API_VERSION = "2026-11-18.endive";
    private static final String SESSIONS = "/checkout/sessions";
    private static final String FULFILLMENT = "api2agent_fulfillment";
    private static final String DOWNLOAD_SLOT = "api2agent_download_";
    private static final String PREPARED = "prepared";
    private static final String REFUND_REQUIRED = "refund_required";
    private static final System.Logger LOG = System.getLogger(ProjectCheckout.class.getName());

    record Receipt(String sessionId, URI url) {}
    enum DeliveryStatus { READY, PENDING, EXPIRED, REFUNDED, REFUND_PENDING, REFUND_RETRY, REFUND_FAILED, RETRY_DOWNLOAD, DOWNLOAD_LIMIT_REACHED }
    record Delivery(DeliveryStatus status, byte[] archive, int downloadsRemaining) {
        Delivery(DeliveryStatus status) {
            this(status, null, 0);
        }
    }

    @FunctionalInterface
    interface Archive {
        byte[] prepare() throws IOException;
    }

    @FunctionalInterface
    interface StripeApi {
        JsonNode send(String path, Map<String, String> form, String idempotencyKey) throws IOException;
    }

    private final boolean live;
    private final StripeApi stripe;
    private final Object[] orderLocks = IntStream.range(0, 32).mapToObj(index -> new Object()).toArray();

    ProjectCheckout(boolean live, StripeApi stripe) {
        this.live = live;
        this.stripe = stripe;
    }

    static ProjectCheckout fromEnvironment() {
        var key = System.getenv("API2AGENT_STRIPE_SECRET_KEY");
        if (key == null || !key.matches("(?:sk|rk)_(?:test|live)_[A-Za-z0-9]+")) return null;
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).followRedirects(HttpClient.Redirect.NEVER).build();
        return new ProjectCheckout(key.contains("_live_"), (path, form, idempotencyKey) ->
                request(client, key, path, form, idempotencyKey));
    }

    boolean live() {
        return live;
    }

    Receipt start(String project, String order, String returnUrl) throws IOException {
        var form = new TreeMap<String, String>();
        form.put("mode", "payment");
        form.put("adaptive_pricing[enabled]", "false");
        form.put("allowed_payment_method_types[0]", "card");
        form.put("line_items[0][quantity]", "1");
        form.put("line_items[0][price_data][currency]", "gbp");
        form.put("line_items[0][price_data][unit_amount]", Integer.toString(PRICE_PENCE));
        form.put("line_items[0][price_data][product_data][name]", "Api2Agent Studio Pro project export");
        form.put("metadata[project]", project);
        form.put("metadata[order]", order);
        form.put("success_url", returnUrl + "?session_id={CHECKOUT_SESSION_ID}#payment-complete");
        form.put("cancel_url", returnUrl + "#payment-cancelled");
        var session = stripe.send(SESSIONS, form, order);
        String id = session.path("id").asText();
        var url = URI.create(session.path("url").asText());
        if (!validId(id) || !"https".equals(url.getScheme()) || !"checkout.stripe.com".equals(url.getHost())
                || url.getRawUserInfo() != null || url.getPort() != -1) {
            throw new IOException("Unexpected response from Stripe.");
        }
        return new Receipt(id, url);
    }

    Delivery deliver(String id, String project, String order, Archive archive) throws IOException {
        if (!validId(id)) return new Delivery(DeliveryStatus.PENDING);
        synchronized (orderLocks[Math.floorMod(id.hashCode(), orderLocks.length)]) {
            return deliverLocked(id, project, order, archive);
        }
    }

    private Delivery deliverLocked(String id, String project, String order, Archive archive) throws IOException {
        var session = stripe.send(SESSIONS + "/" + id + "?expand[]=payment_intent.latest_charge", Map.of(), null);
        boolean matches = id.equals(session.path("id").asText())
                && session.path("livemode").isBoolean() && live == session.path("livemode").asBoolean()
                && "payment".equals(session.path("mode").asText())
                && session.path("amount_total").asInt(-1) == PRICE_PENCE
                && "gbp".equals(session.path("currency").asText())
                && project.equals(session.at("/metadata/project").asText())
                && order.equals(session.at("/metadata/order").asText());
        if (!matches) return new Delivery(DeliveryStatus.PENDING);
        if ("expired".equals(session.path("status").asText())) return new Delivery(DeliveryStatus.EXPIRED);
        if (!"complete".equals(session.path("status").asText()) || !"paid".equals(session.path("payment_status").asText())) {
            return new Delivery(DeliveryStatus.PENDING);
        }
        var intent = session.path("payment_intent");
        String payment = intent.path("id").asText();
        int refunded = intent.at("/latest_charge/amount_refunded").asInt(-1);
        if (!payment.matches("pi_[A-Za-z0-9]{1,250}") || !"succeeded".equals(intent.path("status").asText()) || refunded < 0) {
            throw new IOException("Stripe did not return a confirmed payment.");
        }
        var metadata = intent.path("metadata");
        String fulfillment = metadata.path(FULFILLMENT).asText();
        if (REFUND_REQUIRED.equals(fulfillment)) return refund(payment, refunded);
        if (refunded > 0) return new Delivery(DeliveryStatus.REFUNDED);

        int used = usedDownloads(metadata, fulfillment);
        if (used >= DOWNLOAD_LIMIT) return new Delivery(DeliveryStatus.DOWNLOAD_LIMIT_REACHED);
        byte[] bytes;
        try {
            bytes = archive.prepare();
        } catch (IOException | RuntimeException failure) {
            if (used > 0) return new Delivery(DeliveryStatus.RETRY_DOWNLOAD);
            try {
                recordSlot(payment, 1, Map.of(FULFILLMENT, REFUND_REQUIRED));
            } catch (IOException unavailable) {
                LOG.log(System.Logger.Level.WARNING, "Could not record the project archive failure for Stripe payment {0}.", payment);
                return new Delivery(DeliveryStatus.REFUND_RETRY);
            }
            return refund(payment, refunded);
        }
        int slot = used + 1;
        recordSlot(payment, slot, Map.of(FULFILLMENT, PREPARED, DOWNLOAD_SLOT + slot, UUID.randomUUID().toString()));
        return new Delivery(DeliveryStatus.READY, bytes, DOWNLOAD_LIMIT - slot);
    }

    private static int usedDownloads(JsonNode metadata, String fulfillment) {
        for (int slot = DOWNLOAD_LIMIT; slot > 0; slot--) {
            if (metadata.hasNonNull(DOWNLOAD_SLOT + slot)) return slot;
        }
        return PREPARED.equals(fulfillment) ? 1 : 0;
    }

    private void recordSlot(String payment, int slot, Map<String, String> markers) throws IOException {
        var form = new TreeMap<String, String>();
        markers.forEach((name, value) -> form.put("metadata[" + name + "]", value));
        String key = "project-download-" + slot + "-" + StudioWorkspace.digest(payment.getBytes(StandardCharsets.US_ASCII));
        var path = "/payment_intents/" + payment;
        JsonNode result;
        try {
            result = stripe.send(path, form, key);
        } catch (IOException failure) {
            if (Thread.currentThread().isInterrupted()) throw failure;
            result = stripe.send(path, form, key);
        }
        var metadata = result.path("metadata");
        if (!payment.equals(result.path("id").asText())
                || markers.entrySet().stream().anyMatch(entry -> !entry.getValue().equals(metadata.path(entry.getKey()).asText()))) {
            throw new IOException("Unexpected Stripe payment update.");
        }
    }

    private Delivery refund(String payment, int refunded) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                var data = stripe.send("/refunds?payment_intent=" + payment + "&limit=1", Map.of(), null).path("data");
                if (!data.isArray()) throw new IOException("Unexpected Stripe refund list.");
                if (!data.isEmpty()) return refundStatus(payment, data.get(0));
                if (refunded > 0) return new Delivery(DeliveryStatus.REFUNDED);
                return refundStatus(payment, stripe.send("/refunds", Map.of("payment_intent", payment,
                        "amount", Integer.toString(PRICE_PENCE)), "refund-" + payment));
            } catch (IOException unavailable) {
                if (Thread.currentThread().isInterrupted()) break;
            }
        }
        LOG.log(System.Logger.Level.WARNING, "Could not confirm a refund for Stripe payment {0}. Reconcile the payment in Stripe.", payment);
        return new Delivery(DeliveryStatus.REFUND_RETRY);
    }

    private static Delivery refundStatus(String payment, JsonNode refund) {
        if (!payment.equals(refund.path("payment_intent").asText())
                || refund.path("amount").asInt(-1) != PRICE_PENCE || !"gbp".equals(refund.path("currency").asText())) {
            return new Delivery(DeliveryStatus.REFUND_FAILED);
        }
        return switch (refund.path("status").asText()) {
            case "succeeded" -> new Delivery(DeliveryStatus.REFUNDED);
            case "pending", "requires_action" -> new Delivery(DeliveryStatus.REFUND_PENDING);
            default -> {
                LOG.log(System.Logger.Level.WARNING, "Stripe did not complete the refund for payment {0}. Reconcile the payment in Stripe.", payment);
                yield new Delivery(DeliveryStatus.REFUND_FAILED);
            }
        };
    }

    private boolean validId(String id) {
        return id.matches("cs_" + (live ? "live" : "test") + "_[A-Za-z0-9]{1,240}");
    }

    private static JsonNode request(HttpClient client, String key, String path, Map<String, String> form,
                                    String idempotencyKey) throws IOException {
        var builder = HttpRequest.newBuilder(URI.create(API + path.replace("[", "%5B").replace("]", "%5D")))
                .timeout(Duration.ofSeconds(4)).header("Authorization", "Bearer " + key)
                .header("Stripe-Version", API_VERSION)
                .header("Accept", "application/json");
        if (idempotencyKey != null) {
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
