package edu.group17.roommates.email;

/** Outbound email boundary for backend callers that have verified sender and recipient eligibility. */
public interface EmailProvider {
    EmailSendResult send(EmailMessage message);
}
