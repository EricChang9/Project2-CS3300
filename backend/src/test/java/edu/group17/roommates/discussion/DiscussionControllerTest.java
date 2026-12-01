package edu.group17.roommates.discussion;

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
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = DiscussionController.class, properties = "app.firestore.enabled=true")
@Import(SecurityConfig.class)
class DiscussionControllerTest {
    private static final String TEXT = "<b>Rent & groceries</b>";
    private static final String MESSAGE_BODY = """
            {"text":"%s"}
            """.formatted(TEXT);
    private static final DiscussionMessage MESSAGE = new DiscussionMessage("message-1", TEXT, "alice", "Alice",
            Instant.parse("2026-11-29T14:00:00Z"));

    @Autowired MockMvc mvc;
    @MockitoBean DiscussionService service;
    @MockitoBean JwtDecoder jwtDecoder;

    @ParameterizedTest
    @EnumSource(DiscussionParent.Type.class)
    void appendsLiteralTextUsingTheSignedIdentityAndReturnsTheStoredMessage(DiscussionParent.Type type) throws Exception {
        var parent = new DiscussionParent(type, "parent-1");
        when(service.append("home", parent, "alice", "Alice", TEXT)).thenReturn(MESSAGE);

        mvc.perform(post(path(type)).with(jwt().jwt(token -> token.subject("alice").claim("name", " Alice ")))
                        .contentType(MediaType.APPLICATION_JSON).content(MESSAGE_BODY))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"id":"message-1","text":"%s","senderId":"alice","senderName":"Alice",
                         "createdAt":"2026-11-29T14:00:00Z"}
                        """.formatted(TEXT), JsonCompareMode.STRICT));
        verify(service).append("home", parent, "alice", "Alice", TEXT);
    }

    @ParameterizedTest
    @EnumSource(DiscussionParent.Type.class)
    void listsMessagesWithTheRequestedLimitAndCursor(DiscussionParent.Type type) throws Exception {
        var parent = new DiscussionParent(type, "parent-1");
        when(service.list("home", parent, "alice", 3, "opaque-cursor"))
                .thenReturn(new DiscussionPage(List.of(MESSAGE), "next-cursor"));

        mvc.perform(get(path(type)).with(jwt().jwt(token -> token.subject("alice")))
                        .param("limit", "3").param("cursor", "opaque-cursor"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("message-1"))
                .andExpect(jsonPath("$.nextCursor").value("next-cursor"));
        verify(service).list("home", parent, "alice", 3, "opaque-cursor");
    }

    @Test
    void listsTheFirstPageWithDefaultPagination() throws Exception {
        var type = DiscussionParent.Type.EXPENSE;
        when(service.list("home", new DiscussionParent(type, "parent-1"), "alice", 20, null))
                .thenReturn(new DiscussionPage(List.of(), null));

        mvc.perform(get(path(type)).with(jwt().jwt(token -> token.subject("alice"))))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"items\":[],\"nextCursor\":null}", JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @EnumSource(DiscussionParent.Type.class)
    void authenticatesBothMethodsOnBothParentRoutes(DiscussionParent.Type type) throws Exception {
        mvc.perform(get(path(type))).andExpect(status().isUnauthorized());
        mvc.perform(post(path(type)).contentType(MediaType.APPLICATION_JSON).content(MESSAGE_BODY))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "{}", "null", "[]", "{\"text\":null}", "{\"text\":12}", "{\"text\":{}}",
            "{\"text\":\"ok\",\"senderId\":\"forged\"}", "{\"text\":\"ok\",\"senderName\":\"forged\"}",
            "{\"text\":\"ok\",\"createdAt\":\"2026-11-29T14:00:00Z\"}", "{\"text\":\"ok\",\"extra\":true}"})
    void rejectsMalformedBodiesAndClientSuppliedMetadata(String body) throws Exception {
        mvc.perform(post(path(DiscussionParent.Type.PAYMENT_REQUEST)).with(jwt())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    void rejectsNonNumericPageLimitsAndLeavesUnrelatedRoutesDenied() throws Exception {
        mvc.perform(get(path(DiscussionParent.Type.EXPENSE)).with(jwt()).param("limit", "not-a-number"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/households/home/settlements/parent-1/messages").with(jwt()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test
    void preservesTheServiceNotFoundResponse() throws Exception {
        var type = DiscussionParent.Type.PAYMENT_REQUEST;
        when(service.list("home", new DiscussionParent(type, "parent-1"), "alice", 20, null))
                .thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));

        mvc.perform(get(path(type)).with(jwt().jwt(token -> token.subject("alice"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void sanitizesStorageFailures() throws Exception {
        var type = DiscussionParent.Type.PAYMENT_REQUEST;
        when(service.list("home", new DiscussionParent(type, "parent-1"), "alice", 20, null))
                .thenThrow(new HouseholdStorageException(new IllegalStateException("Private storage detail")));

        mvc.perform(get(path(type)).with(jwt().jwt(token -> token.subject("alice"))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Household storage is unavailable"));
    }

    private static String path(DiscussionParent.Type type) {
        String collection = type == DiscussionParent.Type.EXPENSE ? "expenses" : "payment-requests";
        return "/api/households/home/" + collection + "/parent-1/messages";
    }
}
