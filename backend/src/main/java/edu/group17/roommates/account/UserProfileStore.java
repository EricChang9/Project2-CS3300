package edu.group17.roommates.account;

import com.google.api.gax.rpc.NotFoundException;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.SetOptions;
import com.google.cloud.firestore.Transaction;
import edu.group17.roommates.email.EmailAddress;
import edu.group17.roommates.household.HouseholdStorageException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Syncs profile information from signed Firebase identity claims. */
@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class UserProfileStore {
    private static final String VERIFIED_EMAIL = "verifiedEmail";
    private final Firestore firestore;
    public UserProfileStore(Firestore firestore) { this.firestore = firestore; }

    public String sync(String uid, String displayName, String email, boolean emailVerified) {
        String username = username(displayName, email);
        var profile = firestore.collection("userProfiles").document(documentId(uid));
        try {
            if (username == null) {
                // A missing name must not keep an address that is no longer verified.
                profile.update(VERIFIED_EMAIL, FieldValue.delete()).get(10, TimeUnit.SECONDS);
            } else {
                Object verifiedEmail = emailVerified && EmailAddress.isValidMailbox(email) ? email : FieldValue.delete();
                profile.set(Map.of("uid", uid, "username", username, VERIFIED_EMAIL, verifiedEmail), SetOptions.merge())
                        .get(10, TimeUnit.SECONDS);
            }
            return username;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt(); throw new HouseholdStorageException(exception);
        } catch (ExecutionException exception) {
            if (username == null && exception.getCause() instanceof NotFoundException) return null;
            throw new HouseholdStorageException(exception);
        } catch (TimeoutException exception) { throw new HouseholdStorageException(exception); }
    }

    /** Reads the server-only address inside the caller's authorized reminder transaction. */
    public String verifiedEmail(Transaction transaction, String uid) {
        if (uid == null || uid.isBlank()) return null;
        var profile = firestore.collection("userProfiles").document(documentId(uid));
        try {
            var snapshot = transaction.get(profile).get(10, TimeUnit.SECONDS);
            if (!snapshot.exists() || !uid.equals(snapshot.get("uid"))) return null;
            return snapshot.get(VERIFIED_EMAIL) instanceof String email && EmailAddress.isValidMailbox(email)
                    ? email : null;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt(); throw new HouseholdStorageException(exception);
        } catch (ExecutionException | TimeoutException exception) { throw new HouseholdStorageException(exception); }
    }

    public static String username(String displayName, String email) {
        if (displayName != null && !displayName.isBlank()) return displayName.strip();
        if (email != null && email.indexOf('@') > 0) return email.substring(0, email.indexOf('@'));
        return null;
    }

    public static String documentId(String uid) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(uid.getBytes(StandardCharsets.UTF_8));
    }
}
