package edu.group17.roommates.payment;

/** The durable receipt for a simulated payment attempt. */
public record PaymentAttempt(String id, String requestId, String debtorId, String creditorId,
                             String currency, long amountCents, String gatewayReference,
                             PaymentStatus status, String settlementId) {}
