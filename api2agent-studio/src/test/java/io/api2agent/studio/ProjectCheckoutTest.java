package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static io.api2agent.studio.ProjectCheckout.DeliveryStatus.*;
import static io.api2agent.studio.StudioJson.JSON;
import static org.junit.jupiter.api.Assertions.*;

class ProjectCheckoutTest {
    @Test
    void refundsOnlyAConfirmedOrderAndReconcilesAfterAProviderTimeout() throws Exception {
        var stripe = new StripeFixture();
        var checkout = new ProjectCheckout(false, stripe::send);
        assertEquals(PENDING, checkout.deliver("cs_test_fixture", "other", "order", () -> fail()).status());
        stripe.paid = false;
        assertEquals(PENDING, checkout.deliver("cs_test_fixture", "project", "order", () -> fail()).status());
        assertTrue(stripe.refundKeys.isEmpty());

        stripe.paid = true;
        stripe.timeoutAfterRefund = true;
        assertEquals(REFUND_PENDING, checkout.deliver("cs_test_fixture", "project", "order", ProjectCheckoutTest::broken).status());
        assertEquals(500, stripe.refund.path("amount").asInt());
        assertEquals("gbp", stripe.refund.path("currency").asText());
        assertEquals("pi_fixture", stripe.refund.path("payment_intent").asText());
        assertEquals(1, stripe.refundKeys.size());
        assertEquals(REFUND_PENDING,
                new ProjectCheckout(false, stripe::send).deliver("cs_test_fixture", "project", "order", () -> fail()).status());
        stripe.refund.put("status", "succeeded");
        assertEquals(REFUNDED, checkout.deliver("cs_test_fixture", "project", "order", () -> fail()).status());
        assertEquals(1, stripe.refundKeys.size());
    }

    @Test
    void allowsRepeatDownloadsButDoesNotRefundAnAlreadyPreparedProject() throws Exception {
        var stripe = new StripeFixture();
        var checkout = new ProjectCheckout(false, stripe::send);
        byte[] zip = {1, 2, 3};
        assertArrayEquals(zip, checkout.deliver("cs_test_fixture", "project", "order", () -> zip).archive());
        var restarted = new ProjectCheckout(false, stripe::send);
        assertEquals(RETRY_DOWNLOAD, restarted.deliver("cs_test_fixture", "project", "order", ProjectCheckoutTest::broken).status());
        assertArrayEquals(zip, restarted.deliver("cs_test_fixture", "project", "order", () -> zip).archive());
        assertTrue(stripe.refundKeys.isEmpty());
        stripe.refundedAmount = 500;
        assertEquals(REFUNDED, restarted.deliver("cs_test_fixture", "project", "order", () -> fail()).status());
    }

    private static byte[] broken() throws IOException {
        throw new IOException("ZIP could not be generated");
    }

    private static class StripeFixture {
        boolean paid = true;
        boolean timeoutAfterRefund;
        int refundedAmount;
        String fulfillment = "";
        ObjectNode refund;
        final ArrayList<String> refundKeys = new ArrayList<>();

        ObjectNode send(String path, Map<String, String> form, String key) throws IOException {
            return switch (path) {
                case "/checkout/sessions/cs_test_fixture?expand[]=payment_intent.latest_charge" -> session();
                case "/payment_intents/pi_fixture" -> {
                    fulfillment = form.get("metadata[api2agent_fulfillment]");
                    yield JSON.createObjectNode().put("id", "pi_fixture");
                }
                case "/refunds?payment_intent=pi_fixture&limit=1" -> {
                    var result = JSON.createObjectNode();
                    var data = result.putArray("data");
                    if (refund != null) data.add(refund);
                    yield result;
                }
                case "/refunds" -> {
                    assertEquals("refund-pi_fixture", key);
                    refundKeys.add(key);
                    refund = JSON.createObjectNode().put("id", "re_fixture").put("status", "pending")
                            .put("amount", Integer.parseInt(form.get("amount"))).put("currency", "gbp")
                            .put("payment_intent", form.get("payment_intent"));
                    if (timeoutAfterRefund) throw new IOException("Timed out after the refund was accepted");
                    yield refund;
                }
                default -> fail("Unknown Stripe path");
            };
        }

        ObjectNode session() {
            var session = JSON.createObjectNode().put("id", "cs_test_fixture").put("mode", "payment").put("status", "complete")
                    .put("livemode", false).put("currency", "gbp").put("amount_total", 500)
                    .put("payment_status", paid ? "paid" : "unpaid");
            session.putObject("metadata").put("project", "project").put("order", "order");
            var intent = session.putObject("payment_intent").put("id", "pi_fixture").put("status", "succeeded");
            intent.putObject("latest_charge").put("amount_refunded", refundedAmount);
            intent.putObject("metadata").put("api2agent_fulfillment", fulfillment);
            return session;
        }
    }
}
