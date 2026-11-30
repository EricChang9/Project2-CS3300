package edu.group17.roommates.payment;

import edu.group17.roommates.email.EmailSendResult;

public record ReminderReceipt(String id, String requestId, boolean pending, EmailSendResult result, boolean retryable) {
    static ReminderReceipt pending(String id, String requestId) {
        return new ReminderReceipt(id, requestId, true, null, false);
    }

    static ReminderReceipt finished(String id, String requestId, EmailSendResult result) {
        boolean retryable = switch (result) {
            case AUTHORIZATION_REQUIRED, THROTTLED, UNAVAILABLE -> true;
            default -> false;
        };
        return new ReminderReceipt(id, requestId, false, result, retryable);
    }
}
