package edu.group17.roommates.payment;

import edu.group17.roommates.notification.PaymentNotifications;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class ReminderService {
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._~-]{1,128}");

    private final ReminderStore store;
    private final PaymentNotifications notifications;

    public ReminderService(ReminderStore store, PaymentNotifications notifications) {
        this.store = store;
        this.notifications = notifications;
    }

    public ReminderReceipt requestReminder(String householdId, String requestId, String callerUid, String idempotencyKey) {
        if (callerUid == null || callerUid.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (!PaymentFirestore.validResourceId(householdId) || !PaymentFirestore.validResourceId(requestId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment request not found");
        }
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }

        var claim = store.claim(householdId, requestId, callerUid, idempotencyKey);
        if (claim.event() == null) return claim.receipt();
        notifications.publish(claim.event());
        return store.getReceipt(householdId, requestId, claim.receipt().id());
    }
}
