package edu.group17.roommates.payment;

import edu.group17.roommates.config.SecurityConfig;
import edu.group17.roommates.household.HouseholdStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentController.class, properties = "app.firestore.enabled=true")
@Import(SecurityConfig.class)
class PaymentControllerTest {
    private static final String PATH = "/api/households/home/payment-requests/request-1/pay";
    private static final String IDEMPOTENCY_KEY = "test-key";
    private static final String SUCCESS_BODY = """
            {"scenario":"SUCCEEDED"}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean PaymentService service;
    @MockitoBean JwtDecoder jwtDecoder;

    @ParameterizedTest
    @EnumSource(PaymentStatus.class)
    void passesOnlyTheAuthenticatedCallerAndScenarioToTheService(PaymentStatus scenario) throws Exception {
        String settlementId = scenario == PaymentStatus.SUCCEEDED ? "settlement-1" : null;
        when(service.pay("home", "request-1", "debtor", IDEMPOTENCY_KEY, scenario))
                .thenReturn(new PaymentAttempt("attempt-1", "request-1", "debtor", "creditor", "USD",
                        250, "mock-attempt-1", scenario, settlementId));

        mvc.perform(authenticatedRequest("""
                {"scenario":"%s","debtorId":"forged","creditorId":"forged","amountCents":1,"currency":"CAD"}
                """.formatted(scenario)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("attempt-1"))
                .andExpect(jsonPath("$.requestId").value("request-1"))
                .andExpect(jsonPath("$.debtorId").value("debtor"))
                .andExpect(jsonPath("$.creditorId").value("creditor"))
                .andExpect(jsonPath("$.amountCents").value(250))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.gatewayReference").value("mock-attempt-1"))
                .andExpect(jsonPath("$.status").value(scenario.name()))
                .andExpect(jsonPath("$.settlementId").value(settlementId));
        verify(service).pay("home", "request-1", "debtor", IDEMPOTENCY_KEY, scenario);
    }

    @Test
    void requiresAuthenticationAndAnIdempotencyKey() throws Exception {
        mvc.perform(post(PATH).header("Idempotency-Key", IDEMPOTENCY_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(SUCCESS_BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(PATH).with(jwt().jwt(token -> token.subject("debtor")))
                        .contentType(MediaType.APPLICATION_JSON).content(SUCCESS_BODY))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "{\"scenario\":null}", "{\"scenario\":\"UNKNOWN\"}", "{\"scenario\":0}"})
    void rejectsMissingAndInvalidScenarios(String body) throws Exception {
        mvc.perform(authenticatedRequest(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @EnumSource(value = HttpStatus.class, names = {"FORBIDDEN", "NOT_FOUND", "CONFLICT"})
    void preservesServiceRejections(HttpStatus errorStatus) throws Exception {
        when(service.pay("home", "request-1", "debtor", IDEMPOTENCY_KEY, PaymentStatus.SUCCEEDED))
                .thenThrow(new ResponseStatusException(errorStatus));

        mvc.perform(authenticatedRequest(SUCCESS_BODY))
                .andExpect(status().is(errorStatus.value()));
    }

    @Test
    void returnsServiceUnavailableWhenHouseholdStorageFails() throws Exception {
        when(service.pay("home", "request-1", "debtor", IDEMPOTENCY_KEY, PaymentStatus.SUCCEEDED))
                .thenThrow(new HouseholdStorageException(new IllegalStateException("Storage failure")));

        mvc.perform(authenticatedRequest(SUCCESS_BODY))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Household storage is unavailable"));
    }

    private MockHttpServletRequestBuilder authenticatedRequest(String body) {
        return post(PATH).with(jwt().jwt(token -> token.subject("debtor")))
                .header("Idempotency-Key", IDEMPOTENCY_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
