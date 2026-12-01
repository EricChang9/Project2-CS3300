package edu.group17.roommates.gmail;

import edu.group17.roommates.email.EmailMessage;
import edu.group17.roommates.email.EmailProvider;
import edu.group17.roommates.email.EmailSendResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import static edu.group17.roommates.email.EmailSendResult.AUTHORIZATION_REQUIRED;
import static edu.group17.roommates.email.EmailSendResult.DELIVERY_UNCONFIRMED;
import static edu.group17.roommates.email.EmailSendResult.REJECTED;
import static edu.group17.roommates.email.EmailSendResult.SENT;
import static edu.group17.roommates.email.EmailSendResult.THROTTLED;
import static edu.group17.roommates.email.EmailSendResult.UNAVAILABLE;

@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "gmail")
final class GmailEmailProvider implements EmailProvider {
    private static final URI SEND = URI.create("https://gmail.googleapis.com/gmail/v1/users/me/messages/send");
    private static final Pattern BEARER_TOKEN = Pattern.compile("[A-Za-z0-9._~+/-]+=*");
    private static final Set<String> THROTTLING_REASONS = Set.of(
            "rateLimitExceeded", "userRateLimitExceeded", "dailyLimitExceeded");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GmailOAuthService tokens;
    private final RestClient client;

    @Autowired
    GmailEmailProvider(GmailOAuthService tokens) {
        this(tokens, googleClient());
    }

    GmailEmailProvider(GmailOAuthService tokens, RestClient client) {
        this.tokens = tokens;
        this.client = client;
    }

    private static RestClient googleClient() {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build());
        requests.setReadTimeout(Duration.ofSeconds(10));
        return RestClient.builder().requestFactory(requests).build();
    }

    @Override
    public EmailSendResult send(EmailMessage message) {
        byte[] body;
        try {
            body = JSON.writeValueAsBytes(Map.of("raw", GmailMimeEncoder.encode(message)));
        } catch (IllegalArgumentException failure) {
            return REJECTED;
        }

        try {
            String accessToken = tokens.accessToken(message.senderUid());
            var initial = sendOnce(accessToken, body);
            if (initial.isPresent()) return initial.get();

            // An explicit 401 confirms Gmail refused the send, so this retry cannot duplicate it.
            String refreshed = tokens.refreshAccessToken(message.senderUid(), accessToken);
            return sendOnce(refreshed, body).orElse(AUTHORIZATION_REQUIRED);
        } catch (GmailAuthorizationRequiredException failure) {
            return AUTHORIZATION_REQUIRED;
        } catch (GmailOAuthProviderException failure) {
            return failure.authorizationRejected() ? AUTHORIZATION_REQUIRED : UNAVAILABLE;
        } catch (ResponseStatusException failure) {
            return failure.getStatusCode().value() == 401 ? AUTHORIZATION_REQUIRED : UNAVAILABLE;
        }
    }

    /** An empty result means Gmail explicitly rejected the bearer token with HTTP 401. */
    private Optional<EmailSendResult> sendOnce(String accessToken, byte[] body) {
        if (accessToken == null || !BEARER_TOKEN.matcher(accessToken).matches()) {
            return Optional.of(AUTHORIZATION_REQUIRED);
        }
        try {
            // Stream the MIME payload so RestClient's message-converter debug logs cannot print it.
            return client.post().uri(SEND).headers(headers -> headers.setBearerAuth(accessToken))
                    .contentType(MediaType.APPLICATION_JSON).contentLength(body.length).accept(MediaType.APPLICATION_JSON)
                    .body(output -> output.write(body)).exchange((request, response) -> {
                        var status = response.getStatusCode();
                        if (status.is2xxSuccessful()) return Optional.of(SENT);
                        return switch (status.value()) {
                            case 401 -> Optional.empty();
                            case 403 -> Optional.of(forbiddenResult(response));
                            case 429 -> Optional.of(THROTTLED);
                            default -> Optional.of(status.is4xxClientError() ? REJECTED : DELIVERY_UNCONFIRMED);
                        };
                    });
        } catch (RestClientException failure) {
            return Optional.of(DELIVERY_UNCONFIRMED);
        }
    }

    private static EmailSendResult forbiddenResult(
            RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            JsonNode error = response.bodyTo(JsonNode.class);
            if (error != null) {
                for (JsonNode detail : error.path("error").path("errors")) {
                    if (THROTTLING_REASONS.contains(detail.path("reason").stringValue(""))) return THROTTLED;
                }
            }
        } catch (RestClientException failure) {
            // A 403 still confirms rejection if Gmail's structured detail cannot be read.
        }
        return AUTHORIZATION_REQUIRED;
    }
}
