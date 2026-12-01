package edu.group17.e2e;

import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.Firestore;
import com.nimbusds.jose.JOSEException;
import edu.group17.roommates.account.UserProfileStore;
import edu.group17.roommates.household.HouseholdAccessGuard;
import edu.group17.roommates.notification.PaymentRequestCreated;
import edu.group17.roommates.payment.PaymentRequestCreation;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Test-only identity and payment-request API fixtures for the browser scenario. */
@RestController
class PlaywrightFixtures {
    private static final String REQUESTS = "/api/households/{householdId}/payment-requests";
    private static final String ALICE_UID = "e2e-alice";
    private static final String BOB_UID = "e2e-bob";

    private final Firestore firestore;
    private final HouseholdAccessGuard access;
    private final PaymentRequestCreation creation;
    private final Timestamp startedAt = Timestamp.now();

    PlaywrightFixtures(Firestore firestore, HouseholdAccessGuard access, PaymentRequestCreation creation) {
        this.firestore = firestore;
        this.access = access;
        this.creation = creation;
    }

    @GetMapping("/api/test-support/identity/{account}")
    ResponseEntity<Identity> identity(@PathVariable String account) throws JOSEException {
        var fixture = switch (account) {
            case "alice" -> new FixtureUser(ALICE_UID, "Alice", "alice@example.test");
            case "bob" -> new FixtureUser(BOB_UID, "Bob", "bob@example.test");
            default -> null;
        };
        if (fixture == null) return ResponseEntity.notFound().build();
        String token = TestIdentityConfiguration.token(fixture.uid(),
                Map.of("name", fixture.name(), "email", fixture.email(), "email_verified", true), false);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Identity(fixture.uid(), token));
    }

    @PostMapping(REQUESTS)
    @ResponseStatus(HttpStatus.CREATED)
    RequestDetails createRequest(@PathVariable String householdId, @RequestBody RequestInput input,
                                 @AuthenticationPrincipal Jwt identity) {
        String creditorId = requireFixtureIdentity(identity);
        if (input == null || input.debtorId() == null || creditorId.equals(input.debtorId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A debtor is required");
        }
        var home = household(householdId);
        var expenseRef = home.collection("expenses").document(requireDocumentId(input.expenseId()));
        String requestId = UUID.randomUUID().toString();
        creation.create(transaction -> {
            var expense = access.requireResource(transaction, householdId, creditorId, expenseRef);
            if (!creditorId.equals(expense.getString("payerId"))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the payer can request a share");
            }
            access.requireMember(transaction, householdId, input.debtorId());
            var share = await(transaction.get(expenseRef.collection("shares")
                    .document(UserProfileStore.documentId(input.debtorId()))));
            var amount = share.getLong("amountCents");
            if (!input.debtorId().equals(share.getString("participantId")) || amount == null || amount <= 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "No expense share can be requested");
            }
            return new PaymentRequestCreated(householdId, requestId, expenseRef.getId(), input.debtorId(), creditorId,
                    expense.getString("currency"), amount, input.dueDate());
        });
        return details(home, await(home.collection("paymentRequests").document(requestId).get()));
    }

    @GetMapping(REQUESTS)
    Map<String, List<RequestDetails>> listRequests(@PathVariable String householdId, @AuthenticationPrincipal Jwt identity) {
        String uid = requireFixtureIdentity(identity);
        access.requireMember(householdId, uid);
        var home = household(householdId);
        var items = await(home.collection("paymentRequests").get()).getDocuments().stream()
                .filter(request -> householdId.equals(request.getString("householdId")) && isParticipant(request, uid))
                .map(request -> details(home, request)).toList();
        return Map.of("items", items);
    }

    @GetMapping(REQUESTS + "/{requestId}")
    RequestDetails findRequest(@PathVariable String householdId, @PathVariable String requestId,
                               @AuthenticationPrincipal Jwt identity) {
        String uid = requireFixtureIdentity(identity);
        var home = household(householdId);
        var request = access.requireResource(householdId, uid,
                home.collection("paymentRequests").document(requireDocumentId(requestId)));
        if (!isParticipant(request, uid)) throw notFound();
        return details(home, request);
    }

    @DeleteMapping("/api/test-support/households/{householdId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeHousehold(@PathVariable String householdId, @AuthenticationPrincipal Jwt identity) {
        String uid = requireFixtureIdentity(identity);
        var home = household(householdId);
        var document = await(home.get());
        if (!document.exists()) return;
        Timestamp createdAt = document.getTimestamp("createdAt");
        if (!uid.equals(document.getString("createdBy")) || createdAt == null || createdAt.compareTo(startedAt) < 0) {
            throw notFound();
        }
        var invitations = await(firestore.collection("householdInvitations").whereEqualTo("householdId", householdId).get());
        for (var invitation : invitations.getDocuments()) await(invitation.getReference().delete());
        await(firestore.recursiveDelete(home));
    }

    private RequestDetails details(DocumentReference home, DocumentSnapshot request) {
        String expenseId = request.getString("expenseId");
        var expense = await(home.collection("expenses").document(expenseId).get());
        return new RequestDetails(request.getId(), home.getId(), expenseId, expense.getString("description"),
                request.getString("creditorId"), request.getString("debtorId"), request.getLong("amountCents"),
                request.getString("currency"), request.getString("dueDate"), request.getString("status"));
    }

    private DocumentReference household(String householdId) {
        return firestore.collection("households").document(requireDocumentId(householdId));
    }

    private static boolean isParticipant(DocumentSnapshot request, String uid) {
        return uid.equals(request.getString("creditorId")) || uid.equals(request.getString("debtorId"));
    }

    private static String requireFixtureIdentity(Jwt identity) {
        String uid = identity.getSubject();
        if (!ALICE_UID.equals(uid) && !BOB_UID.equals(uid)) throw notFound();
        return uid;
    }

    private static String requireDocumentId(String id) {
        if (id == null || !id.matches("[A-Za-z0-9_-]{1,128}")) throw notFound();
        return id;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static <T> T await(ApiFuture<T> future) {
        try {
            return future.get(15, TimeUnit.SECONDS);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Test fixture storage unavailable");
        } catch (ExecutionException | TimeoutException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Test fixture storage unavailable");
        }
    }

    record Identity(String uid, String token) {
        @Override
        public String toString() { return "PlaywrightIdentity[redacted]"; }
    }

    private record FixtureUser(String uid, String name, String email) {}
    record RequestInput(String expenseId, String debtorId, LocalDate dueDate) {}
    record RequestDetails(String id, String householdId, String expenseId, String expenseDescription,
                          String creditorId, String debtorId, long amountCents, String currency,
                          String dueDate, String status) {}
}
