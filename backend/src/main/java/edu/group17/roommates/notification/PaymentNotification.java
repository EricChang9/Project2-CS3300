package edu.group17.roommates.notification;

/** Metadata from a committed payment request change. */
public sealed interface PaymentNotification permits PaymentRequestCreated, PaymentSucceeded, PaymentReminderRequested {
    String eventId();
    String householdId();
    String requestId();
    String debtorId();
    String creditorId();
    String currency();
    long amountCents();
}
