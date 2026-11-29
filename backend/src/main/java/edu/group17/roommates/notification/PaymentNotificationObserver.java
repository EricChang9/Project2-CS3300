package edu.group17.roommates.notification;

@FunctionalInterface
public interface PaymentNotificationObserver {
    void onPaymentNotification(PaymentNotification event);
}
