package edu.group17.roommates.payment;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import edu.group17.roommates.account.UserProfileStore;
import edu.group17.roommates.email.EmailMessage;
import edu.group17.roommates.email.EmailSendResult;
import edu.group17.roommates.household.HouseholdAccessGuard;
import edu.group17.roommates.household.HouseholdStorageException;
import edu.group17.roommates.notification.PaymentReminderRequested;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;

import static edu.group17.roommates.payment.PaymentFirestore.await;

@Repository
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
class ReminderStore {
    private static final String ATTEMPTS = "reminderAttempts";
    private static final String PENDING = "PENDING";
    private static final String DISPATCHING = "DISPATCHING";
    private static final String FINISHED = "FINISHED";
    private static final Duration UNCONFIRMED_AFTER = Duration.ofMinutes(2);

    private final Firestore firestore;
    private final HouseholdAccessGuard access;
    private final UserProfileStore profiles;

    ReminderStore(Firestore firestore, HouseholdAccessGuard access, UserProfileStore profiles) {
        this.firestore = firestore;
        this.access = access;
        this.profiles = profiles;
    }

    Claim claim(String householdId, String requestId, String callerUid, String key) {
        var requestRef = requestRef(householdId, requestId);
        String attemptId = attemptId(callerUid, key);
        var attemptRef = requestRef.collection(ATTEMPTS).document(attemptId);
        try {
            return await(firestore.runTransaction(transaction -> {
                var request = requireCreditor(transaction, requestRef, householdId, callerUid);
                var existing = await(transaction.get(attemptRef));
                if (existing.exists()) return replay(existing, requestId);
                if (!"OUTSTANDING".equals(request.getString("status"))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment request is no longer outstanding");
                }

                String debtorId = request.getString("debtorId");
                String currency = request.getString("currency");
                Long amount = request.getLong("amountCents");
                if (debtorId == null || debtorId.equals(callerUid) || currency == null
                        || !currency.matches("[A-Z]{3}") || amount == null || amount <= 0) {
                    throw new IllegalStateException("Stored payment request fields are invalid");
                }
                access.requireMember(transaction, householdId, debtorId);
                String sender = profiles.verifiedEmail(transaction, callerUid);
                String recipient = profiles.verifiedEmail(transaction, debtorId);
                if (sender == null || recipient == null) {
                    throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                            "Verified email is required for the creditor and debtor");
                }

                var message = new EmailMessage(callerUid, sender, recipient, "Payment request reminder",
                        "Your Fair Share payment request for " + currency + " " + BigDecimal.valueOf(amount, 2).toPlainString()
                                + " is still outstanding. Sign in to Fair Share to review it.");
                transaction.create(attemptRef, Map.of("requestedBy", callerUid, "state", PENDING,
                        "createdAt", Timestamp.now()));
                return new Claim(ReminderReceipt.pending(attemptId, requestId),
                        new PaymentReminderRequested(householdId, requestId, debtorId, callerUid, currency,
                                amount, attemptId, message));
            }));
        } catch (HouseholdStorageException failure) {
            // Contention or a lost commit acknowledgment may leave a durable claim. This read never dispatches.
            var existing = await(firestore.runTransaction(transaction -> {
                requireCreditor(transaction, requestRef, householdId, callerUid);
                return await(transaction.get(attemptRef));
            }));
            if (existing.exists()) return replay(existing, requestId);
            throw failure;
        }
    }

    boolean beginDispatch(PaymentReminderRequested event) {
        var requestRef = requestRef(event.householdId(), event.requestId());
        var attemptRef = requestRef.collection(ATTEMPTS).document(event.attemptId());
        return await(firestore.runTransaction(transaction -> {
            var attempt = await(transaction.get(attemptRef));
            if (!attempt.exists() || !PENDING.equals(attempt.getString("state"))
                    || !event.creditorId().equals(attempt.getString("requestedBy"))) return false;

            var request = await(transaction.get(requestRef));
            if (!event.householdId().equals(request.getString("householdId"))
                    || !event.creditorId().equals(request.getString("creditorId"))
                    || !event.debtorId().equals(request.getString("debtorId"))
                    || !"OUTSTANDING".equals(request.getString("status"))) {
                transaction.update(attemptRef, finished(EmailSendResult.REJECTED));
                return false;
            }
            transaction.update(attemptRef, "state", DISPATCHING);
            return true;
        }));
    }

    void complete(PaymentReminderRequested event, EmailSendResult outcome) {
        var attemptRef = requestRef(event.householdId(), event.requestId()).collection(ATTEMPTS).document(event.attemptId());
        await(attemptRef.update(finished(outcome)));
    }

    ReminderReceipt getReceipt(String householdId, String requestId, String attemptId) {
        var attempt = await(requestRef(householdId, requestId).collection(ATTEMPTS).document(attemptId).get());
        if (!attempt.exists()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Reminder receipt unavailable");
        return receipt(attempt, requestId);
    }

    private DocumentSnapshot requireCreditor(Transaction transaction, DocumentReference ref, String householdId, String uid) {
        access.requireMember(transaction, householdId, uid);
        var request = await(transaction.get(ref));
        if (!request.exists() || !householdId.equals(request.getString("householdId"))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment request not found");
        }
        if (!uid.equals(request.getString("creditorId"))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the creditor can send a reminder");
        }
        return request;
    }

    private DocumentReference requestRef(String householdId, String requestId) {
        return firestore.collection("households").document(householdId)
                .collection(PaymentFirestore.REQUESTS).document(requestId);
    }

    private static Claim replay(DocumentSnapshot attempt, String requestId) {
        return new Claim(receipt(attempt, requestId), null);
    }

    private static ReminderReceipt receipt(DocumentSnapshot attempt, String requestId) {
        String id = attempt.getId();
        if (FINISHED.equals(attempt.getString("state"))) {
            return ReminderReceipt.finished(id, requestId, EmailSendResult.valueOf(attempt.getString("result")));
        }
        Timestamp createdAt = attempt.getTimestamp("createdAt");
        Instant created = Instant.ofEpochSecond(createdAt.getSeconds(), createdAt.getNanos());
        if (!created.plus(UNCONFIRMED_AFTER).isAfter(Instant.now())) {
            return ReminderReceipt.finished(id, requestId, EmailSendResult.DELIVERY_UNCONFIRMED);
        }
        return ReminderReceipt.pending(id, requestId);
    }

    private static Map<String, Object> finished(EmailSendResult outcome) {
        return Map.of("state", FINISHED, "result", outcome.name(), "completedAt", FieldValue.serverTimestamp());
    }

    private static String attemptId(String uid, String key) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((uid + ":" + key).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    record Claim(ReminderReceipt receipt, PaymentReminderRequested event) {}
}
