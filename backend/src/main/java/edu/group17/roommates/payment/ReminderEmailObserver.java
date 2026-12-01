package edu.group17.roommates.payment;

import edu.group17.roommates.email.EmailProvider;
import edu.group17.roommates.email.EmailSendResult;
import edu.group17.roommates.notification.PaymentNotification;
import edu.group17.roommates.notification.PaymentNotificationObserver;
import edu.group17.roommates.notification.PaymentReminderRequested;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
class ReminderEmailObserver implements PaymentNotificationObserver {
    private final ReminderStore store;
    private final EmailProvider email;

    ReminderEmailObserver(ReminderStore store, EmailProvider email) {
        this.store = store;
        this.email = email;
    }

    @Override
    public void onPaymentNotification(PaymentNotification event) {
        if (!(event instanceof PaymentReminderRequested reminder) || !store.beginDispatch(reminder)) return;

        EmailSendResult outcome;
        try {
            outcome = Objects.requireNonNullElse(email.send(reminder.message()), EmailSendResult.DELIVERY_UNCONFIRMED);
        } catch (RuntimeException failure) {
            outcome = EmailSendResult.DELIVERY_UNCONFIRMED;
        }
        store.complete(reminder, outcome);
    }
}
