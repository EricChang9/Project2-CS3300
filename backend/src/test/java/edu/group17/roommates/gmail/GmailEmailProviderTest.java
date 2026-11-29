package edu.group17.roommates.gmail;

import com.jayway.jsonpath.JsonPath;
import edu.group17.roommates.email.EmailMessage;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.ContentType;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Properties;

import static edu.group17.roommates.email.EmailSendResult.AUTHORIZATION_REQUIRED;
import static edu.group17.roommates.email.EmailSendResult.DELIVERY_UNCONFIRMED;
import static edu.group17.roommates.email.EmailSendResult.REJECTED;
import static edu.group17.roommates.email.EmailSendResult.SENT;
import static edu.group17.roommates.email.EmailSendResult.THROTTLED;
import static edu.group17.roommates.email.EmailSendResult.UNAVAILABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withForbiddenRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServiceUnavailable;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withTooManyRequests;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withUnauthorizedRequest;

class GmailEmailProviderTest {
    private static final String SEND_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send";
    private static final String UID = "sender";
    private static final String ACCESS_TOKEN = "fake-access-token";
    private static final String REFRESHED_ACCESS_TOKEN = "fake-refreshed-access-token";
    private static final EmailMessage EMAIL = new EmailMessage(UID, "sender@example.test", "roommate@example.test",
            "Rappel de loyer — 房租 🏠", "Bonjour Zoë,\nIl reste 12,50 € à régler. 谢谢！");
    private static final String GMAIL_SUCCESS = "{\"id\":\"mock-message-id\"}";

    private GmailOAuthService tokens;
    private MockRestServiceServer server;
    private GmailEmailProvider provider;

    @BeforeEach
    void setUp() {
        tokens = mock(GmailOAuthService.class);
        when(tokens.accessToken(UID)).thenReturn(ACCESS_TOKEN);
        var client = RestClient.builder();
        server = MockRestServiceServer.bindTo(client).build();
        provider = new GmailEmailProvider(tokens, client.build());
    }

    @AfterEach
    void verifyRequests() {
        server.verify();
    }

    @Test
    void sendsTheAuthorizedUsersMessageAndRoundTripsItsUtf8Mime() throws Exception {
        var encoded = new ArrayList<String>();
        expectSend(ACCESS_TOKEN).andExpect(request -> {
            var outbound = assertInstanceOf(MockClientHttpRequest.class, request);
            encoded.add(JsonPath.read(outbound.getBodyAsString(StandardCharsets.UTF_8), "$.raw"));
        }).andRespond(withSuccess(GMAIL_SUCCESS, MediaType.APPLICATION_JSON));

        assertEquals(SENT, provider.send(EMAIL));
        verify(tokens).accessToken(UID);
        assertNoRefresh();

        assertEquals(1, encoded.size());
        assertTrue(encoded.getFirst().matches("[A-Za-z0-9_-]+={0,2}"));
        byte[] mime = Base64.getUrlDecoder().decode(encoded.getFirst());
        var parsed = new MimeMessage(Session.getInstance(new Properties()), new ByteArrayInputStream(mime));
        assertEquals("sender@example.test", ((InternetAddress) parsed.getFrom()[0]).getAddress());
        var recipients = parsed.getRecipients(Message.RecipientType.TO);
        assertEquals(1, recipients.length);
        assertEquals("roommate@example.test", ((InternetAddress) recipients[0]).getAddress());
        assertEquals("Rappel de loyer — 房租 🏠", parsed.getSubject());
        var contentType = new ContentType(parsed.getContentType());
        assertTrue(contentType.match("text/plain"));
        assertEquals(StandardCharsets.UTF_8, Charset.forName(contentType.getParameter("charset")));
        String body = assertInstanceOf(String.class, parsed.getContent());
        assertEquals("Bonjour Zoë,\nIl reste 12,50 € à régler. 谢谢！", body.replace("\r\n", "\n"));
    }

    @Test
    void retriesOnceWithANewAccessTokenAfterAnUnauthorizedReply() {
        when(tokens.refreshAccessToken(UID, ACCESS_TOKEN)).thenReturn(REFRESHED_ACCESS_TOKEN);
        expectSend(ACCESS_TOKEN).andRespond(withUnauthorizedRequest());
        expectSend(REFRESHED_ACCESS_TOKEN).andRespond(withSuccess(GMAIL_SUCCESS, MediaType.APPLICATION_JSON));

        assertEquals(SENT, provider.send(EMAIL));
        verify(tokens).refreshAccessToken(UID, ACCESS_TOKEN);
    }

    @Test
    void requiresAuthorizationWithoutSendingAgainWhenTheRefreshedTokenIsRejected() {
        when(tokens.refreshAccessToken(UID, ACCESS_TOKEN)).thenReturn(REFRESHED_ACCESS_TOKEN);
        expectSend(ACCESS_TOKEN).andRespond(withUnauthorizedRequest());
        expectSend(REFRESHED_ACCESS_TOKEN).andRespond(withUnauthorizedRequest());

        assertEquals(AUTHORIZATION_REQUIRED, provider.send(EMAIL));
        verify(tokens).refreshAccessToken(UID, ACCESS_TOKEN);
        verify(tokens, never()).refreshAccessToken(UID, REFRESHED_ACCESS_TOKEN);
    }

    @Test
    void requiresAuthorizationWithoutSendingWhenTheUserHasNoGmailGrant() {
        when(tokens.accessToken(UID)).thenThrow(new GmailAuthorizationRequiredException());

        assertEquals(AUTHORIZATION_REQUIRED, provider.send(EMAIL));
        assertNoRefresh();
    }

    @Test
    void reportsAnUnavailableTokenServiceBeforeSending() {
        when(tokens.accessToken(UID)).thenThrow(new GmailOAuthProviderException(false));

        assertEquals(UNAVAILABLE, provider.send(EMAIL));
        assertNoRefresh();
    }

    @Test
    void requiresAuthorizationWhenTheRefreshGrantCannotBeUsed() {
        when(tokens.refreshAccessToken(UID, ACCESS_TOKEN)).thenThrow(new GmailAuthorizationRequiredException());
        expectSend(ACCESS_TOKEN).andRespond(withUnauthorizedRequest());

        assertEquals(AUTHORIZATION_REQUIRED, provider.send(EMAIL));
        verify(tokens).refreshAccessToken(UID, ACCESS_TOKEN);
    }

    @Test
    void reportsThrottlingWithoutRefreshingOrSendingAgainFor429() {
        expectSend(ACCESS_TOKEN).andRespond(withTooManyRequests());

        assertEquals(THROTTLED, provider.send(EMAIL));
        assertNoRefresh();
    }

    @ParameterizedTest
    @ValueSource(strings = {"rateLimitExceeded", "userRateLimitExceeded", "dailyLimitExceeded"})
    void reportsThrottlingForKnown403QuotaReasons(String reason) {
        expectSend(ACCESS_TOKEN).andRespond(withForbiddenRequest().contentType(MediaType.APPLICATION_JSON)
                .body(gmailError(reason)));

        assertEquals(THROTTLED, provider.send(EMAIL));
        assertNoRefresh();
    }

    @Test
    void requiresAuthorizationWithoutRefreshingForA403PermissionFailure() {
        expectSend(ACCESS_TOKEN).andRespond(withForbiddenRequest().contentType(MediaType.APPLICATION_JSON)
                .body(gmailError("insufficientPermissions")));

        assertEquals(AUTHORIZATION_REQUIRED, provider.send(EMAIL));
        assertNoRefresh();
    }

    @Test
    void rejectsADefinitiveRequestErrorWithoutRetry() {
        expectSend(ACCESS_TOKEN).andRespond(withBadRequest());

        assertEquals(REJECTED, provider.send(EMAIL));
        assertNoRefresh();
    }

    @Test
    void reportsDeliveryUnconfirmedWithoutRetryingAnAmbiguousServerError() {
        expectSend(ACCESS_TOKEN).andRespond(withServiceUnavailable());

        assertEquals(DELIVERY_UNCONFIRMED, provider.send(EMAIL));
        assertNoRefresh();
    }

    @Test
    void reportsDeliveryUnconfirmedWithoutRetryingAnAmbiguousTransportFailure() {
        expectSend(ACCESS_TOKEN).andRespond(withException(new IOException("Connection closed after the request")));

        assertEquals(DELIVERY_UNCONFIRMED, provider.send(EMAIL));
        assertNoRefresh();
    }

    private ResponseActions expectSend(String accessToken) {
        return server.expect(requestTo(SEND_URL)).andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    private void assertNoRefresh() {
        verify(tokens, never()).refreshAccessToken(anyString(), anyString());
    }

    private static String gmailError(String reason) {
        return """
                {"error":{"code":403,"errors":[{"reason":"%s"}],"message":"provider detail"}}
                """.formatted(reason);
    }
}
