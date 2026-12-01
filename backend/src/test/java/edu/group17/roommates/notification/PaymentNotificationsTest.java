package edu.group17.roommates.notification;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class PaymentNotificationsTest {
    private static final LocalDate DUE_DATE = LocalDate.of(2026, 12, 10);

    @Test
    void dispatchesBothTypedEventsWithTheirResourceMetadata() {
        var recorded = new ArrayList<PaymentNotification>();
        var notifications = new PaymentNotifications(List.of(recorded::add));

        notifications.publish(created("home", "request-1"));
        notifications.publish(succeeded("home", "request-1"));

        assertEquals(2, recorded.size());
        var created = assertInstanceOf(PaymentRequestCreated.class, recorded.getFirst());
        var succeeded = assertInstanceOf(PaymentSucceeded.class, recorded.getLast());
        assertEquals("expense-1", created.expenseId());
        assertEquals(DUE_DATE, created.dueDate());
        assertEquals("attempt-1", succeeded.attemptId());
        assertEquals("settlement-1", succeeded.settlementId());
        for (PaymentNotification event : recorded) {
            assertEquals("home", event.householdId());
            assertEquals("request-1", event.requestId());
            assertEquals("debtor", event.debtorId());
            assertEquals("creditor", event.creditorId());
            assertEquals("USD", event.currency());
            assertEquals(425, event.amountCents());
        }
    }

    @Test
    void assignsStableIdsToEachTransitionWithinItsHouseholdAndRequest() {
        String createdId = created("home", "request-1").eventId();
        String succeededId = succeeded("home", "request-1").eventId();

        assertEquals("payment-request-created:home:request-1", createdId);
        assertEquals("payment-succeeded:home:request-1", succeededId);
        assertEquals(createdId, created("home", "request-1").eventId());
        assertEquals(succeededId, succeeded("home", "request-1").eventId());
        assertNotEquals(createdId, created("other-home", "request-1").eventId());
        assertNotEquals(succeededId, succeeded("home", "other-request").eventId());
    }

    @Test
    void continuesDispatchWhenAnObserverThrows() {
        var first = new ArrayList<PaymentNotification>();
        var last = new ArrayList<PaymentNotification>();
        var notifications = new PaymentNotifications(List.of(first::add, event -> {
            throw new IllegalStateException("Test observer failure");
        }, last::add));
        var event = succeeded("home", "request-1");

        notifications.publish(event);

        assertEquals(List.of(event), first);
        assertEquals(List.of(event), last);
    }

    private static PaymentRequestCreated created(String householdId, String requestId) {
        return new PaymentRequestCreated(householdId, requestId, "expense-1", "debtor", "creditor", "USD", 425, DUE_DATE);
    }

    private static PaymentSucceeded succeeded(String householdId, String requestId) {
        return new PaymentSucceeded(householdId, requestId, "debtor", "creditor", "USD", 425, "attempt-1", "settlement-1");
    }
}
