package edu.group17.roommates.payment;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import edu.group17.roommates.balance.Settlement;
import edu.group17.roommates.balance.SettlementService;
import edu.group17.roommates.household.HouseholdAccessGuard;
import edu.group17.roommates.household.HouseholdStorageException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class PaymentService {
    private static final Pattern RESOURCE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9._~-]{1,128}");

    private final Firestore firestore;
    private final HouseholdAccessGuard access;
    private final SettlementService settlements;
    private final Map<PaymentStatus, PaymentGateway> gateways = Map.of(
            PaymentStatus.SUCCEEDED, new MockPaymentGateway(PaymentStatus.SUCCEEDED),
            PaymentStatus.FAILED, new MockPaymentGateway(PaymentStatus.FAILED));

    public PaymentService(Firestore firestore, HouseholdAccessGuard access, SettlementService settlements) {
        this.firestore = firestore;
        this.access = access;
        this.settlements = settlements;
    }

    public PaymentAttempt pay(String householdId, String requestId, String callerUid, String idempotencyKey,
                              PaymentStatus scenario) {
        if (callerUid == null || callerUid.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (householdId == null || !RESOURCE_ID.matcher(householdId).matches()
                || requestId == null || !RESOURCE_ID.matcher(requestId).matches()) {
            throw requestNotFound();
        }
        if (idempotencyKey == null || !IDEMPOTENCY_KEY.matcher(idempotencyKey).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Idempotency-Key");
        }
        if (scenario == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment scenario is required");

        var householdRef = firestore.collection("households").document(householdId);
        var requestRef = householdRef.collection("paymentRequests").document(requestId);
        // An authenticated debtor's key identifies one attempt across requests within the household.
        String attemptId = attemptId(callerUid, idempotencyKey);
        var attemptRef = householdRef.collection("paymentAttempts").document(attemptId);
        return await(firestore.runTransaction(transaction -> {
            var household = access.requireMember(transaction, householdId, callerUid);
            var request = await(transaction.get(requestRef));
            if (!request.exists() || !householdId.equals(request.getString("householdId"))) throw requestNotFound();
            if (!callerUid.equals(request.getString("debtorId"))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the debtor can pay this request");
            }

            var existingAttempt = await(transaction.get(attemptRef));
            if (existingAttempt.exists()) {
                if (!requestId.equals(existingAttempt.getString("requestId"))
                        || !scenario.name().equals(existingAttempt.getString("scenario"))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Idempotency-Key already used for another attempt");
                }
                return readAttempt(existingAttempt);
            }
            if (!"OUTSTANDING".equals(request.getString("status"))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment request is no longer outstanding");
            }

            String creditorId = request.getString("creditorId");
            String currency = request.getString("currency");
            Long amountCents = request.getLong("amountCents");
            if (creditorId == null || callerUid.equals(creditorId) || currency == null
                    || amountCents == null || amountCents <= 0) {
                throw new IllegalStateException("Stored payment request fields are invalid");
            }
            var settlement = new Settlement(callerUid, creditorId, currency, amountCents);
            settlements.requireOutstandingBalance(transaction, household, settlement);

            // The deterministic mock has no external side effect, so Firestore can retry this callback safely.
            var result = gateways.get(scenario).attempt(amountCents);
            String settlementId = null;
            if (result.status() == PaymentStatus.SUCCEEDED) {
                settlementId = "payment-request-" + requestId;
                settlements.createSettlement(transaction, household, settlementId, settlement);
                transaction.update(requestRef, Map.of("status", "PAID", "settlementId", settlementId,
                        "paidAt", FieldValue.serverTimestamp()));
            }
            var attempt = new PaymentAttempt(attemptId, requestId, callerUid, creditorId, currency, amountCents,
                    result.attemptReference(), result.status(), settlementId);
            transaction.create(attemptRef, attemptFields(householdId, scenario, attempt));
            return attempt;
        }));
    }

    private static Map<String, Object> attemptFields(String householdId, PaymentStatus scenario, PaymentAttempt attempt) {
        var fields = new HashMap<String, Object>();
        fields.put("householdId", householdId);
        fields.put("requestId", attempt.requestId());
        fields.put("debtorId", attempt.debtorId());
        fields.put("creditorId", attempt.creditorId());
        fields.put("currency", attempt.currency());
        fields.put("amountCents", attempt.amountCents());
        fields.put("gatewayReference", attempt.gatewayReference());
        fields.put("scenario", scenario.name());
        fields.put("status", attempt.status().name());
        fields.put("settlementId", attempt.settlementId());
        fields.put("createdAt", FieldValue.serverTimestamp());
        return fields;
    }

    private static PaymentAttempt readAttempt(DocumentSnapshot attempt) {
        return new PaymentAttempt(attempt.getId(), attempt.getString("requestId"), attempt.getString("debtorId"),
                attempt.getString("creditorId"), attempt.getString("currency"), attempt.getLong("amountCents"),
                attempt.getString("gatewayReference"), PaymentStatus.valueOf(attempt.getString("status")),
                attempt.getString("settlementId"));
    }

    private static String attemptId(String debtorId, String key) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((debtorId + ":" + key).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static ResponseStatusException requestNotFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment request not found");
    }

    private static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(15, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new HouseholdStorageException(exception);
        } catch (ExecutionException | TimeoutException exception) {
            for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
                if (cause instanceof ResponseStatusException status) throw status;
            }
            throw new HouseholdStorageException(exception);
        }
    }
}
