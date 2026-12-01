package edu.group17.roommates.email;

public enum EmailSendResult {
    SENT,
    SIMULATED,
    AUTHORIZATION_REQUIRED,
    THROTTLED,
    UNAVAILABLE,
    DELIVERY_UNCONFIRMED,
    REJECTED
}
