package io.api2agent.studio;

import java.net.URI;

record HomepageSettings(String donationLink) {
    private static final String DONATION_LINK = "<meta name=\"api2agent-donation-link\" content=\"\">";
    private static final String SANDBOX_DONATION = "https://buy.stripe.com/test_7sYfZa85BfSPeofbHX2go00";

    static HomepageSettings fromEnvironment() {
        var configured = new HomepageSettings(System.getenv("API2AGENT_DONATION_URL"));
        return configured.donationLink().isEmpty() ? new HomepageSettings(SANDBOX_DONATION) : configured;
    }

    HomepageSettings {
        donationLink = validatedLink(donationLink);
    }

    String render(String html) {
        if (donationLink.isEmpty()) return html;
        String value = donationLink.replace("&", "&amp;");
        return html.replace(DONATION_LINK, "<meta name=\"api2agent-donation-link\" content=\"" + value + "\">");
    }

    private static String validatedLink(String value) {
        if (value == null || value.length() > 2048) return "";
        try {
            var uri = URI.create(value.strip());
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getPort() == 0 || uri.getPort() > 65_535) return "";
            return uri.toASCIIString();
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }
}
