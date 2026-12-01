package edu.group17.roommates.payment;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.jayway.jsonpath.JsonPath;
import edu.group17.roommates.account.UserProfileStore;
import edu.group17.roommates.email.EmailMessage;
import edu.group17.roommates.email.EmailProvider;
import edu.group17.roommates.email.EmailSendResult;
import edu.group17.roommates.household.HouseholdService;
import edu.group17.roommates.invitation.InvitationService;
import edu.group17.roommates.notification.PaymentNotifications;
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
import org.springframework.context.annotation.Primary;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static edu.group17.roommates.email.EmailSendResult.DELIVERY_UNCONFIRMED;
import static edu.group17.roommates.email.EmailSendResult.REJECTED;
import static edu.group17.roommates.email.EmailSendResult.SIMULATED;
import static edu.group17.roommates.email.EmailSendResult.UNAVAILABLE;
import static edu.group17.roommates.support.TestIdentityConfiguration.token;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses"})
@AutoConfigureMockMvc
@Import({TestIdentityConfiguration.class, ReminderIntegrationTest.EmailConfiguration.class})
class ReminderIntegrationTest {
    private static final String REMIND = "/api/households/{householdId}/payment-requests/{requestId}/reminders";
    private static final String CREDITOR_EMAIL = "creditor@example.test";
    private static final String DEBTOR_EMAIL = "debtor@example.test";

    @Autowired Firestore firestore;
    @Autowired HouseholdService households;
    @Autowired InvitationService invitations;
    @Autowired MockMvc mvc;
    @Autowired TestEmailProvider email;
    @Autowired ReminderStore reminders;
    @Autowired PaymentNotifications notifications;

    private final String creditor = "reminder-creditor/" + UUID.randomUUID();
    private final String debtor = "reminder-debtor/" + UUID.randomUUID();
    private final String outsider = "reminder-outsider/" + UUID.randomUUID();
    private DocumentReference home;
    private DocumentReference otherHome;
    private DocumentReference request;

    @BeforeEach
    void setUp() throws Exception {
        email.messages.clear();
        email.result = SIMULATED;
        email.pause = null;
        home = createHome();
        invitations.redeem(invitations.create(home.getId(), creditor).code(), debtor);
        profile(creditor).create(Map.of("uid", creditor, "username", "Creditor", "verifiedEmail", CREDITOR_EMAIL))
                .get(10, TimeUnit.SECONDS);
        profile(debtor).create(Map.of("uid", debtor, "username", "Debtor", "verifiedEmail", DEBTOR_EMAIL))
                .get(10, TimeUnit.SECONDS);
        request = home.collection(PaymentFirestore.REQUESTS).document(UUID.randomUUID().toString());
        // Issue #19 supplies the future request API. Start with its persisted resource here.
        request.create(Map.of("householdId", home.getId(), "debtorId", debtor, "creditorId", creditor,
                "amountCents", 1250L, "currency", "USD", "status", "OUTSTANDING", "expenseId", "rent",
                "expenseDescription", "Rent contribution")).get(10, TimeUnit.SECONDS);
    }

    @AfterEach
    void cleanUp() throws Exception {
        if (email.pause != null) email.pause.release().countDown();
        deleteHome(home);
        deleteHome(otherHome);
        profile(creditor).delete().get(10, TimeUnit.SECONDS);
        profile(debtor).delete().get(10, TimeUnit.SECONDS);
    }

    @Test
    void confirmsTheCommittedReminderForTheCreditorAndReplaysItsReceipt() throws Exception {
        String receipt = terminal("first-reminder", SIMULATED, false);
        assertFalse(receipt.contains(CREDITOR_EMAIL));
        assertFalse(receipt.contains(DEBTOR_EMAIL));

        remind(home, creditor, "first-reminder").andExpect(status().isOk()).andExpect(content().json(receipt));

        assertEquals(1, email.messages.size());
        var sent = email.messages.getFirst();
        assertEquals(creditor, sent.senderUid());
        assertEquals(CREDITOR_EMAIL, sent.senderAddress());
        assertEquals(DEBTOR_EMAIL, sent.recipientAddress());
        assertFalse(sent.subject().isBlank());
        assertFalse(sent.body().isBlank());

        assertFinishedAttempt(JsonPath.read(receipt, "$.id"), SIMULATED);
        assertEquals(1, attemptCount());
        assertRequestStatus("OUTSTANDING");
    }

    @Test
    void rejectsDebtorOutsiderAndResourceFromAnotherHousehold() throws Exception {
        otherHome = createHome();

        remind(home, debtor, "wrong-caller").andExpect(status().isForbidden());
        remind(home, outsider, "outsider").andExpect(status().isNotFound());
        remind(otherHome, creditor, "wrong-household").andExpect(status().isNotFound());

        assertNoDispatch();
    }

    @Test
    void allowsOnlyExistingReceiptReplayOnceRequestIsPaid() throws Exception {
        String receipt = terminal("before-payment", SIMULATED, false);
        request.update("status", "PAID").get(10, TimeUnit.SECONDS);

        remind(home, creditor, "before-payment").andExpect(status().isOk()).andExpect(content().json(receipt));
        remind(home, creditor, "after-payment").andExpect(status().isConflict());

        assertEquals(1, email.messages.size());
        assertEquals(1, attemptCount());
        assertRequestStatus("PAID");
    }

    @Test
    void skipsDispatchWhenTheRequestIsPaidAfterTheClaim() throws Exception {
        var claim = reminders.claim(home.getId(), request.getId(), creditor, "delayed-dispatch");
        assertNotNull(claim.event());
        assertTrue(claim.receipt().pending());
        request.update("status", "PAID").get(10, TimeUnit.SECONDS);

        notifications.publish(claim.event());

        String receipt = terminal("delayed-dispatch", REJECTED, false);
        assertEquals(claim.receipt().id(), JsonPath.<String>read(receipt, "$.id"));
        assertTrue(email.messages.isEmpty());
        assertEquals(1, attemptCount());
        assertFinishedAttempt(claim.receipt().id(), REJECTED);
        assertRequestStatus("PAID");
    }

    @Test
    void rejectsMissingOrMalformedVerifiedAddressesWithoutClaiming() throws Exception {
        profile(debtor).update("verifiedEmail", FieldValue.delete()).get(10, TimeUnit.SECONDS);
        remind(home, creditor, "missing-recipient").andExpect(status().isUnprocessableContent());

        profile(debtor).update("verifiedEmail", DEBTOR_EMAIL + ", other@example.test").get(10, TimeUnit.SECONDS);
        remind(home, creditor, "invalid-recipient").andExpect(status().isUnprocessableContent());

        profile(debtor).update("verifiedEmail", DEBTOR_EMAIL).get(10, TimeUnit.SECONDS);
        profile(creditor).update("verifiedEmail", FieldValue.delete()).get(10, TimeUnit.SECONDS);
        remind(home, creditor, "missing-sender").andExpect(status().isUnprocessableContent());

        assertNoDispatch();
    }

    @Test
    void parallelSameKeySeesCommittedDispatchAndDoesNotSendAgain() throws Exception {
        var pause = new SendPause(new CountDownLatch(1), new CountDownLatch(1));
        email.pause = pause;
        try (var worker = Executors.newSingleThreadExecutor()) {
            var first = worker.submit(() -> terminal("concurrent-key", SIMULATED, false));
            try {
                assertTrue(pause.started().await(10, TimeUnit.SECONDS), "The first email send did not start");
                var attempts = request.collection("reminderAttempts").get().get(10, TimeUnit.SECONDS);
                assertEquals(1, attempts.size());
                var claimed = attempts.getDocuments().getFirst();
                assertEquals("DISPATCHING", claimed.getString("state"));
                assertEquals(creditor, claimed.getString("requestedBy"));
                assertNotNull(claimed.getTimestamp("createdAt"));
                assertNull(claimed.getString("result"));

                remind(home, creditor, "concurrent-key")
                        .andExpect(status().isAccepted())
                        .andExpect(jsonPath("$.id").value(claimed.getId()))
                        .andExpect(jsonPath("$.pending").value(true))
                        .andExpect(jsonPath("$.result").doesNotExist())
                        .andExpect(jsonPath("$.retryable").value(false));
                assertEquals(1, email.messages.size());
            } finally {
                pause.release().countDown();
            }

            String receipt = first.get(20, TimeUnit.SECONDS);
            remind(home, creditor, "concurrent-key").andExpect(status().isOk()).andExpect(content().json(receipt));
            assertFinishedAttempt(JsonPath.read(receipt, "$.id"), SIMULATED);
            assertEquals(1, email.messages.size());
            assertEquals(1, attemptCount());
        }
    }

    @Test
    void confirmedFailureIsRetryableWithAFreshKeyWhileTheDebtRemainsOutstanding() throws Exception {
        email.result = UNAVAILABLE;
        String failed = terminal("original-key", UNAVAILABLE, true);
        assertFinishedAttempt(JsonPath.read(failed, "$.id"), UNAVAILABLE);

        email.result = SIMULATED;
        remind(home, creditor, "original-key").andExpect(status().isOk()).andExpect(content().json(failed));
        assertEquals(1, email.messages.size());
        assertRequestStatus("OUTSTANDING");

        String resent = terminal("fresh-key", SIMULATED, false);
        assertFinishedAttempt(JsonPath.read(resent, "$.id"), SIMULATED);
        assertEquals(2, email.messages.size());
        assertEquals(2, attemptCount());
        assertRequestStatus("OUTSTANDING");
    }

    @Test
    void unconfirmedDeliveryIsRecordedWithoutResendingOnReplay() throws Exception {
        email.result = DELIVERY_UNCONFIRMED;
        String uncertain = terminal("uncertain-key", DELIVERY_UNCONFIRMED, false);
        assertFinishedAttempt(JsonPath.read(uncertain, "$.id"), DELIVERY_UNCONFIRMED);

        email.result = SIMULATED;
        remind(home, creditor, "uncertain-key").andExpect(status().isOk()).andExpect(content().json(uncertain));

        assertEquals(1, email.messages.size());
        assertEquals(1, attemptCount());
        assertRequestStatus("OUTSTANDING");
    }

    private ResultActions remind(DocumentReference household, String caller, String key) throws Exception {
        return mvc.perform(post(REMIND, household.getId(), request.getId())
                .header("Authorization", "Bearer " + token(caller))
                .header("Idempotency-Key", key));
    }

    private String terminal(String key, EmailSendResult result, boolean retryable) throws Exception {
        return remind(home, creditor, key)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.requestId").value(request.getId()))
                .andExpect(jsonPath("$.pending").value(false))
                .andExpect(jsonPath("$.result").value(result.name()))
                .andExpect(jsonPath("$.retryable").value(retryable))
                .andReturn().getResponse().getContentAsString();
    }

    private void assertFinishedAttempt(String id, EmailSendResult result) throws Exception {
        var saved = request.collection("reminderAttempts").document(id).get().get(10, TimeUnit.SECONDS);
        assertEquals(creditor, saved.getString("requestedBy"));
        assertEquals("FINISHED", saved.getString("state"));
        assertEquals(result.name(), saved.getString("result"));
        assertNotNull(saved.getTimestamp("createdAt"));
        assertNotNull(saved.getTimestamp("completedAt"));
    }

    private void assertNoDispatch() throws Exception {
        assertTrue(email.messages.isEmpty());
        assertEquals(0, attemptCount());
    }

    private int attemptCount() throws Exception {
        return request.collection("reminderAttempts").get().get(10, TimeUnit.SECONDS).size();
    }

    private void assertRequestStatus(String expected) throws Exception {
        assertEquals(expected, request.get().get(10, TimeUnit.SECONDS).getString("status"));
    }

    private DocumentReference profile(String user) {
        return firestore.collection("userProfiles").document(UserProfileStore.documentId(user));
    }

    private DocumentReference createHome() {
        var created = households.create("Reminder integration household", creditor);
        return firestore.collection("households").document(created.id());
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
    static class EmailConfiguration {
        @Bean
        @Primary
        TestEmailProvider testReminderEmailProvider() {
            return new TestEmailProvider();
        }
    }

    private record SendPause(CountDownLatch started, CountDownLatch release) {}

    private static final class TestEmailProvider implements EmailProvider {
        private final List<EmailMessage> messages = new CopyOnWriteArrayList<>();
        private volatile EmailSendResult result;
        private volatile SendPause pause;

        @Override
        public EmailSendResult send(EmailMessage message) {
            messages.add(message);
            var currentPause = pause;
            if (currentPause != null) {
                currentPause.started().countDown();
                try {
                    if (!currentPause.release().await(15, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Test did not release the email provider");
                    }
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
            }
            return result;
        }
    }
}
