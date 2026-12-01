package edu.group17.roommates.notification;

import edu.group17.roommates.email.EmailMessage;

public record PaymentReminderRequested(String householdId, String requestId, String debtorId, String creditorId,
                                       String currency, long amountCents, String attemptId, EmailMessage message)
        implements PaymentNotification {
    @Override
    public String eventId() {
        return "payment-reminder:" + householdId + ":" + requestId + ":" + attemptId;
    }
}
