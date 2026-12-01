package edu.group17.roommates.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/** Dispatches committed payment changes to the application's registered observers. */
@Component
public class PaymentNotifications {
    private static final Logger LOGGER = LoggerFactory.getLogger(PaymentNotifications.class);

    private final List<PaymentNotificationObserver> observers;

    public PaymentNotifications(List<PaymentNotificationObserver> observers) {
        this.observers = List.copyOf(observers);
    }

    public void publish(PaymentNotification event) {
        for (var observer : observers) {
            try {
                observer.onPaymentNotification(event);
            } catch (RuntimeException failure) {
                LOGGER.warn("Payment notification {} failed in {} ({})", event.eventId(),
                        observer.getClass().getName(), failure.getClass().getSimpleName());
            }
        }
    }
}
