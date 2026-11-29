package edu.group17.roommates.payment;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.jayway.jsonpath.JsonPath;
import edu.group17.roommates.household.HouseholdService;
import edu.group17.roommates.invitation.InvitationService;
import edu.group17.roommates.notification.PaymentNotification;
import edu.group17.roommates.notification.PaymentNotificationObserver;
import edu.group17.roommates.notification.PaymentSucceeded;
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
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import static edu.group17.roommates.payment.PaymentStatus.FAILED;
import static edu.group17.roommates.payment.PaymentStatus.SUCCEEDED;
import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses"})
@AutoConfigureMockMvc
@Import({TestIdentityConfiguration.class, PaymentRequestPaymentIntegrationTest.ObserverConfiguration.class})
class PaymentRequestPaymentIntegrationTest {
    @Autowired Firestore firestore;
    @Autowired HouseholdService households;
    @Autowired InvitationService invitations;
    @Autowired MockMvc mvc;
    @Autowired RecordingObserver recordingObserver;
    @Autowired ThrowingObserver throwingObserver;

    private final String creditor = "payment-creditor/" + UUID.randomUUID();
    private final String debtor = "payment-debtor/" + UUID.randomUUID();
    private final String outsider = "payment-outsider/" + UUID.randomUUID();
    private DocumentReference home;
    private DocumentReference otherHome;

    @BeforeEach
    void createHousehold() {
        recordingObserver.payments.clear();
        throwingObserver.enabled = false;
        throwingObserver.failures.set(0);
        home = createHome(creditor);
        joinAsDebtor(home, creditor);
    }

    @AfterEach
    void cleanUp() throws Exception {
        deleteHome(home);
        deleteHome(otherHome);
    }

    @Test
    void recordsOneSettlementAndReturnsTheOriginalReceiptOnReplay() throws Exception {
        var request = outstandingRequest();
        assertDebt(500);

        String receipt = pay(home, request, debtor, "success-key", SUCCEEDED)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.requestId").value(request.getId()))
                .andExpect(jsonPath("$.debtorId").value(debtor))
                .andExpect(jsonPath("$.creditorId").value(creditor))
                .andExpect(jsonPath("$.currency").value("USD"))
                .andExpect(jsonPath("$.amountCents").value(500))
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.gatewayReference").isNotEmpty())
                .andExpect(jsonPath("$.settlementId").value("payment-request-" + request.getId()))
                .andReturn().getResponse().getContentAsString();

        assertEquals(1, recordingObserver.payments.size());
        var observed = recordingObserver.payments.element();
        String attemptId = JsonPath.read(receipt, "$.id");
        assertEquals(new PaymentSucceeded(home.getId(), request.getId(), debtor, creditor, "USD", 500,
                attemptId, "payment-request-" + request.getId()), observed.event());
        assertEquals("payment-succeeded:" + home.getId() + ":" + request.getId(), observed.event().eventId());
        assertEquals("PAID", observed.requestStatus());
        assertEquals("SUCCEEDED", observed.attemptStatus());
        assertTrue(observed.settlementExists());

        pay(home, request, debtor, "success-key", SUCCEEDED)
                .andExpect(status().isOk()).andExpect(content().json(receipt));
        pay(home, request, debtor, "fresh-key", SUCCEEDED).andExpect(status().isConflict());
        assertEquals(1, recordingObserver.payments.size());
        assertRequestStatus(request, "PAID");
        assertNoDebt();
        assertPaymentWrites(1, 1);
    }

    @Test
    void recordsFailureWithoutSettlingAndAllowsANewAttempt() throws Exception {
        var request = outstandingRequest();

        String receipt = pay(home, request, debtor, "decline-key", FAILED)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.settlementId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        pay(home, request, debtor, "decline-key", FAILED)
                .andExpect(status().isOk()).andExpect(content().json(receipt));

        assertTrue(recordingObserver.payments.isEmpty());
        assertRequestStatus(request, "OUTSTANDING");
        assertDebt(500);
        assertPaymentWrites(1, 0);
        var failedAttempt = home.collection("paymentAttempts").get().get(10, TimeUnit.SECONDS)
                .getDocuments().getFirst();
        assertEquals("FAILED", failedAttempt.getString("status"));

        pay(home, request, debtor, "retry-key", SUCCEEDED)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));
        pay(home, request, debtor, "decline-key", FAILED)
                .andExpect(status().isOk()).andExpect(content().json(receipt));
        assertEquals(1, recordingObserver.payments.size());
        assertRequestStatus(request, "PAID");
        assertNoDebt();
        assertPaymentWrites(2, 1);
    }

    @Test
    void rejectsKeyReuseForADifferentScenarioOrRequest() throws Exception {
        var first = outstandingRequest();
        var second = outstandingRequest();

        pay(home, first, debtor, "shared-key", FAILED).andExpect(status().isOk());
        pay(home, first, debtor, "shared-key", SUCCEEDED).andExpect(status().isConflict());
        pay(home, second, debtor, "shared-key", FAILED).andExpect(status().isConflict());

        assertRequestStatus(first, "OUTSTANDING");
        assertRequestStatus(second, "OUTSTANDING");
        assertDebt(1000);
        assertPaymentWrites(1, 0);
    }

    @Test
    void rejectsMalformedIdempotencyKeysWithoutRecordingAnAttempt() throws Exception {
        var request = outstandingRequest();

        for (String key : List.of("contains whitespace", "contains/a/slash", "a".repeat(129))) {
            pay(home, request, debtor, key, SUCCEEDED).andExpect(status().isBadRequest());
        }

        assertRequestStatus(request, "OUTSTANDING");
        assertDebt(500);
        assertPaymentWrites(0, 0);
    }

    @Test
    void concurrentPaymentsWithDifferentKeysSettleOnlyOnce() throws Exception {
        var request = outstandingRequest();

        assertEquals(List.of(200, 409), concurrentPayments(request, "first-key", "second-key"));

        assertEquals(1, recordingObserver.payments.size());
        assertRequestStatus(request, "PAID");
        assertNoDebt();
        assertPaymentWrites(1, 1);
    }

    @Test
    void concurrentReplaysWithTheSameKeySettleOnlyOnce() throws Exception {
        var request = outstandingRequest();

        assertEquals(List.of(200, 200), concurrentPayments(request, "same-key", "same-key"));

        assertEquals(1, recordingObserver.payments.size());
        assertRequestStatus(request, "PAID");
        assertNoDebt();
        assertPaymentWrites(1, 1);
    }

    @Test
    void rejectsCreditorsNonmembersAndRequestsFromAnotherHousehold() throws Exception {
        var request = outstandingRequest();
        otherHome = createHome(outsider);
        joinAsDebtor(otherHome, outsider);

        pay(home, request, creditor, "creditor-key", SUCCEEDED).andExpect(status().isForbidden());
        pay(home, request, outsider, "outsider-key", SUCCEEDED).andExpect(status().isNotFound());
        pay(otherHome, request, debtor, "wrong-home-key", SUCCEEDED).andExpect(status().isNotFound());

        assertRequestStatus(request, "OUTSTANDING");
        assertDebt(500);
        assertPaymentWrites(0, 0);
        assertEquals(0, collectionSize(otherHome, "paymentAttempts"));
        assertEquals(0, collectionSize(otherHome, "settlements"));
    }

    @Test
    void preventsDuplicateSettlementWhenTheBalanceWasAlreadyPaidDirectly() throws Exception {
        var request = outstandingRequest();
        mvc.perform(post("/api/households/{householdId}/settlements", home.getId())
                        .header("Authorization", "Bearer " + token(debtor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"toUid":"%s","currency":"USD","amountCents":500,"requestId":"%s"}
                                """.formatted(creditor, UUID.randomUUID())))
                .andExpect(status().isCreated());

        pay(home, request, debtor, "stale-key", SUCCEEDED).andExpect(status().isConflict());

        assertRequestStatus(request, "OUTSTANDING");
        assertNoDebt();
        assertPaymentWrites(0, 1);
    }

    @Test
    void dispatchesNothingWhenThePaymentTransactionRollsBack() throws Exception {
        var request = outstandingRequest();
        addExpense();
        // Keep enough debt to reach commit, where the duplicate settlement ID rejects the whole transaction.
        var settlement = home.collection("settlements").document("payment-request-" + request.getId());
        settlement.create(Map.of("householdId", home.getId(), "fromUid", debtor, "toUid", creditor,
                "currency", "USD", "amountCents", 500, "createdAt", FieldValue.serverTimestamp()))
                .get(10, TimeUnit.SECONDS);
        assertDebt(500);

        pay(home, request, debtor, "rollback-key", SUCCEEDED).andExpect(status().isServiceUnavailable());

        assertTrue(recordingObserver.payments.isEmpty());
        assertRequestStatus(request, "OUTSTANDING");
        assertDebt(500);
        assertPaymentWrites(0, 1);
    }

    @Test
    void observerFailureLeavesPaymentCommittedAndAllowsTheNextObserverToRun() throws Exception {
        var request = outstandingRequest();
        throwingObserver.enabled = true;

        pay(home, request, debtor, "observer-failure-key", SUCCEEDED)
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUCCEEDED"));

        assertEquals(1, throwingObserver.failures.get());
        assertEquals(1, recordingObserver.payments.size());
        assertEquals(1, recordingObserver.payments.element().earlierObserverFailures());
        assertRequestStatus(request, "PAID");
        assertNoDebt();
        assertPaymentWrites(1, 1);
    }

    private ResultActions pay(DocumentReference household, DocumentReference request, String caller,
                              String key, PaymentStatus scenario) throws Exception {
        return mvc.perform(post("/api/households/{householdId}/payment-requests/{requestId}/pay",
                        household.getId(), request.getId())
                .header("Authorization", "Bearer " + token(caller))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"scenario":"%s"}
                        """.formatted(scenario.name())));
    }

    private List<Integer> concurrentPayments(DocumentReference request, String firstKey, String secondKey)
            throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var results = List.of(firstKey, secondKey).stream().map(key -> workers.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS), "Payment workers were not released");
                return pay(home, request, debtor, key, SUCCEEDED).andReturn().getResponse().getStatus();
            })).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Payment workers did not start");
            start.countDown();
            return List.of(results.getFirst().get(30, TimeUnit.SECONDS), results.getLast().get(30, TimeUnit.SECONDS))
                    .stream().sorted().toList();
        }
    }

    private DocumentReference outstandingRequest() throws Exception {
        String expenseId = addExpense();
        // Seed the request so the payment path can be exercised independently of request creation.
        var request = home.collection("paymentRequests").document(UUID.randomUUID().toString());
        request.create(Map.of("householdId", home.getId(), "expenseId", expenseId,
                "debtorId", debtor, "creditorId", creditor, "amountCents", 500L,
                "currency", "USD", "status", "OUTSTANDING")).get(10, TimeUnit.SECONDS);
        return request;
    }

    private String addExpense() throws Exception {
        var expense = mvc.perform(post("/api/households/{householdId}/expenses", home.getId())
                        .header("Authorization", "Bearer " + token(creditor))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Groceries","amountCents":1000,"currency":"USD",
                                 "payerId":"%s","participantIds":["%s","%s"],
                                 "expenseDate":"2026-11-23","category":"GROCERIES","splitType":"EQUAL"}
                                """.formatted(creditor, creditor, debtor)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(expense, "$.id");
    }

    private void assertRequestStatus(DocumentReference request, String expected) throws Exception {
        assertEquals(expected, request.get().get(10, TimeUnit.SECONDS).getString("status"));
    }

    private void assertDebt(int amountCents) throws Exception {
        balances().andExpect(jsonPath("$.debts.length()").value(1))
                .andExpect(jsonPath("$.debts[0].debtorId").value(debtor))
                .andExpect(jsonPath("$.debts[0].creditorId").value(creditor))
                .andExpect(jsonPath("$.debts[0].amountCents").value(amountCents));
    }

    private void assertNoDebt() throws Exception {
        balances().andExpect(jsonPath("$.debts").isEmpty());
    }

    private ResultActions balances() throws Exception {
        return mvc.perform(get("/api/households/{householdId}/balances", home.getId())
                        .header("Authorization", "Bearer " + token(debtor)))
                .andExpect(status().isOk());
    }

    private void assertPaymentWrites(int attempts, int settlements) throws Exception {
        assertEquals(attempts, collectionSize(home, "paymentAttempts"));
        assertEquals(settlements, collectionSize(home, "settlements"));
    }

    private int collectionSize(DocumentReference household, String collection) throws Exception {
        return household.collection(collection).get().get(10, TimeUnit.SECONDS).size();
    }

    private DocumentReference createHome(String owner) {
        var household = households.create("Payment test household", owner);
        return firestore.collection("households").document(household.id());
    }

    private void joinAsDebtor(DocumentReference household, String owner) {
        invitations.redeem(invitations.create(household.getId(), owner).code(), debtor);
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
        @Order(1)
        ThrowingObserver throwingObserver() {
            return new ThrowingObserver();
        }

        @Bean
        @Order(2)
        RecordingObserver recordingObserver(Firestore firestore, ThrowingObserver throwingObserver) {
            return new RecordingObserver(firestore, throwingObserver);
        }
    }

    private static final class ThrowingObserver implements PaymentNotificationObserver {
        private final AtomicInteger failures = new AtomicInteger();
        private volatile boolean enabled;

        @Override
        public void onPaymentNotification(PaymentNotification event) {
            if (enabled && event instanceof PaymentSucceeded) {
                failures.incrementAndGet();
                throw new IllegalStateException("Test observer failure");
            }
        }
    }

    private record ObservedPayment(PaymentSucceeded event, String requestStatus, String attemptStatus,
                                   boolean settlementExists, int earlierObserverFailures) {}

    private record RecordingObserver(Firestore firestore, ThrowingObserver throwingObserver,
                                     ConcurrentLinkedQueue<ObservedPayment> payments)
            implements PaymentNotificationObserver {
        private RecordingObserver(Firestore firestore, ThrowingObserver throwingObserver) {
            this(firestore, throwingObserver, new ConcurrentLinkedQueue<>());
        }

        @Override
        public void onPaymentNotification(PaymentNotification event) {
            if (!(event instanceof PaymentSucceeded payment)) return;
            var household = firestore.collection("households").document(payment.householdId());
            try {
                var request = household.collection("paymentRequests").document(payment.requestId())
                        .get().get(10, TimeUnit.SECONDS);
                var attempt = household.collection("paymentAttempts").document(payment.attemptId())
                        .get().get(10, TimeUnit.SECONDS);
                var settlement = household.collection("settlements").document(payment.settlementId())
                        .get().get(10, TimeUnit.SECONDS);
                payments.add(new ObservedPayment(payment, request.getString("status"), attempt.getString("status"),
                        settlement.exists(), throwingObserver.failures.get()));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            } catch (ExecutionException | TimeoutException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }
}
