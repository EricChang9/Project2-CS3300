package edu.group17.roommates.email;

/** A plain-text message prepared by an authorized backend caller. */
public record EmailMessage(String senderUid, String senderAddress, String recipientAddress, String subject, String body) {
    public EmailMessage {
        if (senderUid == null || senderUid.isBlank() || senderUid.length() > 128) {
            throw new IllegalArgumentException("A valid sender identity is required");
        }
        if (senderAddress == null || senderAddress.isBlank() || recipientAddress == null || recipientAddress.isBlank()) {
            throw new IllegalArgumentException("Sender and recipient addresses are required");
        }
        if (subject == null || body == null) throw new IllegalArgumentException("A subject and body are required");
        rejectHeaderControls(senderAddress);
        rejectHeaderControls(recipientAddress);
        rejectHeaderControls(subject);
    }

    private static void rejectHeaderControls(String value) {
        if (value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Email header fields contain a control character");
        }
    }

    @Override
    public String toString() {
        return "EmailMessage[redacted]";
    }
}
