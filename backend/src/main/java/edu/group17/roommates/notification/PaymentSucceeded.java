package edu.group17.roommates.notification;

public record PaymentSucceeded(String householdId, String requestId, String debtorId, String creditorId,
                               String currency, long amountCents, String attemptId, String settlementId)
        implements PaymentNotification {
    @Override
    public String eventId() {
        return "payment-succeeded:" + householdId + ":" + requestId;
    }
}
