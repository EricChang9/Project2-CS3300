package edu.group17.roommates.discussion;

import com.google.cloud.Timestamp;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Opaque keyset cursor for descending timestamp and document-ID order within one discussion. */
record DiscussionCursor(String householdId, DiscussionParent parent, Timestamp createdAt, String messageId) {
    private static final int MAX_ENCODED_LENGTH = 640;

    static DiscussionCursor decode(String value, String householdId, DiscussionParent parent) {
        if (value == null) return null;
        if (value.isBlank() || value.length() > MAX_ENCODED_LENGTH) throw invalid();
        try {
            String decoded = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
            String[] parts = decoded.split("\n", -1);
            if (parts.length != 6 || !householdId.equals(parts[0]) || !parent.type().name().equals(parts[1])
                    || !parent.id().equals(parts[2]) || !parts[5].matches("[A-Za-z0-9_-]{1,128}")) {
                throw invalid();
            }
            var createdAt = Timestamp.ofTimeSecondsAndNanos(Long.parseLong(parts[3]), Integer.parseInt(parts[4]));
            return new DiscussionCursor(householdId, parent, createdAt, parts[5]);
        } catch (IllegalArgumentException exception) {
            throw invalid();
        }
    }

    String encode() {
        String value = householdId + "\n" + parent.type().name() + "\n" + parent.id() + "\n"
                + createdAt.getSeconds() + "\n" + createdAt.getNanos() + "\n" + messageId;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid discussion cursor");
    }
}
