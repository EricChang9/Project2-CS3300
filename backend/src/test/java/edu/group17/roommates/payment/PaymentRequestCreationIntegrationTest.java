package edu.group17.roommates.payment;

import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import edu.group17.roommates.household.HouseholdStorageException;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static edu.group17.roommates.payment.PaymentFirestore.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@EnabledIfEnvironmentVariable(named = "FIRESTORE_EMULATOR_HOST", matches = ".+")
@SpringBootTest(properties = {"app.firestore.enabled=true", "app.firestore.project-id=demo-roommate-expenses"})
@Import({TestIdentityConfiguration.class, PaymentRequestCreationIntegrationTest.ObserverConfiguration.class})
class PaymentRequestCreationIntegrationTest {
    @Autowired Firestore firestore;
    @Autowired PaymentRequestCreation creation;
    @Autowired RecordingObserver observer;

    private DocumentReference home;
    private DocumentReference request;
    private DocumentReference rollbackMarker;

    @BeforeEach
    void setUp() {
        observer.creations.clear();
        home = firestore.collection("households").document(UUID.randomUUID().toString());
        request = home.collection(PaymentFirestore.REQUESTS).document("rent-request");
        rollbackMarker = home.collection(PaymentFirestore.REQUESTS).document("rollback-marker");
        await(home.create(Map.of("name", "Creation notification test household")));
    }

    @AfterEach
    void cleanUp() {
        await(request.delete());
        await(rollbackMarker.delete());
        await(home.delete());
    }

    @Test
    void observerCanReadTheCommittedOutstandingRequest() {
        var event = requestEvent(500, LocalDate.of(2030, 1, 10));

        assertEquals(event, creation.create(transaction -> event));

        assertEquals(1, observer.creations.size());
        var observed = observer.creations.getFirst();
        assertEquals(event, observed.event());
        var stored = observed.committedRequest();
        assertEquals(request.getId(), stored.getId());
        assertEquals(home.getId(), stored.getString("householdId"));
        assertEquals("rent-expense", stored.getString("expenseId"));
        assertEquals("debtor", stored.getString("debtorId"));
        assertEquals("creditor", stored.getString("creditorId"));
        assertEquals("USD", stored.getString("currency"));
        assertEquals(500L, stored.getLong("amountCents"));
        assertEquals("2030-01-10", stored.getString("dueDate"));
        assertEquals("OUTSTANDING", stored.getString("status"));
        assertNotNull(stored.getTimestamp("createdAt"));
    }

    @Test
    void duplicateDocumentAbortsTheTransactionWithoutDispatchingAnotherEvent() {
        var original = requestEvent(500, null);
        creation.create(transaction -> original);

        assertThrows(HouseholdStorageException.class, () -> creation.create(transaction -> {
            transaction.create(rollbackMarker, Map.of("wouldCommit", true));
            return requestEvent(750, LocalDate.of(2030, 1, 10));
        }));

        assertEquals(List.of(original), observer.creations.stream().map(ObservedCreation::event).toList());
        assertFalse(await(rollbackMarker.get()).exists());
        var stored = await(request.get());
        assertEquals(500L, stored.getLong("amountCents"));
        assertFalse(stored.contains("dueDate"));
    }

    private PaymentRequestCreated requestEvent(long amountCents, LocalDate dueDate) {
        return new PaymentRequestCreated(home.getId(), request.getId(), "rent-expense", "debtor",
                "creditor", "USD", amountCents, dueDate);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ObserverConfiguration {
        @Bean
        RecordingObserver recordingCreationObserver(Firestore firestore) {
            return new RecordingObserver(firestore);
        }
    }

    private record ObservedCreation(PaymentRequestCreated event, DocumentSnapshot committedRequest) {}

    static class RecordingObserver implements PaymentNotificationObserver {
        private final Firestore firestore;
        private final List<ObservedCreation> creations = new CopyOnWriteArrayList<>();

        RecordingObserver(Firestore firestore) {
            this.firestore = firestore;
        }

        @Override
        public void onPaymentNotification(PaymentNotification event) {
            if (event instanceof PaymentRequestCreated created) {
                var reference = firestore.collection("households").document(created.householdId())
                        .collection(PaymentFirestore.REQUESTS).document(created.requestId());
                creations.add(new ObservedCreation(created, await(reference.get())));
            }
        }
    }
}
