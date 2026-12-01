package edu.group17.roommates.discussion;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import edu.group17.roommates.household.HouseholdService;
import edu.group17.roommates.invitation.InvitationService;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses"})
@AutoConfigureMockMvc
@Import(TestIdentityConfiguration.class)
class DiscussionIntegrationTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String THREAD = "/api/households/{householdId}/{parentType}/{parentId}/messages";
    private static final String DISPLAY_NAME = "Signed-in roommate";

    @Autowired Firestore firestore;
    @Autowired HouseholdService households;
    @Autowired InvitationService invitations;
    @Autowired MockMvc mvc;

    private final String owner = "discussion-owner/" + UUID.randomUUID();
    private final String roommate = "discussion-roommate/" + UUID.randomUUID();
    private final String outsider = "discussion-outsider/" + UUID.randomUUID();
    private DocumentReference home;
    private DocumentReference otherHome;
    private DocumentReference expense;
    private DocumentReference paymentRequest;
    private String ownerToken;

    @BeforeEach
    void createParents() throws Exception {
        home = createHousehold("Discussion test household");
        invitations.redeem(invitations.create(home.getId(), owner).code(), roommate);
        ownerToken = token(owner);
        var storedExpense = mvc.perform(post("/api/households/{householdId}/expenses", home.getId())
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(Map.of("description", "Electricity", "amountCents", 1000,
                                "currency", "USD", "payerId", owner, "participantIds", List.of(owner, roommate),
                                "expenseDate", "2026-11-29", "category", "UTILITIES", "splitType", "EQUAL"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        expense = home.collection("expenses").document(JsonPath.read(storedExpense, "$.id"));

        // The request creation API is tracked separately. Seed its scoped resource for the discussion test.
        paymentRequest = home.collection("paymentRequests").document(UUID.randomUUID().toString());
        paymentRequest.create(Map.of("householdId", home.getId(), "expenseId", expense.getId(), "creditorId", owner,
                "debtorId", roommate, "amountCents", 500L, "currency", "USD", "status", "OUTSTANDING"))
                .get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void cleanUp() throws Exception {
        deleteHousehold(home);
        deleteHousehold(otherHome);
    }

    @ParameterizedTest
    @ValueSource(strings = {"expenses", "payment-requests"})
    void memberAppendsAndReadsTextWithTrustedSenderAndServerTimestamp(String parentType) throws Exception {
        var parent = parent(parentType);
        String roommateToken = token(roommate, Map.of("name", DISPLAY_NAME), false);
        String text = "Check the <receipt> before Friday.";
        Instant before = Instant.now().minusSeconds(5);

        String created = append(home, parentType, parent.getId(), roommateToken, Map.of("text", "  " + text + "  "))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.text").value(text))
                .andExpect(jsonPath("$.senderId").value(roommate))
                .andExpect(jsonPath("$.senderName").value(DISPLAY_NAME))
                .andReturn().getResponse().getContentAsString();
        String messageId = JsonPath.read(created, "$.id");
        Instant responseTime = Instant.parse(JsonPath.read(created, "$.createdAt"));

        var stored = parent.collection("messages").document(messageId).get().get(10, TimeUnit.SECONDS);
        assertEquals(text, stored.getString("text"));
        assertEquals(roommate, stored.getString("senderId"));
        assertEquals(DISPLAY_NAME, stored.getString("senderName"));
        Timestamp committedAt = stored.getTimestamp("createdAt");
        assertNotNull(committedAt);
        assertEquals(Instant.ofEpochSecond(committedAt.getSeconds(), committedAt.getNanos()), responseTime);
        assertFalse(responseTime.isBefore(before));
        assertFalse(responseTime.isAfter(Instant.now().plusSeconds(5)));

        list(home, parentType, parent.getId(), ownerToken, null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(messageId))
                .andExpect(jsonPath("$.items[0].senderName").value(DISPLAY_NAME))
                .andExpect(jsonPath("$.items[0].text").value(text))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(strings = {"expenses", "payment-requests"})
    void returnsLatestWindowThenOlderWindowsInChronologicalOrderAcrossTies(String parentType) throws Exception {
        var parent = parent(parentType);
        Timestamp earlier = Timestamp.parseTimestamp("2026-11-28T10:00:00.123456Z");
        Timestamp tied = Timestamp.parseTimestamp("2026-11-28T10:00:01.123456Z");
        Timestamp later = Timestamp.parseTimestamp("2026-11-28T10:00:02.123456Z");
        seedMessage(parent, "tie-b", tied);
        seedMessage(parent, "old", earlier);
        seedMessage(parent, "tie-c", tied);
        seedMessage(parent, "new", later);
        seedMessage(parent, "tie-a", tied);

        var first = page(parentType, parent, null);
        assertEquals(List.of("tie-c", "new"), first.read("$.items[*].id"));
        String secondCursor = first.read("$.nextCursor");
        assertNotNull(secondCursor);
        String otherParentType = "expenses".equals(parentType) ? "payment-requests" : "expenses";
        list(home, otherParentType, parent(otherParentType).getId(), ownerToken, "2", secondCursor)
                .andExpect(status().isBadRequest());

        var second = page(parentType, parent, secondCursor);
        assertEquals(List.of("tie-a", "tie-b"), second.read("$.items[*].id"));
        String thirdCursor = second.read("$.nextCursor");
        assertNotNull(thirdCursor);

        var last = page(parentType, parent, thirdCursor);
        assertEquals(List.of("old"), last.read("$.items[*].id"));
        assertNull(last.read("$.nextCursor"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"expenses", "payment-requests"})
    void hidesThreadsFromOtherHouseholdsAndRejectsMissingOrMismatchedParents(String parentType) throws Exception {
        var parent = parent(parentType);
        otherHome = createHousehold("Other discussion household");
        assertHidden(home, parentType, parent.getId(), token(outsider));
        assertHidden(otherHome, parentType, parent.getId(), ownerToken);

        var missing = parent.getParent().document(UUID.randomUUID().toString());
        var orphan = seedMessage(missing, "orphan", Timestamp.now());
        try {
            assertHidden(home, parentType, missing.getId(), ownerToken);
            assertEquals(1, missing.collection("messages").get().get(10, TimeUnit.SECONDS).size());
        } finally {
            orphan.delete().get(10, TimeUnit.SECONDS);
        }

        parent.update("householdId", otherHome.getId()).get(10, TimeUnit.SECONDS);
        assertHidden(home, parentType, parent.getId(), ownerToken);
        assertTrue(parent.collection("messages").get().get(10, TimeUnit.SECONDS).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"expenses", "payment-requests"})
    void rejectsInvalidTextForgedFieldsAndBadPagingWithoutWriting(String parentType) throws Exception {
        var parent = parent(parentType);
        for (Object invalid : List.of("   ", "x".repeat(2001), 123)) {
            append(home, parentType, parent.getId(), ownerToken, Map.of("text", invalid))
                    .andExpect(status().isBadRequest());
        }
        for (String forgedField : List.of("senderId", "senderName", "createdAt")) {
            append(home, parentType, parent.getId(), ownerToken, Map.of("text", "Hello", forgedField, "forged"))
                    .andExpect(status().isBadRequest());
        }
        list(home, parentType, parent.getId(), ownerToken, "0", null).andExpect(status().isBadRequest());
        list(home, parentType, parent.getId(), ownerToken, "51", null).andExpect(status().isBadRequest());
        list(home, parentType, parent.getId(), ownerToken, "2", "invalid!cursor").andExpect(status().isBadRequest());

        mvc.perform(get(THREAD, home.getId(), parentType, parent.getId())).andExpect(status().isUnauthorized());
        mvc.perform(post(THREAD, home.getId(), parentType, parent.getId()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"Anonymous\"}"))
                .andExpect(status().isUnauthorized());
        assertTrue(parent.collection("messages").get().get(10, TimeUnit.SECONDS).isEmpty());

        append(home, parentType, parent.getId(), ownerToken, Map.of("text", "x".repeat(2000)))
                .andExpect(status().isCreated());
    }

    private DocumentReference parent(String type) {
        return "expenses".equals(type) ? expense : paymentRequest;
    }

    private ResultActions append(DocumentReference household, String parentType, String parentId, String senderToken,
                                 Map<String, ?> body) throws Exception {
        return mvc.perform(post(THREAD, household.getId(), parentType, parentId)
                .header("Authorization", "Bearer " + senderToken)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body)));
    }

    private ResultActions list(DocumentReference household, String parentType, String parentId, String viewerToken,
                               String limit, String cursor) throws Exception {
        var request = get(THREAD, household.getId(), parentType, parentId).header("Authorization", "Bearer " + viewerToken);
        if (limit != null) request.param("limit", limit);
        if (cursor != null) request.param("cursor", cursor);
        return mvc.perform(request);
    }

    private DocumentContext page(String parentType, DocumentReference parent, String cursor) throws Exception {
        String json = list(home, parentType, parent.getId(), ownerToken, "2", cursor)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.parse(json);
    }

    private void assertHidden(DocumentReference household, String parentType, String parentId, String callerToken)
            throws Exception {
        list(household, parentType, parentId, callerToken, null, null).andExpect(status().isNotFound());
        append(household, parentType, parentId, callerToken, Map.of("text", "Inaccessible"))
                .andExpect(status().isNotFound());
    }

    private DocumentReference seedMessage(DocumentReference parent, String id, Timestamp createdAt) throws Exception {
        var reference = parent.collection("messages").document(id);
        reference.create(Map.of("text", id, "senderId", owner, "senderName", "Owner", "createdAt", createdAt))
                .get(10, TimeUnit.SECONDS);
        return reference;
    }

    private DocumentReference createHousehold(String name) {
        return firestore.collection("households").document(households.create(name, owner).id());
    }

    private void deleteHousehold(DocumentReference household) throws Exception {
        if (household == null) return;
        for (var invitation : firestore.collection("householdInvitations").whereEqualTo("householdId", household.getId())
                .get().get(10, TimeUnit.SECONDS).getDocuments()) {
            invitation.getReference().delete().get(10, TimeUnit.SECONDS);
        }
        firestore.recursiveDelete(household).get(10, TimeUnit.SECONDS);
    }
}
