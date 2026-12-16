package io.api2agent.studio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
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
        var initial = checkout.deliver("cs_test_fixture", "project", "order", () -> zip);
        assertArrayEquals(zip, initial.archive());
        assertEquals(2, initial.downloadsRemaining());
        var restarted = new ProjectCheckout(false, stripe::send);
        assertEquals(RETRY_DOWNLOAD, restarted.deliver("cs_test_fixture", "project", "order", ProjectCheckoutTest::broken).status());
        var repeat = restarted.deliver("cs_test_fixture", "project", "order", () -> zip);
        assertArrayEquals(zip, repeat.archive());
        assertEquals(1, repeat.downloadsRemaining());
        assertTrue(stripe.refundKeys.isEmpty());
        stripe.refundedAmount = 500;
        assertEquals(REFUNDED, restarted.deliver("cs_test_fixture", "project", "order", () -> fail()).status());
    }

    @Test
    void reservesEachDownloadOnceAcrossInstances() throws Exception {
        var stripe = new StripeFixture();
        stripe.timeoutAfterRecording = true;
        var first = new ProjectCheckout(false, stripe::send);
        var second = new ProjectCheckout(false, stripe::send);
        byte[] zip = {1, 2, 3};

        assertThrows(IOException.class, () -> first.deliver("cs_test_fixture", "project", "order", () -> {
            assertEquals(2, second.deliver("cs_test_fixture", "project", "order", () -> zip).downloadsRemaining());
            return zip;
        }));
        assertEquals(1, first.deliver("cs_test_fixture", "project", "order", () -> zip).downloadsRemaining());
        assertEquals(0, second.deliver("cs_test_fixture", "project", "order", () -> zip).downloadsRemaining());
        assertEquals(DOWNLOAD_LIMIT_REACHED,
                new ProjectCheckout(false, stripe::send).deliver("cs_test_fixture", "project", "order", () -> fail()).status());
    }

    @Test
    void countsAPreviouslyPreparedLegacyArchiveAsTheFirstDownload() throws Exception {
        var stripe = new StripeFixture();
        stripe.metadata.put("api2agent_fulfillment", "prepared");
        var checkout = new ProjectCheckout(false, stripe::send);
        byte[] zip = {1, 2, 3};

        assertEquals(1, checkout.deliver("cs_test_fixture", "project", "order", () -> zip).downloadsRemaining());
        assertEquals(0, checkout.deliver("cs_test_fixture", "project", "order", () -> zip).downloadsRemaining());
        assertEquals(DOWNLOAD_LIMIT_REACHED, checkout.deliver("cs_test_fixture", "project", "order", () -> fail()).status());
    }

    private static byte[] broken() throws IOException {
        throw new IOException("ZIP could not be generated");
    }

    private static class StripeFixture {
        boolean paid = true;
        boolean timeoutAfterRefund;
        boolean timeoutAfterRecording;
        int refundedAmount;
        ObjectNode refund;
        final Map<String, String> metadata = new HashMap<>();
        final Map<String, Map<String, String>> writes = new HashMap<>();
        final ArrayList<String> refundKeys = new ArrayList<>();

        ObjectNode send(String path, Map<String, String> form, String key) throws IOException {
            return switch (path) {
                case "/checkout/sessions/cs_test_fixture?expand[]=payment_intent.latest_charge" -> session();
                case "/payment_intents/pi_fixture" -> {
                    var previous = writes.putIfAbsent(key, Map.copyOf(form));
                    if (previous != null && !previous.equals(form)) throw new IOException("Slot already recorded for another attempt");
                    form.forEach((name, value) -> metadata.put(name.substring(9, name.length() - 1), value));
                    if (timeoutAfterRecording) {
                        timeoutAfterRecording = false;
                        throw new IOException("Timed out after recording download");
                    }
                    var intent = JSON.createObjectNode().put("id", "pi_fixture");
                    intent.set("metadata", JSON.valueToTree(metadata));
                    yield intent;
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
            intent.set("metadata", JSON.valueToTree(metadata));
            return session;
        }
    }
}
