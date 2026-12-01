package edu.group17.roommates.notification;

import java.time.LocalDate;

public record PaymentRequestCreated(String householdId, String requestId, String expenseId, String debtorId,
                                    String creditorId, String currency, long amountCents, LocalDate dueDate)
        implements PaymentNotification {
    @Override
    public String eventId() {
        return "payment-request-created:" + householdId + ":" + requestId;
    }
}
