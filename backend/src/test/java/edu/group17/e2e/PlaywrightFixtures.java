package edu.group17.e2e;

import com.google.api.core.ApiFuture;
import com.google.cloud.Timestamp;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.Firestore;
import com.nimbusds.jose.JOSEException;
import edu.group17.roommates.support.TestIdentityConfiguration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Test-only identity and cleanup fixtures for the browser scenario. */
@RestController
class PlaywrightFixtures {
    private static final String ALICE_UID = "e2e-alice";
    private static final String BOB_UID = "e2e-bob";

    private final Firestore firestore;
    private final Timestamp startedAt = Timestamp.now();

    PlaywrightFixtures(Firestore firestore) {
        this.firestore = firestore;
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

    private DocumentReference household(String householdId) {
        return firestore.collection("households").document(requireDocumentId(householdId));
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
}
