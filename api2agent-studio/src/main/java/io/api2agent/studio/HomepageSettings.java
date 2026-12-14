package io.api2agent.studio;

import java.net.URI;

record HomepageSettings(boolean publicRepository, String donationLink) {
    private static final String REPOSITORY_VISIBILITY = "<meta name=\"api2agent-repository-visibility\" content=\"private\">";
    private static final String DONATION_LINK = "<meta name=\"api2agent-donation-link\" content=\"\">";

    static HomepageSettings fromEnvironment() {
        return new HomepageSettings("true".equals(System.getenv("API2AGENT_GITHUB_PUBLIC")),
                System.getenv("API2AGENT_DONATION_URL"));
    }

    HomepageSettings {
        donationLink = validatedLink(donationLink);
    }

    String render(String html) {
        if (publicRepository) {
            html = html.replace(REPOSITORY_VISIBILITY, REPOSITORY_VISIBILITY.replace("private", "public"));
        }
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
