package edu.group17.roommates.payment;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import edu.group17.roommates.balance.Settlement;
import edu.group17.roommates.balance.SettlementService;
import edu.group17.roommates.household.HouseholdAccessGuard;
import edu.group17.roommates.household.HouseholdStorageException;
import edu.group17.roommates.notification.PaymentRequestCreated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static edu.group17.roommates.payment.PaymentFirestore.await;

/**
 * Creates payment requests from stored expense shares and serves them to their debtor and creditor.
 *
 * <p>A request's document ID is derived from its expense and debtor, so each share has at most one
 * request document. Firestore {@code create} never overwrites, which rejects duplicate and concurrent
 * submissions for the same share inside the transaction rather than with a racy pre-check.
 */
@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class PaymentRequestService {
    /** Allows callers whose local date is still the previous UTC day to choose "today". */
    static final int DUE_DATE_PAST_TOLERANCE_DAYS = 1;
    static final int DUE_DATE_MAX_YEARS_AHEAD = 5;
    private static final Pattern ISO_DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Comparator<PaymentRequestView> NEWEST_FIRST = Comparator
            .comparing(PaymentRequestView::createdAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(PaymentRequestView::id, Comparator.reverseOrder());

    private final Firestore firestore;
    private final HouseholdAccessGuard access;
    private final SettlementService settlements;
    private final PaymentRequestCreation creation;
    private final Clock clock;

    @Autowired
    public PaymentRequestService(Firestore firestore, HouseholdAccessGuard access, SettlementService settlements,
                                 PaymentRequestCreation creation) {
        this(firestore, access, settlements, creation, Clock.systemUTC());
    }

    PaymentRequestService(Firestore firestore, HouseholdAccessGuard access, SettlementService settlements,
                          PaymentRequestCreation creation, Clock clock) {
        this.firestore = firestore;
        this.access = access;
        this.settlements = settlements;
        this.creation = creation;
        this.clock = clock;
    }

    public PaymentRequestView create(String householdId, String callerUid, String expenseId, String debtorId,
                                     String dueDateValue) {
        requireCaller(callerUid);
        if (!PaymentFirestore.validResourceId(householdId) || !PaymentFirestore.validResourceId(expenseId)) {
            throw notFound();
        }
        if (debtorId == null || debtorId.isBlank() || debtorId.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Debtor is required");
        }
        if (callerUid.equals(debtorId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot request payment from yourself");
        }
        LocalDate dueDate = parseDueDate(dueDateValue);

        var householdRef = firestore.collection("households").document(householdId);
        var expenseRef = householdRef.collection("expenses").document(expenseId);
        var shareRef = expenseRef.collection("shares").document(memberDocumentId(debtorId));
        String requestId = requestId(expenseId, debtorId);
        var requestRef = householdRef.collection(PaymentFirestore.REQUESTS).document(requestId);

        try {
            creation.create(transaction -> {
                // Every read happens here so Firestore can retry the whole callback on contention.
                var household = access.requireMember(transaction, householdId, callerUid);
                var expense = await(transaction.get(expenseRef));
                if (!expense.exists() || !householdId.equals(expense.getString("householdId"))) throw notFound();
                if (!callerUid.equals(expense.getString("payerId"))) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the person owed can request this share");
                }
                if (!(household.get("memberIds") instanceof List<?> members) || !members.contains(debtorId)
                        || !(expense.get("participantIds") instanceof List<?> participants)
                        || !participants.contains(debtorId)) {
                    throw notFound();
                }
                var share = await(transaction.get(shareRef));
                Long amountCents = share.getLong("amountCents");
                if (!share.exists() || !debtorId.equals(share.getString("participantId")) || amountCents == null) {
                    throw notFound();
                }
                if (amountCents <= 0) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This share has nothing to request");
                }
                String currency = expense.getString("currency");
                if (currency == null) throw new IllegalStateException("Stored expense currency is missing");

                var existing = await(transaction.get(requestRef));
                if (existing.exists()) throw existingRequest(existing);

                try {
                    settlements.requireOutstandingBalance(transaction, household,
                            new Settlement(debtorId, callerUid, currency, amountCents));
                } catch (ResponseStatusException exception) {
                    if (exception.getStatusCode() != HttpStatus.CONFLICT) throw exception;
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This share is already settled");
                }
                return new PaymentRequestCreated(householdId, requestId, expenseId, debtorId, callerUid, currency,
                        amountCents, dueDate);
            });
        } catch (HouseholdStorageException exception) {
            // A concurrent submission can win the create between this transaction's read and commit.
            DocumentSnapshot winner;
            try {
                winner = await(requestRef.get());
            } catch (HouseholdStorageException ignored) {
                throw exception;
            }
            if (winner.exists()) throw existingRequest(winner);
            throw exception;
        }
        return find(householdId, requestId, callerUid);
    }

    public PaymentRequestView.Page list(String householdId, String callerUid) {
        requireCaller(callerUid);
        access.requireMember(householdId, callerUid);
        var requests = firestore.collection("households").document(householdId).collection(PaymentFirestore.REQUESTS);
        var sent = requests.whereEqualTo("creditorId", callerUid).get();
        var received = requests.whereEqualTo("debtorId", callerUid).get();

        var documents = new LinkedHashMap<String, DocumentSnapshot>();
        for (var document : await(sent).getDocuments()) documents.put(document.getId(), document);
        for (var document : await(received).getDocuments()) documents.put(document.getId(), document);
        for (var document : documents.values()) {
            if (!householdId.equals(document.getString("householdId"))) throw notFound();
        }

        var descriptions = expenseDescriptions(householdId, documents.values());
        var items = new ArrayList<PaymentRequestView>(documents.size());
        for (var document : documents.values()) {
            items.add(toView(document, descriptions.get(document.getString("expenseId"))));
        }
        items.sort(NEWEST_FIRST);
        return new PaymentRequestView.Page(items);
    }

    public PaymentRequestView find(String householdId, String requestId, String callerUid) {
        requireCaller(callerUid);
        if (!PaymentFirestore.validResourceId(householdId) || !PaymentFirestore.validResourceId(requestId)) {
            throw notFound();
        }
        var reference = firestore.collection("households").document(householdId)
                .collection(PaymentFirestore.REQUESTS).document(requestId);
        var document = access.requireResource(householdId, callerUid, reference);
        // Other household members get the same response as for a missing request.
        if (!callerUid.equals(document.getString("debtorId")) && !callerUid.equals(document.getString("creditorId"))) {
            throw notFound();
        }
        return toView(document, expenseDescriptions(householdId, List.of(document)).get(document.getString("expenseId")));
    }

    LocalDate parseDueDate(String value) {
        if (value == null || value.isEmpty()) return null;
        LocalDate dueDate;
        try {
            if (!ISO_DATE.matcher(value).matches()) throw new DateTimeParseException("Not YYYY-MM-DD", value, 0);
            dueDate = LocalDate.parse(value, DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Due date must be a valid YYYY-MM-DD date");
        }
        LocalDate today = LocalDate.now(clock);
        if (dueDate.isBefore(today.minusDays(DUE_DATE_PAST_TOLERANCE_DAYS))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Due date cannot be in the past");
        }
        if (dueDate.isAfter(today.plusYears(DUE_DATE_MAX_YEARS_AHEAD))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Due date is too far in the future");
        }
        return dueDate;
    }

    /** Deterministic per share, so a second request for the same expense and debtor targets the same document. */
    static String requestId(String expenseId, String debtorId) {
        try {
            var digest = MessageDigest.getInstance("SHA-256")
                    .digest((expenseId + "\n" + debtorId).getBytes(StandardCharsets.UTF_8));
            return "share-" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private Map<String, String> expenseDescriptions(String householdId, Iterable<DocumentSnapshot> requests) {
        var expenseIds = new LinkedHashSet<String>();
        for (var request : requests) {
            String expenseId = request.getString("expenseId");
            if (PaymentFirestore.validResourceId(expenseId)) expenseIds.add(expenseId);
        }
        if (expenseIds.isEmpty()) return Map.of();
        var expenses = firestore.collection("households").document(householdId).collection("expenses");
        var references = expenseIds.stream().map(expenses::document).toArray(DocumentReference[]::new);
        var descriptions = new HashMap<String, String>();
        for (var expense : await(firestore.getAll(references))) {
            if (expense.exists() && householdId.equals(expense.getString("householdId"))) {
                descriptions.put(expense.getId(), expense.getString("description"));
            }
        }
        return descriptions;
    }

    private static PaymentRequestView toView(DocumentSnapshot document, String expenseDescription) {
        Long amountCents = document.getLong("amountCents");
        String status = document.getString("status");
        if (amountCents == null || document.getString("debtorId") == null || document.getString("creditorId") == null
                || document.getString("currency") == null || (!"OUTSTANDING".equals(status) && !"PAID".equals(status))) {
            throw new IllegalStateException("Stored payment request fields are invalid");
        }
        return new PaymentRequestView(document.getId(), document.getString("householdId"),
                document.getString("expenseId"), expenseDescription, document.getString("creditorId"),
                document.getString("debtorId"), amountCents, document.getString("currency"),
                document.getString("dueDate"), status, instant(document.getTimestamp("createdAt")),
                instant(document.getTimestamp("paidAt")));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }

    private static ResponseStatusException existingRequest(DocumentSnapshot existing) {
        return "OUTSTANDING".equals(existing.getString("status"))
                ? new ResponseStatusException(HttpStatus.CONFLICT, "An active request already exists for this share")
                : new ResponseStatusException(HttpStatus.BAD_REQUEST, "This share is already settled");
    }

    /** Matches the share document IDs written by FirestoreExpenseStore. */
    private static String memberDocumentId(String uid) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(uid.getBytes(StandardCharsets.UTF_8));
    }

    private static void requireCaller(String callerUid) {
        if (callerUid == null || callerUid.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment request or share not found");
    }
}
