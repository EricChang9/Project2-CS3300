package edu.group17.roommates.payment;

import edu.group17.roommates.config.SecurityConfig;
import edu.group17.roommates.household.HouseholdStorageException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PaymentRequestController.class, properties = "app.firestore.enabled=true")
@Import(SecurityConfig.class)
class PaymentRequestControllerTest {
    private static final String REQUESTS = "/api/households/home/payment-requests";
    private static final PaymentRequestView VIEW = new PaymentRequestView("share-1", "home", "rent", "Rent",
            "creditor", "debtor", 1250, "USD", "2030-01-15", "OUTSTANDING",
            Instant.parse("2026-11-30T12:00:00Z"), null);
    private static final String VIEW_JSON = """
            {"id":"share-1","householdId":"home","expenseId":"rent","expenseDescription":"Rent",
             "creditorId":"creditor","debtorId":"debtor","amountCents":1250,"currency":"USD",
             "dueDate":"2030-01-15","status":"OUTSTANDING","createdAt":"2026-11-30T12:00:00Z","paidAt":null}
            """;

    @Autowired MockMvc mvc;
    @MockitoBean PaymentRequestService service;
    @MockitoBean JwtDecoder jwtDecoder;

    @Test
    void createsWithTheTokenSubjectAndIgnoresClientSuppliedAmountsAndParties() throws Exception {
        when(service.create("home", "creditor", "rent", "debtor", "2030-01-15")).thenReturn(VIEW);

        mvc.perform(post(REQUESTS).with(jwt().jwt(token -> token.subject("creditor")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"expenseId":"rent","debtorId":"debtor","dueDate":"2030-01-15",
                                 "creditorId":"forged","amountCents":1,"currency":"EUR","status":"PAID"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(content().json(VIEW_JSON, JsonCompareMode.STRICT));
        verify(service).create("home", "creditor", "rent", "debtor", "2030-01-15");
    }

    @Test
    void passesAnOmittedDueDateAsNull() throws Exception {
        when(service.create("home", "creditor", "rent", "debtor", null)).thenReturn(VIEW);

        mvc.perform(post(REQUESTS).with(jwt().jwt(token -> token.subject("creditor")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expenseId\":\"rent\",\"debtorId\":\"debtor\"}"))
                .andExpect(status().isCreated());
        verify(service).create("home", "creditor", "rent", "debtor", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"debtorId\":\"debtor\"}",
            "{\"expenseId\":\"rent\"}",
            "{\"expenseId\":\" \",\"debtorId\":\"debtor\"}",
            "{\"expenseId\":\"rent\",\"debtorId\":\"debtor\",\"dueDate\":\"2030-01-15T00:00:00Z\"}",
            "not json"})
    void rejectsMalformedBodiesBeforeTheService(String body) throws Exception {
        mvc.perform(post(REQUESTS).with(jwt()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void listsAndReadsWithTheTokenSubject() throws Exception {
        when(service.list("home", "debtor")).thenReturn(new PaymentRequestView.Page(List.of(VIEW)));
        when(service.find("home", "share-1", "debtor")).thenReturn(VIEW);

        mvc.perform(get(REQUESTS).param("uid", "forged").with(jwt().jwt(token -> token.subject("debtor"))))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[" + VIEW_JSON + "]}", JsonCompareMode.STRICT));
        mvc.perform(get(REQUESTS + "/share-1").with(jwt().jwt(token -> token.subject("debtor"))))
                .andExpect(status().isOk())
                .andExpect(content().json(VIEW_JSON, JsonCompareMode.STRICT));
    }

    @Test
    void requiresAuthenticationAndDeniesUnsupportedMethods() throws Exception {
        mvc.perform(get(REQUESTS)).andExpect(status().isUnauthorized());
        mvc.perform(get(REQUESTS + "/share-1")).andExpect(status().isUnauthorized());
        mvc.perform(post(REQUESTS).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expenseId\":\"rent\",\"debtorId\":\"debtor\"}")).andExpect(status().isUnauthorized());
        mvc.perform(put(REQUESTS + "/share-1").with(jwt())).andExpect(status().isForbidden());
        mvc.perform(delete(REQUESTS + "/share-1").with(jwt())).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 403, 404, 409})
    void preservesServiceRejections(int code) throws Exception {
        when(service.create(any(), any(), any(), any(), any()))
                .thenThrow(new ResponseStatusException(HttpStatusCode.valueOf(code)));
        when(service.find(any(), any(), any())).thenThrow(new ResponseStatusException(HttpStatusCode.valueOf(code)));

        mvc.perform(post(REQUESTS).with(jwt()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"expenseId\":\"rent\",\"debtorId\":\"debtor\"}")).andExpect(status().is(code));
        mvc.perform(get(REQUESTS + "/share-1").with(jwt())).andExpect(status().is(code));
    }

    @Test
    void sanitizesStorageFailures() throws Exception {
        when(service.list(any(), any()))
                .thenThrow(new HouseholdStorageException(new IllegalStateException("Private storage detail")));

        mvc.perform(get(REQUESTS).with(jwt()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Household storage is unavailable"));
    }
}
