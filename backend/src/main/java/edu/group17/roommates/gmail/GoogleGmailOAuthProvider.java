package edu.group17.roommates.gmail;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

@Component
@ConditionalOnProperty(name = "app.gmail.enabled", havingValue = "true")
final class GoogleGmailOAuthProvider implements GmailOAuthProvider {
    private static final URI AUTHORIZATION = URI.create("https://accounts.google.com/o/oauth2/v2/auth");
    private static final URI TOKENS = URI.create("https://oauth2.googleapis.com/token");
    private static final URI REVOCATION = URI.create("https://oauth2.googleapis.com/revoke");
    private static final String SEND_SCOPE = "https://www.googleapis.com/auth/gmail.send";

    private final GmailOAuthSettings settings;
    private final Clock clock;
    private final RestClient client;

    @Autowired
    GoogleGmailOAuthProvider(GmailOAuthSettings settings, @Qualifier("gmailOAuthClock") Clock clock) {
        this(settings, clock, googleClient());
    }

    GoogleGmailOAuthProvider(GmailOAuthSettings settings, Clock clock, RestClient client) {
        this.settings = settings;
        this.clock = clock;
        this.client = client;
    }

    private static RestClient googleClient() {
        var requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requestFactory).build();
    }

    @Override
    public URI authorizationUri(String state, String codeChallenge) {
        return UriComponentsBuilder.fromUri(AUTHORIZATION)
                .queryParam("client_id", "{clientId}")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("response_type", "code")
                .queryParam("scope", "{scope}")
                .queryParam("state", "{state}")
                .queryParam("code_challenge", "{challenge}")
                .queryParam("code_challenge_method", "S256")
                .queryParam("access_type", "offline")
                .queryParam("prompt", "consent")
                .encode()
                .buildAndExpand(settings.clientId(), settings.redirectUri(), SEND_SCOPE, state, codeChallenge)
                .toUri();
    }

    @Override
    public GmailOAuthTokens exchangeCode(String code, String verifier) {
        return requestTokens(Map.of(
                "grant_type", "authorization_code",
                "client_id", settings.clientId(),
                "client_secret", settings.clientSecret(),
                "code", code,
                "redirect_uri", settings.redirectUri().toString(),
                "code_verifier", verifier));
    }

    @Override
    public GmailOAuthTokens refresh(String refreshToken) {
        return requestTokens(Map.of(
                "grant_type", "refresh_token",
                "client_id", settings.clientId(),
                "client_secret", settings.clientSecret(),
                "refresh_token", refreshToken));
    }

    @Override
    public void revoke(String refreshToken) {
        try {
            form(REVOCATION, Map.of("token", refreshToken)).exchange((request, response) -> {
                var status = response.getStatusCode();
                if (!status.is2xxSuccessful()) {
                    String error = status.value() == 400 ? text(response.bodyTo(JsonNode.class), "error") : null;
                    if (!"invalid_token".equals(error) && !"invalid_grant".equals(error)) {
                        throw new GmailOAuthProviderException(false);
                    }
                }
                return null;
            });
        } catch (RestClientException failure) {
            throw new GmailOAuthProviderException(false);
        }
    }

    private GmailOAuthTokens requestTokens(Map<String, String> fields) {
        try {
            return form(TOKENS, fields).exchange((request, response) -> {
                var status = response.getStatusCode();
                if (!status.is2xxSuccessful()) {
                    String error = status.is4xxClientError() ? text(response.bodyTo(JsonNode.class), "error") : null;
                    boolean rejected = "invalid_grant".equals(error) || "invalid_token".equals(error)
                            || "access_denied".equals(error) || "invalid_scope".equals(error);
                    throw new GmailOAuthProviderException(rejected);
                }
                return readTokens(response.bodyTo(JsonNode.class));
            });
        } catch (RestClientException | DateTimeException | ArithmeticException failure) {
            throw new GmailOAuthProviderException(false);
        }
    }

    private GmailOAuthTokens readTokens(JsonNode payload) {
        if (payload == null || !payload.isObject()) throw new GmailOAuthProviderException(false);
        var scope = payload.path("scope");
        if (!scope.isMissingNode() && (!scope.isString() || !SEND_SCOPE.equals(scope.stringValue().strip()))) {
            throw new GmailOAuthProviderException(true);
        }

        String accessToken = text(payload, "access_token");
        String tokenType = text(payload, "token_type");
        var lifetime = payload.path("expires_in");
        if (accessToken == null || (tokenType != null && !"Bearer".equalsIgnoreCase(tokenType))
                || !lifetime.isIntegralNumber() || !lifetime.canConvertToLong() || lifetime.longValue() <= 0) {
            throw new GmailOAuthProviderException(false);
        }
        return new GmailOAuthTokens(accessToken, text(payload, "refresh_token"),
                clock.instant().plusSeconds(lifetime.longValue()));
    }

    private static String text(JsonNode payload, String field) {
        if (payload == null) return null;
        var value = payload.path(field);
        return value.isString() && !value.stringValue().isBlank() ? value.stringValue() : null;
    }

    private RestClient.RequestBodySpec form(URI endpoint, Map<String, String> fields) {
        byte[] body = fields.entrySet().stream()
                .map(field -> URLEncoder.encode(field.getKey(), StandardCharsets.UTF_8) + "="
                        + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&")).getBytes(StandardCharsets.UTF_8);
        // Streaming keeps the form out of RestClient's debug message-converter logs.
        return client.post().uri(endpoint).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .contentLength(body.length).accept(MediaType.APPLICATION_JSON)
                .body(output -> output.write(body));
    }
}
