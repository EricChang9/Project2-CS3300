package edu.group17.roommates.payment;

import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import edu.group17.roommates.notification.PaymentNotifications;
import edu.group17.roommates.notification.PaymentRequestCreated;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class PaymentRequestCreation {
    private final Firestore firestore;
    private final PaymentNotifications notifications;

    public PaymentRequestCreation(Firestore firestore, PaymentNotifications notifications) {
        this.firestore = firestore;
        this.notifications = notifications;
    }

    /**
     * Creates a request and notifies observers after commit. The caller's transaction callback
     * owns authorization, expense share validation, and prevention of duplicate share requests.
     * Firestore may retry the callback, so prepare the request without external side effects.
     */
    public PaymentRequestCreated create(Transaction.Function<PaymentRequestCreated> prepareRequest) {
        var created = PaymentFirestore.await(firestore.runTransaction(transaction -> {
            var request = prepareRequest.updateCallback(transaction);
            if (!PaymentFirestore.validResourceId(request.householdId())
                    || !PaymentFirestore.validResourceId(request.requestId())) {
                throw new IllegalArgumentException("Invalid household or payment request ID");
            }
            var reference = firestore.collection("households").document(request.householdId())
                    .collection(PaymentFirestore.REQUESTS).document(request.requestId());
            transaction.create(reference, requestFields(request));
            return request;
        }));
        notifications.publish(created);
        return created;
    }

    private static Map<String, Object> requestFields(PaymentRequestCreated request) {
        var fields = new HashMap<String, Object>(Map.of(
                "householdId", request.householdId(),
                "expenseId", request.expenseId(),
                "debtorId", request.debtorId(),
                "creditorId", request.creditorId(),
                "currency", request.currency(),
                "amountCents", request.amountCents(),
                "status", "OUTSTANDING",
                "createdAt", FieldValue.serverTimestamp()));
        if (request.dueDate() != null) fields.put("dueDate", request.dueDate().toString());
        return fields;
    }
}
