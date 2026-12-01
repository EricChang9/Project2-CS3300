package edu.group17.roommates.discussion;

import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.DocumentReference;
import com.google.cloud.firestore.DocumentSnapshot;
import com.google.cloud.firestore.FieldPath;
import com.google.cloud.firestore.FieldValue;
import com.google.cloud.firestore.Firestore;
import com.google.cloud.firestore.Query;
import com.google.cloud.firestore.TransactionOptions;
import edu.group17.roommates.household.HouseholdAccessGuard;
import edu.group17.roommates.household.HouseholdStorageException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

@Service
@ConditionalOnProperty(name = "app.firestore.enabled", havingValue = "true")
public class DiscussionService {
    public static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;
    private static final int MAX_TEXT_LENGTH = 2_000;
    private static final int MAX_SENDER_NAME_LENGTH = 128;
    private static final Pattern RESOURCE_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");
    private static final TransactionOptions READ_ONLY = TransactionOptions.createReadOnlyOptionsBuilder().build();

    private final Firestore firestore;
    private final HouseholdAccessGuard access;

    public DiscussionService(Firestore firestore, HouseholdAccessGuard access) {
        this.firestore = firestore;
        this.access = access;
    }

    public DiscussionMessage append(String householdId, DiscussionParent parent, String callerUid, String senderName,
                                    String text) {
        requireIdentity(callerUid);
        var parentRef = parentRef(householdId, parent);
        if (text == null || text.isBlank() || text.length() > MAX_TEXT_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message must be nonblank and at most 2000 characters");
        }

        var message = parentRef.collection("messages").document();
        var fields = Map.of("text", text.strip(), "senderId", callerUid,
                "senderName", displayName(senderName, callerUid), "createdAt", FieldValue.serverTimestamp());
        await(firestore.runTransaction(transaction -> {
            access.requireResource(transaction, householdId, callerUid, parentRef);
            transaction.create(message, fields);
            return null;
        }));

        // Read back the committed Firestore timestamp used by the pagination query.
        return toMessage(await(message.get()));
    }

    public DiscussionPage list(String householdId, DiscussionParent parent, String callerUid, int limit, String cursorValue) {
        requireIdentity(callerUid);
        var parentRef = parentRef(householdId, parent);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Message limit must be between 1 and 50");
        }

        return await(firestore.runTransaction(transaction -> {
            access.requireResource(transaction, householdId, callerUid, parentRef);
            var cursor = decodeCursor(cursorValue, householdId, parent);
            Query query = parentRef.collection("messages")
                    .orderBy("createdAt", Query.Direction.DESCENDING)
                    .orderBy(FieldPath.documentId(), Query.Direction.DESCENDING)
                    .limit(limit + 1);
            if (cursor != null) query = query.startAfter(cursor.createdAt(), cursor.messageId());

            var documents = await(transaction.get(query)).getDocuments();
            var window = documents.subList(0, Math.min(limit, documents.size()));
            String nextCursor = null;
            if (documents.size() > limit) {
                var oldest = window.getLast();
                nextCursor = new DiscussionCursor(householdId, parent, oldest.getTimestamp("createdAt"), oldest.getId())
                        .encode();
            }
            return new DiscussionPage(window.reversed().stream().map(DiscussionService::toMessage).toList(), nextCursor);
        }, READ_ONLY));
    }

    private DocumentReference parentRef(String householdId, DiscussionParent parent) {
        if (!validId(householdId) || parent == null || parent.type() == null || !validId(parent.id())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Discussion parent not found");
        }
        return firestore.collection("households").document(householdId)
                .collection(parent.type().collection()).document(parent.id());
    }

    private static boolean validId(String id) {
        return id != null && RESOURCE_ID.matcher(id).matches();
    }

    private static DiscussionCursor decodeCursor(String value, String householdId, DiscussionParent parent) {
        try {
            return DiscussionCursor.decode(value, householdId, parent);
        } catch (IllegalArgumentException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid discussion cursor");
        }
    }

    private static void requireIdentity(String uid) {
        if (uid == null || uid.isBlank()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    }

    private static String displayName(String senderName, String uid) {
        String name = senderName == null || senderName.isBlank() ? uid : senderName.strip();
        int length = name.codePointCount(0, name.length());
        return name.substring(0, name.offsetByCodePoints(0, Math.min(length, MAX_SENDER_NAME_LENGTH)));
    }

    private static DiscussionMessage toMessage(DocumentSnapshot document) {
        var timestamp = document.getTimestamp("createdAt");
        String text = document.getString("text");
        String senderId = document.getString("senderId");
        String senderName = document.getString("senderName");
        if (timestamp == null || text == null || senderId == null || senderName == null) {
            throw new IllegalStateException("Stored discussion message fields are invalid");
        }
        return new DiscussionMessage(document.getId(), text, senderId, senderName,
                Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos()));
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
