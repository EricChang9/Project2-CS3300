package edu.group17.roommates.gmail;

import edu.group17.roommates.email.EmailMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GmailMimeEncoderTest {
    @ParameterizedTest
    @ValueSource(strings = {"unknown-mailbox", "recipient@", "a@example.test, b@example.test",
            "group: a@example.test;", "A <a@example.test>", "a@example.test (comment)", "a@example.test,"})
    void rejectsAddressesOtherThanOneBareMailbox(String address) {
        assertRejected(new EmailMessage("sender", "sender@example.test", address, "Subject", "Body"));
        assertRejected(new EmailMessage("sender", address, "recipient@example.test", "Subject", "Body"));
    }

    private static void assertRejected(EmailMessage message) {
        var failure = assertThrows(IllegalArgumentException.class, () -> GmailMimeEncoder.encode(message));
        assertEquals("Invalid email address or message format", failure.getMessage());
        assertNull(failure.getCause());
    }
}
