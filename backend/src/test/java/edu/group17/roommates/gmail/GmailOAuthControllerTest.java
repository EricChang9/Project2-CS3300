package edu.group17.roommates.gmail;

import edu.group17.roommates.config.SecurityConfig;
import edu.group17.roommates.gmail.GmailOAuthService.RevocationOutcome;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.List;

import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.CONNECTED;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.DENIED;
import static edu.group17.roommates.gmail.GmailOAuthService.CallbackOutcome.INVALID_STATE;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = GmailOAuthController.class, properties = "app.gmail.enabled=true")
@Import(SecurityConfig.class)
class GmailOAuthControllerTest {
    private static final String CONNECT = "/api/gmail/connect";
    private static final String CALLBACK = "/api/gmail/callback";
    private static final String CONNECTION = "/api/gmail/connection";
    private static final String SECURE_COOKIE = "__Host-gmail-oauth-binding";
    private static final String LOCAL_COOKIE = "gmail-oauth-binding";
    private static final String AUTHORIZE_URL = "https://accounts.example.test/authorize?state=oauth-state";

    @Autowired MockMvc mvc;
    @MockitoBean GmailOAuthService service;
    @MockitoBean GmailOAuthSettings settings;
    @MockitoBean JwtDecoder jwtDecoder;

    @BeforeEach
    void useSecureRedirect() {
        when(settings.secureCookies()).thenReturn(true);
    }

    @Test
    void requiresFirebaseAuthenticationForConnectStatusAndDisconnect() throws Exception {
        for (var endpoint : List.of(post(CONNECT), get(CONNECTION), delete(CONNECTION))) {
            mvc.perform(endpoint).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(service);
    }

    @Test
    void startsForTheAuthenticatedUserAndSetsAHostOnlyBindingCookie() throws Exception {
        when(service.start("sender")).thenReturn(new GmailOAuthService.ConnectionStart(URI.create(AUTHORIZE_URL), "nonce"));

        mvc.perform(post(CONNECT).param("uid", "forged").with(jwt().jwt(token -> token.subject("sender"))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(startsWith(SECURE_COOKIE + "=nonce;"),
                        containsString("Path=/"), containsString("Max-Age=600"), containsString("Secure"),
                        containsString("HttpOnly"), containsString("SameSite=Lax"), not(containsString("Domain=")))))
                .andExpect(content().json("""
                        {"authorizationUrl":"%s"}
                        """.formatted(AUTHORIZE_URL), JsonCompareMode.STRICT));
        verify(service).start("sender");
    }

    @Test
    void acceptsTheProviderRedirectWithoutABearerTokenAndRedirectsToACleanUrl() throws Exception {
        when(service.complete("oauth-state", "nonce", "provider-code", null)).thenReturn(CONNECTED);

        mvc.perform(get(CALLBACK).param("state", "oauth-state").param("code", "provider-code")
                        .cookie(new Cookie(SECURE_COOKIE, "nonce")))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?gmail=connected"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(startsWith(SECURE_COOKIE + "=;"),
                        containsString("Path=/"), containsString("Max-Age=0"), containsString("Secure"),
                        containsString("HttpOnly"), containsString("SameSite=Lax"))))
                .andExpect(content().string(""));
        verify(service).complete("oauth-state", "nonce", "provider-code", null);
    }

    @Test
    void preservesTheBrowserBindingWhenAStaleCallbackDoesNotMatch() throws Exception {
        when(service.complete("stale-state", "current-nonce", "provider-code", null)).thenReturn(INVALID_STATE);

        mvc.perform(get(CALLBACK).param("state", "stale-state").param("code", "provider-code")
                        .cookie(new Cookie(SECURE_COOKIE, "current-nonce")))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?gmail=invalid-state"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(content().string(""));
        verify(service).complete("stale-state", "current-nonce", "provider-code", null);
    }

    @Test
    void doesNotAcceptTheDevelopmentCookieInSecureMode() throws Exception {
        when(service.complete("oauth-state", null, "provider-code", null)).thenReturn(INVALID_STATE);

        mvc.perform(get(CALLBACK).param("state", "oauth-state").param("code", "provider-code")
                        .cookie(new Cookie(LOCAL_COOKIE, "untrusted-nonce")))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?gmail=invalid-state"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
        verify(service).complete("oauth-state", null, "provider-code", null);
    }

    @Test
    void redirectsOffTheCallbackUrlWhenStorageIsUnavailableWithoutClearingTheBinding() throws Exception {
        when(service.complete("oauth-state", "nonce", "provider-code", null))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Private storage detail"));

        mvc.perform(get(CALLBACK).param("state", "oauth-state").param("code", "provider-code")
                        .cookie(new Cookie(SECURE_COOKIE, "nonce")))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?gmail=provider-unavailable"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(content().string(""));
    }

    @Test
    void usesTheDevelopmentCookieForAConfiguredLoopbackAndClearsItAfterDeniedConsent() throws Exception {
        when(settings.secureCookies()).thenReturn(false);
        when(service.start("sender")).thenReturn(new GmailOAuthService.ConnectionStart(URI.create(AUTHORIZE_URL), "nonce"));
        when(service.complete("oauth-state", "nonce", null, "access_denied")).thenReturn(DENIED);

        mvc.perform(post(CONNECT).with(jwt().jwt(token -> token.subject("sender"))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(startsWith(LOCAL_COOKIE + "=nonce;"),
                        containsString("HttpOnly"), containsString("SameSite=Lax"), not(containsString("Secure")))));
        mvc.perform(get(CALLBACK).param("state", "oauth-state").param("error", "access_denied")
                        .cookie(new Cookie(SECURE_COOKIE, "ignored"), new Cookie(LOCAL_COOKIE, "nonce")))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?gmail=denied"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(startsWith(LOCAL_COOKIE + "=;"),
                        containsString("Max-Age=0"), not(containsString("Secure")))))
                .andExpect(content().string(""));
        verify(service).complete("oauth-state", "nonce", null, "access_denied");
    }

    @ParameterizedTest
    @EnumSource(GmailConnectionStatus.class)
    void exposesOnlyConnectionStatusForTheAuthenticatedUser(GmailConnectionStatus connectionStatus) throws Exception {
        when(service.status("sender")).thenReturn(connectionStatus);

        mvc.perform(get(CONNECTION).param("uid", "forged").with(jwt().jwt(token -> token.subject("sender"))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().json("""
                        {"status":"%s"}
                        """.formatted(connectionStatus), JsonCompareMode.STRICT));
        verify(service).status("sender");
    }

    @ParameterizedTest
    @EnumSource(RevocationOutcome.class)
    void disconnectsTheAuthenticatedUserAndReportsTheRevocationOutcome(RevocationOutcome outcome) throws Exception {
        when(service.disconnect("sender")).thenReturn(outcome);

        mvc.perform(delete(CONNECTION).param("uid", "forged").with(jwt().jwt(token -> token.subject("sender"))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().json("""
                        {"status":"DISCONNECTED","revocation":"%s"}
                        """.formatted(outcome), JsonCompareMode.STRICT));
        verify(service).disconnect("sender");
    }
}
