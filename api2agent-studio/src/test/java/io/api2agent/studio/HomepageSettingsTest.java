package io.api2agent.studio;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomepageSettingsTest {
    private static final String HTML = """
            <meta name="api2agent-donation-link" content="">
            """;

    @Test
    void onlyEnablesADonationLinkFromAValidHttpsSetting() {
        for (String value : new String[] { null, "", "http://example.test/support", "javascript:alert(1)",
                "//example.test/support", "https://user@example.test/support", "https://example.test/support\" onclick=\"bad" }) {
            assertEquals(HTML, new HomepageSettings(value).render(HTML));
        }
    }

    @Test
    void writesAValidCheckoutLinkWithEscapedQuerySeparators() {
        var settings = new HomepageSettings("https://example.test/support?campaign=home&currency=EUR");
        var page = settings.render(HTML);
        assertTrue(page.contains("content=\"https://example.test/support?campaign=home&amp;currency=EUR\""));
    }
}
