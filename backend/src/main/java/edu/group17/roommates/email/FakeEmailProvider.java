package edu.group17.roommates.email;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "fake", matchIfMissing = true)
public class FakeEmailProvider implements EmailProvider {
    @Override
    public EmailSendResult send(EmailMessage message) {
        return EmailSendResult.SIMULATED;
    }
}
