package edu.group17.roommates.payment;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.jayway.jsonpath.JsonPath;
import edu.group17.roommates.balance.SettlementService;
import edu.group17.roommates.household.HouseholdService;
import edu.group17.roommates.invitation.InvitationService;
import edu.group17.roommates.notification.PaymentNotification;
import edu.group17.roommates.notification.PaymentNotificationObserver;
import edu.group17.roommates.notification.PaymentRequestCreated;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses"})
@AutoConfigureMockMvc
@Import({TestIdentityConfiguration.class, PaymentRequestApiIntegrationTest.ObserverConfiguration.class})
class PaymentRequestApiIntegrationTest {
    private static final String REQUESTS = "/api/households/%s/payment-requests";

    @Autowired Firestore firestore;
    @Autowired HouseholdService households;
    @Autowired InvitationService invitations;
    @Autowired SettlementService settlements;
    @Autowired MockMvc mvc;
    @Autowired CreationRecorder recorder;

    // Slashes exercise the Base64 share document IDs used for real Firebase UIDs.
    private final String creditor = "request-creditor/" + UUID.randomUUID();
    private final String debtor = "request-debtor/" + UUID.randomUUID();
    private final String roommate = "request-roommate/" + UUID.randomUUID();
    private final String outsider = "request-outsider/" + UUID.randomUUID();
    private DocumentReference home;
    private DocumentReference otherHome;
    private String groceries;

    @BeforeEach
    void setUp() throws Exception {
        recorder.events.clear();
        home = createHome("Payment request household", creditor);
        invitations.redeem(invitations.create(home.getId(), creditor).code(), debtor);
        invitations.redeem(invitations.create(home.getId(), creditor).code(), roommate);
        otherHome = createHome("Other household", outsider);
        // 3000 cents split equally gives each participant a 1000-cent share owed to the creditor.
        groceries = createExpense(home, creditor, "Groceries", 3000, creditor, debtor, roommate);
    }

    @AfterEach
    void cleanUp() throws Exception {
        deleteHome(home);
        deleteHome(otherHome);
    }

    @Test
    void creditorCreatesRequestFromTheStoredShareAndBothPartiesCanReadIt() throws Exception {
        String dueDate = today().plusDays(14).toString();
        String body = """
                {"expenseId":"%s","debtorId":"%s","dueDate":"%s",
                 "creditorId":"%s","amountCents":1,"currency":"EUR","status":"PAID"}
                """.formatted(groceries, debtor, dueDate, roommate);
        String created = create(home, creditor, body).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();

        String id = JsonPath.read(created, "$.id");
        assertEquals(PaymentRequestService.requestId(groceries, debtor), id);
        assertRequest(created, debtor, 1000, dueDate);
        assertNotNull(JsonPath.read(created, "$.createdAt"));

        var stored = home.collection(PaymentFirestore.REQUESTS).document(id).get().get(10, TimeUnit.SECONDS);
        assertEquals(creditor, stored.getString("creditorId"));
        assertEquals(1000L, stored.getLong("amountCents"));
        assertEquals("USD", stored.getString("currency"));
        assertEquals("OUTSTANDING", stored.getString("status"));
        assertEquals(dueDate, stored.getString("dueDate"));

        for (String party : List.of(creditor, debtor)) {
            String detail = read(home, party, id).andExpect(status().isOk()).andReturn()
                    .getResponse().getContentAsString();
            assertRequest(detail, debtor, 1000, dueDate);
            list(home, party).andExpect(status().isOk())
                    .andExpect(jsonPath("$.items.length()").value(1))
                    .andExpect(jsonPath("$.items[0].id").value(id));
        }
        assertEquals(1, recorder.events.size());
        assertEquals(new PaymentRequestCreated(home.getId(), id, groceries, debtor, creditor, "USD", 1000,
                LocalDate.parse(dueDate)), recorder.events.getFirst());
    }

    @Test
    void acceptsAnOmittedOrTodayDueDateAndRejectsPastOrInvalidDates() throws Exception {
        create(home, creditor, body(groceries, debtor, null)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.dueDate").value(org.hamcrest.Matchers.nullValue()));
        create(home, creditor, body(groceries, roommate, today().toString())).andExpect(status().isCreated())
                .andExpect(jsonPath("$.dueDate").value(today().toString()));

        String rent = createExpense(home, creditor, "Rent", 2000, creditor, debtor);
        for (String invalid : List.of(today().minusDays(2).toString(), "2027-02-30", "2027-1-05",
                today().plusYears(6).toString())) {
            create(home, creditor, body(rent, debtor, invalid)).andExpect(status().isBadRequest());
        }
        assertRequestCount(2);
    }

    @Test
    void rejectsSelfRequestsNonPayersNonParticipantsAndUnknownExpenses() throws Exception {
        create(home, creditor, body(groceries, creditor, null)).andExpect(status().isBadRequest());
        // Only the payer is owed: another participant cannot request someone else's share.
        create(home, roommate, body(groceries, debtor, null)).andExpect(status().isForbidden());
        create(home, debtor, body(groceries, roommate, null)).andExpect(status().isForbidden());

        String rent = createExpense(home, creditor, "Rent", 2000, creditor, debtor);
        create(home, creditor, body(rent, roommate, null)).andExpect(status().isNotFound());
        create(home, creditor, body(groceries, outsider, null)).andExpect(status().isNotFound());
        create(home, creditor, body("missing-expense", debtor, null)).andExpect(status().isNotFound());

        assertRequestCount(0);
        assertTrue(recorder.events.isEmpty());
    }

    @Test
    void preventsDuplicateActiveRequestsAndRejectsSharesSettledByPayment() throws Exception {
        String id = createdId(create(home, creditor, body(groceries, debtor, null)));
        create(home, creditor, body(groceries, debtor, today().plusDays(3).toString()))
                .andExpect(status().isConflict());
        assertRequestCount(1);

        mvc.perform(post(REQUESTS.formatted(home.getId()) + "/" + id + "/pay")
                        .header("Authorization", "Bearer " + token(debtor))
                        .header("Idempotency-Key", "settle-groceries")
                        .contentType("application/json").content("{\"scenario\":\"SUCCEEDED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));

        read(home, debtor, id).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.paidAt").isNotEmpty());
        create(home, creditor, body(groceries, debtor, null)).andExpect(status().isBadRequest());
        assertRequestCount(1);
        assertEquals(1, recorder.events.size());
    }

    @Test
    void rejectsSharesAlreadySettledOutsideARequest() throws Exception {
        settlements.record(home.getId(), roommate, creditor, "USD", 1000, "manual-settlement");

        create(home, creditor, body(groceries, roommate, null)).andExpect(status().isBadRequest());
        create(home, creditor, body(groceries, debtor, null)).andExpect(status().isCreated());
        assertRequestCount(1);
    }

    @Test
    void concurrentSubmissionsForTheSameShareCreateExactlyOneRequest() throws Exception {
        int submissions = 6;
        var start = new CountDownLatch(1);
        var statuses = new ArrayList<Integer>();
        try (var workers = Executors.newFixedThreadPool(submissions)) {
            var futures = new ArrayList<Future<Integer>>();
            for (int i = 0; i < submissions; i++) {
                futures.add(workers.submit(() -> {
                    start.await();
                    return create(home, creditor, body(groceries, debtor, null)).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (var future : futures) statuses.add(future.get(60, TimeUnit.SECONDS));
        }

        assertEquals(1, statuses.stream().filter(code -> code == 201).count(), statuses.toString());
        assertEquals(submissions - 1, statuses.stream().filter(code -> code == 409).count(), statuses.toString());
        assertRequestCount(1);
        assertEquals(1, recorder.events.size());
    }

    @Test
    void hidesRequestsFromOtherHouseholdsNonMembersAndUninvolvedRoommates() throws Exception {
        String id = createdId(create(home, creditor, body(groceries, debtor, null)));
        String foreignExpense = createExpense(otherHome, outsider, "Foreign", 500, outsider);

        read(home, roommate, id).andExpect(status().isNotFound());
        list(home, roommate).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));

        read(home, outsider, id).andExpect(status().isNotFound());
        list(home, outsider).andExpect(status().isNotFound());
        create(home, outsider, body(groceries, debtor, null)).andExpect(status().isNotFound());

        // The same request and expense IDs under a household path they don't belong to are not found.
        read(otherHome, outsider, id).andExpect(status().isNotFound());
        read(otherHome, creditor, id).andExpect(status().isNotFound());
        list(otherHome, creditor).andExpect(status().isNotFound());
        create(home, creditor, body(foreignExpense, debtor, null)).andExpect(status().isNotFound());
        create(otherHome, creditor, body(groceries, debtor, null)).andExpect(status().isNotFound());
        assertRequestCount(1);
    }

    private ResultActions create(DocumentReference household, String uid, String body) throws Exception {
        return mvc.perform(post(REQUESTS.formatted(household.getId()))
                .header("Authorization", "Bearer " + token(uid))
                .contentType("application/json").content(body));
    }

    private ResultActions list(DocumentReference household, String uid) throws Exception {
        return mvc.perform(get(REQUESTS.formatted(household.getId())).header("Authorization", "Bearer " + token(uid)));
    }

    private ResultActions read(DocumentReference household, String uid, String id) throws Exception {
        return mvc.perform(get(REQUESTS.formatted(household.getId()) + "/" + id)
                .header("Authorization", "Bearer " + token(uid)));
    }

    private static String createdId(ResultActions result) throws Exception {
        return JsonPath.read(result.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(),
                "$.id");
    }

    private void assertRequest(String json, String debtorId, long amountCents, String dueDate) {
        assertEquals(home.getId(), JsonPath.read(json, "$.householdId"));
        assertEquals(groceries, JsonPath.read(json, "$.expenseId"));
        assertEquals("Groceries", JsonPath.read(json, "$.expenseDescription"));
        assertEquals(creditor, JsonPath.read(json, "$.creditorId"));
        assertEquals(debtorId, JsonPath.read(json, "$.debtorId"));
        assertEquals(amountCents, ((Number) JsonPath.read(json, "$.amountCents")).longValue());
        assertEquals("USD", JsonPath.read(json, "$.currency"));
        assertEquals(dueDate, JsonPath.read(json, "$.dueDate"));
        assertEquals("OUTSTANDING", JsonPath.read(json, "$.status"));
    }

    private void assertRequestCount(int expected) throws Exception {
        assertEquals(expected, home.collection(PaymentFirestore.REQUESTS).get().get(10, TimeUnit.SECONDS).size());
    }

    private static String body(String expenseId, String debtorId, String dueDate) {
        return dueDate == null
                ? "{\"expenseId\":\"%s\",\"debtorId\":\"%s\"}".formatted(expenseId, debtorId)
                : "{\"expenseId\":\"%s\",\"debtorId\":\"%s\",\"dueDate\":\"%s\"}".formatted(expenseId, debtorId, dueDate);
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private String createExpense(DocumentReference household, String payer, String description, long amountCents,
                                 String... participants) throws Exception {
        var participantJson = String.join(",", java.util.Arrays.stream(participants).map(id -> "\"" + id + "\"").toList());
        var result = mvc.perform(post("/api/households/" + household.getId() + "/expenses")
                        .header("Authorization", "Bearer " + token(payer))
                        .contentType("application/json")
                        .content("""
                                {"description":"%s","amountCents":%d,"currency":"USD","payerId":"%s",
                                 "participantIds":[%s],"expenseDate":"2026-11-20","category":"GROCERIES",
                                 "splitType":"EQUAL"}
                                """.formatted(description, amountCents, payer, participantJson)))
                .andExpect(status().isCreated()).andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    private DocumentReference createHome(String name, String owner) {
        return firestore.collection("households").document(households.create(name, owner).id());
    }

    private void deleteHome(DocumentReference household) throws Exception {
        if (household == null) return;
        for (var invitation : firestore.collection("householdInvitations").whereEqualTo("householdId", household.getId())
                .get().get(10, TimeUnit.SECONDS).getDocuments()) {
            invitation.getReference().delete().get(10, TimeUnit.SECONDS);
        }
        firestore.recursiveDelete(household).get(10, TimeUnit.SECONDS);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ObserverConfiguration {
        @Bean
        CreationRecorder paymentRequestCreationRecorder() {
            return new CreationRecorder();
        }
    }

    static class CreationRecorder implements PaymentNotificationObserver {
        final List<PaymentRequestCreated> events = new CopyOnWriteArrayList<>();

        @Override
        public void onPaymentNotification(PaymentNotification event) {
            if (event instanceof PaymentRequestCreated created) events.add(created);
        }
    }
}
