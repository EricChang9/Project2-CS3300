package edu.group17.roommates.balance;

import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Transaction;
import edu.group17.roommates.expense.FirestoreExpenseStore;
import edu.group17.roommates.household.HouseholdAccessGuard;
import edu.group17.roommates.household.HouseholdStorageException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class SettlementService {
    private final Firestore firestore;
    private final HouseholdAccessGuard access;
    private final FirestoreExpenseStore expenses;
    private final FirestoreSettlementStore settlements;
    private final BalanceCalculator calculator;

    public SettlementService(Firestore firestore, HouseholdAccessGuard access, FirestoreExpenseStore expenses,
                             FirestoreSettlementStore settlements, BalanceCalculator calculator) {
        this.firestore = firestore;
        this.access = access;
        this.expenses = expenses;
        this.settlements = settlements;
        this.calculator = calculator;
    }

    public SettlementReceipt record(String householdId, String callerUid, String toUid, String currency,
                                    long amountCents, String requestId) {
        if (callerUid == null || callerUid.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (householdId == null || !householdId.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (callerUid.equals(toUid)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot pay yourself");
        var householdRef = firestore.collection("households").document(householdId);
        var settlementRef = householdRef.collection("settlements").document(requestId);
        var settlement = new Settlement(callerUid, toUid, currency, amountCents);
        return await(firestore.runTransaction(transaction -> {
            var household = access.requireMember(transaction, householdId, callerUid);
            if (!memberIds(household).contains(toUid)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);

            var existing = await(transaction.get(settlementRef));
            if (existing.exists()) {
                if (!callerUid.equals(existing.getString("fromUid"))
                        || !toUid.equals(existing.getString("toUid"))
                        || !currency.equals(existing.getString("currency"))
                        || !Long.valueOf(amountCents).equals(existing.getLong("amountCents"))) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Payment request ID already used");
                }
                return new SettlementReceipt(requestId, householdId, callerUid, toUid, currency, amountCents);
            }

            requireOutstandingBalance(transaction, household, settlement);
            createSettlement(transaction, household, requestId, settlement);
            return new SettlementReceipt(requestId, householdId, callerUid, toUid, currency, amountCents);
        }));
    }

    /** Checks a proposed settlement against the debt in the caller's authorized transaction. */
    public void requireOutstandingBalance(Transaction transaction, DocumentSnapshot household, Settlement settlement) {
        String householdId = household.getId();
        var balance = calculator.calculate(householdId, memberIds(household),
                expenses.listAllForBalances(transaction, householdId),
                settlements.listForHousehold(transaction, householdId));
        boolean canSettle = balance.debts().stream().anyMatch(debt ->
                settlement.fromUid().equals(debt.debtorId()) && settlement.toUid().equals(debt.creditorId())
                        && settlement.currency().equals(debt.currency()) && settlement.amountCents() <= debt.amountCents());
        if (!canSettle) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Outstanding balance has changed");
        }
    }

    /** Queues a successful, balance-checked settlement alongside the caller's other transaction writes. */
    public void createSettlement(Transaction transaction, DocumentSnapshot household, String settlementId,
                                 Settlement settlement) {
        var householdRef = household.getReference();
        transaction.create(householdRef.collection("settlements").document(settlementId), Map.of(
                "householdId", household.getId(),
                "fromUid", settlement.fromUid(),
                "toUid", settlement.toUid(),
                "currency", settlement.currency(),
                "amountCents", settlement.amountCents(),
                "createdAt", Timestamp.now()));
        // Serialize settlement writers that calculated their balance from this household snapshot.
        transaction.update(householdRef, "settlementVersion", FieldValue.increment(1));
    }

    private static List<String> memberIds(DocumentSnapshot household) {
        if (!(household.get("memberIds") instanceof List<?> values)
                || values.stream().anyMatch(value -> !(value instanceof String))) {
            throw new IllegalStateException("Stored household members are invalid");
        }
        var members = new ArrayList<String>(values.size());
        for (Object value : values) members.add((String) value);
        return members;
    }

    public record SettlementReceipt(String id, String householdId, String fromUid, String toUid,
                                    String currency, long amountCents) {}

    private static <T> T await(ApiFuture<T> future) {
        try { return future.get(15, TimeUnit.SECONDS); }
        catch (InterruptedException exception) {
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
