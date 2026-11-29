package edu.group17.roommates.gmail;

import com.google.cloud.firestore.Firestore;
import com.jayway.jsonpath.JsonPath;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.matches;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {
        "app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses",
        "app.gmail.enabled=true", "app.gmail.client-id=fake-client", "app.gmail.client-secret=fake-secret",
        "app.gmail.redirect-uri=https://roommates.example.test/api/gmail/callback",
        "app.gmail.token-encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@Import(TestIdentityConfiguration.class)
class GmailOAuthIntegrationTest {
    private static final String CONNECTION = "/api/gmail/connection";
    private static final String FAKE_CODE = "fake-provider-code";
    private static final String FAKE_REFRESH_TOKEN = "fake-refresh-token";

    @Autowired Firestore firestore;
    @Autowired MockMvc mvc;
    @MockitoBean(enforceOverride = true) GmailOAuthProvider provider;

    private final String uid = "gmail-oauth-test/" + UUID.randomUUID();
    private String pendingState;

    @AfterEach
    void removeFixtures() throws Exception {
        if (pendingState != null) {
            firestore.collection("gmailOAuthStates").document(digest(pendingState)).delete().get(10, TimeUnit.SECONDS);
        }
        firestore.collection("gmailOAuthConnections").document(digest(uid)).delete().get(10, TimeUnit.SECONDS);
    }

    @Test
    void connectsTheInitiatingUserThroughTheProviderCallbackAndRevokesOnDisconnect() throws Exception {
        when(provider.authorizationUri(anyString(), anyString())).thenAnswer(call -> {
            pendingState = call.getArgument(0);
            return URI.create("https://accounts.example.test/authorize?state=" + pendingState);
        });
        when(provider.exchangeCode(eq(FAKE_CODE), matches("[A-Za-z0-9_-]{43}")))
                .thenReturn(new GmailOAuthTokens("fake-access-token", FAKE_REFRESH_TOKEN, Instant.now().plusSeconds(3600)));
        String bearer = "Bearer " + token(uid);

        var start = mvc.perform(post("/api/gmail/connect").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andReturn().getResponse();
        var binding = start.getCookie("__Host-gmail-oauth-binding");
        assertNotNull(binding);
        String authorizationUrl = JsonPath.read(start.getContentAsString(), "$.authorizationUrl");
        String state = UriComponentsBuilder.fromUriString(authorizationUrl).build().getQueryParams().getFirst("state");
        assertNotNull(state);
        assertEquals(pendingState, state);

        mvc.perform(get("/api/gmail/callback").cookie(binding).param("state", state).param("code", FAKE_CODE))
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/?gmail=connected"));
        mvc.perform(get(CONNECTION).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"CONNECTED\"}", JsonCompareMode.STRICT));
        mvc.perform(get(CONNECTION).header(HttpHeaders.AUTHORIZATION, "Bearer " + token("other-" + uid)))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"DISCONNECTED\"}", JsonCompareMode.STRICT));
        var connection = firestore.collection("gmailOAuthConnections").document(digest(uid));
        assertNotNull(connection.get().get(10, TimeUnit.SECONDS).getBlob("tokenEnvelope"));

        mvc.perform(delete(CONNECTION).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"DISCONNECTED\",\"revocation\":\"CONFIRMED\"}", JsonCompareMode.STRICT));
        verify(provider).revoke(FAKE_REFRESH_TOKEN);
        assertNull(connection.get().get(10, TimeUnit.SECONDS).getBlob("tokenEnvelope"));
        mvc.perform(get(CONNECTION).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"DISCONNECTED\"}", JsonCompareMode.STRICT));
    }

    private static String digest(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }
}
