package edu.group17.roommates.email;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmailProviderTest {
    @Test
    void defaultProviderReportsASimulation() {
        new ApplicationContextRunner().withUserConfiguration(FakeEmailProvider.class)
                .run(context -> {
                    var message = new EmailMessage("sender-uid", "sender@example.test", "recipient@example.test",
                            "Reminder", "This test stays local.");
                    assertEquals(EmailSendResult.SIMULATED, context.getBean(EmailProvider.class).send(message));
                });
    }

    @Test
    void rejectsHeaderControlsBeforeAProviderSeesTheMessage() {
        assertThrows(IllegalArgumentException.class, () -> new EmailMessage("sender-uid", "sender@example.test",
                "recipient@example.test", "Reminder\r\nBcc: extra@example.test", "Body"));
        assertThrows(IllegalArgumentException.class, () -> new EmailMessage("sender-uid", "sender@example.test",
                "recipient@example.test\nCc: extra@example.test", "Reminder", "Body"));
    }
}
