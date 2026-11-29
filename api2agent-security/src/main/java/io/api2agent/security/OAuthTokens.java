package io.api2agent.security;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.client.endpoint.DefaultOAuth2TokenRequestHeadersConverter;
import org.springframework.security.oauth2.client.endpoint.DefaultOAuth2TokenRequestParametersConverter;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.DefaultMapOAuth2AccessTokenResponseConverter;

final class OAuthTokens {
    private static final int MAX_RESPONSE_BYTES = 65_536;
    private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(16).maxStringLength(8_192).build())
            .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final DefaultOAuth2TokenRequestHeadersConverter<OAuth2ClientCredentialsGrantRequest> HEADERS =
            new DefaultOAuth2TokenRequestHeadersConverter<>();
    private static final DefaultOAuth2TokenRequestParametersConverter<OAuth2ClientCredentialsGrantRequest> PARAMETERS =
            new DefaultOAuth2TokenRequestParametersConverter<>();
    private static final DefaultMapOAuth2AccessTokenResponseConverter RESPONSE =
            new DefaultMapOAuth2AccessTokenResponseConverter();

    static OAuth2AccessToken acquire(ScopedCredentials.OAuthClient client, Set<String> scopes, String secret,
            ScopedCredentials.Exchange exchange, Duration timeout) throws IOException {
        var registration = ClientRegistration.withRegistrationId("outbound")
                .clientId(client.clientId()).clientSecret(secret)
                .issuerUri(client.issuer().toASCIIString()).tokenUri(client.endpoint().toASCIIString())
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .scope(new TreeSet<>(scopes)).build();
        var request = new OAuth2ClientCredentialsGrantRequest(registration);
        String authorization = HEADERS.convert(request).getFirst(HttpHeaders.AUTHORIZATION);
        byte[] form = PARAMETERS.convert(request).entrySet().stream()
                .flatMap(parameter -> parameter.getValue().stream()
                        .map(value -> encode(parameter.getKey()) + "=" + encode(value)))
                .collect(Collectors.joining("&")).getBytes(StandardCharsets.UTF_8);
        byte[] response = exchange.postForm(client.endpoint(), Map.of(HttpHeaders.AUTHORIZATION, authorization),
                form, timeout);
        if (response == null || response.length == 0 || response.length > MAX_RESPONSE_BYTES) {
            throw ScopedCredentials.unavailable();
        }
        try {
            String body = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(response)).toString();
            return read(JSON.readTree(body), scopes);
        } finally {
            Arrays.fill(response, (byte) 0);
        }
    }

    private static OAuth2AccessToken read(JsonNode body, Set<String> requestedScopes) throws IOException {
        if (body == null || !body.isObject() || body.has("error")) {
            throw ScopedCredentials.unavailable();
        }
        String value = body.path("access_token").textValue();
        String type = body.path("token_type").textValue();
        JsonNode expiry = body.path("expires_in");
        if (!ScopedCredentials.bearer(value) || !"Bearer".equalsIgnoreCase(type) || !expiry.isIntegralNumber()
                || !expiry.canConvertToInt() || expiry.intValue() <= 0) {
            throw ScopedCredentials.unavailable();
        }
        String scope = body.has("scope") ? body.get("scope").textValue()
                : String.join(" ", new TreeSet<>(requestedScopes));
        if (scope == null || !sameScopes(scope, requestedScopes)) {
            throw ScopedCredentials.unavailable();
        }
        Map<String, Object> validated = new HashMap<>();
        validated.put("access_token", value);
        validated.put("token_type", type);
        validated.put("expires_in", expiry.intValue());
        validated.put("scope", scope);
        return RESPONSE.convert(validated).getAccessToken();
    }

    private static boolean sameScopes(String responseScope, Set<String> approved) {
        String[] scopes = responseScope.split(" ", -1);
        return scopes.length == approved.size() && approved.equals(new HashSet<>(Arrays.asList(scopes)));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
