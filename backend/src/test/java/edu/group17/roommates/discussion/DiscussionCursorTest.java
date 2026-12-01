package edu.group17.roommates.discussion;

import com.google.cloud.Timestamp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static edu.group17.roommates.discussion.DiscussionParent.Type.EXPENSE;
import static edu.group17.roommates.discussion.DiscussionParent.Type.PAYMENT_REQUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiscussionCursorTest {
    private static final String HOUSEHOLD = "home";
    private static final DiscussionParent PARENT = new DiscussionParent(EXPENSE, "shared-id");
    private static final Timestamp CREATED_AT = Timestamp.ofTimeSecondsAndNanos(1_795_689_600, 123_456_789);

    @Test
    void roundTripsAllTimestampPrecisionAndTheMessageId() {
        var cursor = new DiscussionCursor(HOUSEHOLD, PARENT, CREATED_AT, "message_1-a");
        String encoded = cursor.encode();

        assertTrue(encoded.matches("[A-Za-z0-9_-]+"));
        assertEquals(cursor, DiscussionCursor.decode(encoded, HOUSEHOLD, PARENT));
    }

    @Test
    void acceptsTheLongestSupportedIds() {
        String household = "h".repeat(128);
        var parent = new DiscussionParent(PAYMENT_REQUEST, "p".repeat(128));
        var cursor = new DiscussionCursor(household, parent, Timestamp.MAX_VALUE, "m".repeat(128));

        assertEquals(cursor, DiscussionCursor.decode(cursor.encode(), household, parent));
    }

    @Test
    void refusesUseInAnotherHouseholdOrDiscussion() {
        String cursor = new DiscussionCursor(HOUSEHOLD, PARENT, CREATED_AT, "message").encode();

        assertThrows(IllegalArgumentException.class, () -> DiscussionCursor.decode(cursor, "other-home", PARENT));
        assertThrows(IllegalArgumentException.class, () -> DiscussionCursor.decode(cursor, HOUSEHOLD,
                new DiscussionParent(EXPENSE, "another-id")));
        assertThrows(IllegalArgumentException.class, () -> DiscussionCursor.decode(cursor, HOUSEHOLD,
                new DiscussionParent(PAYMENT_REQUEST, PARENT.id())));
    }

    @Test
    void distinguishesAnAbsentCursorFromMalformedInput() {
        assertNull(DiscussionCursor.decode(null, HOUSEHOLD, PARENT));
        assertThrows(IllegalArgumentException.class, () -> DiscussionCursor.decode("", HOUSEHOLD, PARENT));
        assertThrows(IllegalArgumentException.class, () -> DiscussionCursor.decode("%%%", HOUSEHOLD, PARENT));
        assertThrows(IllegalArgumentException.class, () -> DiscussionCursor.decode("x".repeat(641), HOUSEHOLD, PARENT));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-a-number\n0\nmessage",
            "-62135596801\n0\nmessage",
            "253402300800\n0\nmessage",
            "1\n-1\nmessage",
            "1\n1000000000\nmessage",
            "1\n0\nparent/message",
            "1\n0\n",
            "1\n0\nmessage\ntrailing-data",
    })
    void rejectsMalformedTimestampOrMessageId(String payload) {
        String raw = HOUSEHOLD + "\n" + PARENT.type().name() + "\n" + PARENT.id() + "\n" + payload;
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));

        var error = assertThrows(IllegalArgumentException.class,
                () -> DiscussionCursor.decode(encoded, HOUSEHOLD, PARENT));
        assertEquals("Invalid discussion cursor", error.getMessage());
    }
}
