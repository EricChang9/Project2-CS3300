package edu.group17.roommates.payment;

import edu.group17.roommates.config.SecurityConfig;
import edu.group17.roommates.email.EmailSendResult;
import edu.group17.roommates.household.HouseholdStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import static edu.group17.roommates.email.EmailSendResult.SIMULATED;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ReminderController.class, properties = "app.firestore.enabled=true")
@Import(SecurityConfig.class)
class ReminderControllerTest {
    private static final String PATH = "/api/households/home/payment-requests/request-1/reminders";
    private static final String KEY = "reminder-key";

    @Autowired MockMvc mvc;
    @MockitoBean ReminderService service;
    @MockitoBean JwtDecoder jwtDecoder;

    @Test
    void givesTheServiceOnlyTheAuthenticatedSubjectAndReturnsASafeReceipt() throws Exception {
        when(service.requestReminder("home", "request-1", "creditor", KEY))
                .thenReturn(new ReminderReceipt("attempt-1", "request-1", false, SIMULATED, false));

        mvc.perform(authenticatedRequest().param("callerUid", "forged")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"creditorId":"forged","senderEmail":"fake@example.test",
                                 "recipientEmail":"another@example.test","body":"forged message"}
                                """))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"id":"attempt-1","requestId":"request-1","pending":false,"result":"SIMULATED","retryable":false}
                        """, JsonCompareMode.STRICT));
        verify(service).requestReminder("home", "request-1", "creditor", KEY);
    }

    @Test
    void returnsAcceptedForAnAttemptThatIsStillInProgress() throws Exception {
        when(service.requestReminder("home", "request-1", "creditor", KEY))
                .thenReturn(new ReminderReceipt("attempt-1", "request-1", true, null, false));

        mvc.perform(authenticatedRequest())
                .andExpect(status().isAccepted())
                .andExpect(content().json("""
                        {"id":"attempt-1","requestId":"request-1","pending":true,"result":null,"retryable":false}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @CsvSource({"THROTTLED,true", "DELIVERY_UNCONFIRMED,false"})
    void returnsTerminalDeliveryAndRetryabilityResults(EmailSendResult result, boolean retryable) throws Exception {
        when(service.requestReminder("home", "request-1", "creditor", KEY))
                .thenReturn(new ReminderReceipt("attempt-1", "request-1", false, result, retryable));

        mvc.perform(authenticatedRequest())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pending").value(false))
                .andExpect(jsonPath("$.result").value(result.name()))
                .andExpect(jsonPath("$.retryable").value(retryable));
    }

    @Test
    void requiresAuthenticationAndAnIdempotencyKeyForPost() throws Exception {
        mvc.perform(post(PATH).header("Idempotency-Key", KEY)).andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).with(jwt())).andExpect(status().isBadRequest());
        mvc.perform(get(PATH).with(jwt())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 409, 422})
    void preservesServiceRejections(int code) throws Exception {
        when(service.requestReminder("home", "request-1", "creditor", KEY))
                .thenThrow(new ResponseStatusException(HttpStatusCode.valueOf(code)));

        mvc.perform(authenticatedRequest()).andExpect(status().is(code));
    }

    @Test
    void sanitizesStorageFailures() throws Exception {
        when(service.requestReminder("home", "request-1", "creditor", KEY))
                .thenThrow(new HouseholdStorageException(new IllegalStateException("Private storage detail")));

        mvc.perform(authenticatedRequest())
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Household storage is unavailable"));
    }

    private MockHttpServletRequestBuilder authenticatedRequest() {
        return post(PATH).header("Idempotency-Key", KEY).with(jwt().jwt(token -> token.subject("creditor")));
    }
}
