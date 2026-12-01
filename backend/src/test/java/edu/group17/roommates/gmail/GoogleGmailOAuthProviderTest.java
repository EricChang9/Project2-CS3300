package edu.group17.roommates.gmail;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GoogleGmailOAuthProviderTest {
    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String REVOKE_URL = "https://oauth2.googleapis.com/revoke";
    private static final String CLIENT_ID = "fake.apps.googleusercontent.com";
    private static final String CLIENT_SECRET = "fake-secret+/&";
    private static final String REFRESH_TOKEN = "fake-refresh+/&=";
    private static final String SCOPE = "https://www.googleapis.com/auth/gmail.send";
    private static final URI REDIRECT = URI.create("https://roommates.example/api/gmail/callback");
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");

    private MockRestServiceServer server;
    private GmailOAuthProvider provider;

    @BeforeEach
    void setUp() {
        var client = RestClient.builder();
        server = MockRestServiceServer.bindTo(client).build();
        provider = new GoogleGmailOAuthProvider(new GmailOAuthSettings(CLIENT_ID, CLIENT_SECRET, REDIRECT),
                Clock.fixed(NOW, ZoneOffset.UTC), client.build());
    }

    @AfterEach
    void verifyRequests() {
        server.verify();
    }

    @Test
    void authorizationRequestsOnlySendScopeWithOfflineConsentAndPkce() {
        String state = "test+state&unexpected=value";
        String codeChallenge = "test-code-challenge";
        URI uri = provider.authorizationUri(state, codeChallenge);

        assertEquals("https", uri.getScheme());
        assertEquals("accounts.google.com", uri.getHost());
        assertEquals("/o/oauth2/v2/auth", uri.getPath());
        var query = Arrays.stream(uri.getRawQuery().split("&")).map(pair -> pair.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8)));
        assertEquals(Map.of(
                "client_id", CLIENT_ID,
                "redirect_uri", REDIRECT.toString(),
                "response_type", "code",
                "scope", SCOPE,
                "state", state,
                "code_challenge", codeChallenge,
                "code_challenge_method", "S256",
                "access_type", "offline",
                "prompt", "consent"), query);
    }

    @Test
    void exchangesAnAuthorizationCodeAndVerifierForTokens() {
        expectForm(TOKEN_URL, Map.of("grant_type", "authorization_code", "client_id", CLIENT_ID,
                "client_secret", CLIENT_SECRET, "code", "fake-code+/&=", "redirect_uri", REDIRECT.toString(),
                "code_verifier", "fake-verifier"))
                .andRespond(withSuccess("""
                        {"access_token":"fake-access","refresh_token":"fake-refresh","expires_in":3600,
                         "token_type":"Bearer","scope":"%s"}
                        """.formatted(SCOPE), MediaType.APPLICATION_JSON));

        var tokens = provider.exchangeCode("fake-code+/&=", "fake-verifier");

        assertEquals("fake-access", tokens.accessToken());
        assertEquals("fake-refresh", tokens.refreshToken());
        assertEquals(NOW.plusSeconds(3600), tokens.expiresAt());
    }

    @Test
    void refreshAllowsGoogleToOmitTheExistingRefreshTokenAndScope() {
        expectRefresh().andRespond(withSuccess("""
                {"access_token":"replacement-access","expires_in":1800,"token_type":"Bearer"}
                """, MediaType.APPLICATION_JSON));

        var tokens = provider.refresh(REFRESH_TOKEN);

        assertEquals("replacement-access", tokens.accessToken());
        assertNull(tokens.refreshToken());
        assertEquals(NOW.plusSeconds(1800), tokens.expiresAt());
    }

    @Test
    void rejectsAuthorizationWhenGoogleGrantsABroaderScope() {
        expectRefresh().andRespond(withSuccess("""
                {"access_token":"fake-access","expires_in":1800,"scope":"%s https://mail.google.com/"}
                """.formatted(SCOPE), MediaType.APPLICATION_JSON));

        var failure = assertThrows(GmailOAuthProviderException.class, () -> provider.refresh(REFRESH_TOKEN));
        assertTrue(failure.authorizationRejected());
        assertNull(failure.getCause());
    }

    @Test
    void identifiesAnExpiredGrantWithoutExposingTheProviderMessage() {
        expectRefresh().andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON)
                .body("""
                        {"error":"invalid_grant","error_description":"fake-refresh leaked by remote"}
                        """));

        var failure = assertThrows(GmailOAuthProviderException.class, () -> provider.refresh(REFRESH_TOKEN));
        assertTrue(failure.authorizationRejected());
        assertNull(failure.getCause());
        assertFalse(failure.toString().contains("fake-refresh"));
    }

    @Test
    void sanitizesMissingTokenFieldsAndTransportFailures() {
        expectRefresh().andRespond(withSuccess("""
                {"access_token":"fake-access","expires_in":0}
                """, MediaType.APPLICATION_JSON));
        expectRefresh().andRespond(withException(new IOException("fake-refresh included in transport detail")));

        var invalidResponse = assertThrows(GmailOAuthProviderException.class, () -> provider.refresh(REFRESH_TOKEN));
        var transportError = assertThrows(GmailOAuthProviderException.class, () -> provider.refresh(REFRESH_TOKEN));

        assertFalse(invalidResponse.authorizationRejected());
        assertFalse(transportError.authorizationRejected());
        assertNull(transportError.getCause());
        assertFalse(transportError.toString().contains("fake-refresh"));
    }

    @Test
    void revokesWithTheRefreshTokenInTheFormBodyAndAcceptsAnAlreadyRevokedToken() {
        expectForm(REVOKE_URL, Map.of("token", REFRESH_TOKEN)).andRespond(withSuccess());
        expectForm(REVOKE_URL, Map.of("token", REFRESH_TOKEN)).andRespond(withBadRequest()
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"invalid_token\"}"));

        provider.revoke(REFRESH_TOKEN);
        provider.revoke(REFRESH_TOKEN);
    }

    @Test
    void surfacesRevocationOutagesAsSanitizedProviderFailures() {
        expectForm(REVOKE_URL, Map.of("token", REFRESH_TOKEN)).andRespond(withServiceUnavailable());

        var failure = assertThrows(GmailOAuthProviderException.class, () -> provider.revoke(REFRESH_TOKEN));
        assertFalse(failure.authorizationRejected());
        assertNull(failure.getCause());
    }

    private ResponseActions expectRefresh() {
        return expectForm(TOKEN_URL, Map.of("grant_type", "refresh_token", "client_id", CLIENT_ID,
                "client_secret", CLIENT_SECRET, "refresh_token", REFRESH_TOKEN));
    }

    private ResponseActions expectForm(String endpoint, Map<String, String> data) {
        var expected = new LinkedMultiValueMap<String, String>();
        data.forEach(expected::add);
        return server.expect(requestTo(endpoint)).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().formData(expected));
    }
}
