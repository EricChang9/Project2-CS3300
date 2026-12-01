package edu.group17.roommates.payment;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Validation that runs before any Firestore access, so the storage collaborators are absent. */
class PaymentRequestServiceTest {
    private static final Clock NOV_30 = Clock.fixed(Instant.parse("2026-11-30T12:00:00Z"), ZoneOffset.UTC);
    private final PaymentRequestService service = new PaymentRequestService(null, null, null, null, NOV_30);

    @ParameterizedTest
    @NullAndEmptySource
    void dueDateIsOptional(String value) {
        assertNull(service.parseDueDate(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-11-29", "2026-11-30", "2026-12-01", "2028-02-29", "2031-11-30"})
    void acceptsDueDatesFromYesterdayUtcThroughFiveYearsAhead(String value) {
        assertEquals(LocalDate.parse(value), service.parseDueDate(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-11-28", "2020-01-01", "2031-12-01", "9999-12-31"})
    void rejectsDueDatesOutsideTheAllowedWindow(String value) {
        assertBadRequest(() -> service.parseDueDate(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2027-02-29", "2026-13-01", "2026-12-32", "2026-1-05", "12/15/2026", "+2026-12-15",
            "2026-12-15 ", "tomorrow"})
    void rejectsMalformedAndImpossibleDates(String value) {
        assertBadRequest(() -> service.parseDueDate(value));
    }

    @Test
    void requestIdIsStablePerShareAndDistinctAcrossShares() {
        String id = PaymentRequestService.requestId("rent", "debtor/1");

        assertEquals(id, PaymentRequestService.requestId("rent", "debtor/1"));
        assertNotEquals(id, PaymentRequestService.requestId("rent", "debtor/2"));
        assertNotEquals(id, PaymentRequestService.requestId("utilities", "debtor/1"));
        // The separator keeps different expense/debtor splits of the same characters apart.
        assertNotEquals(PaymentRequestService.requestId("ab", "c"), PaymentRequestService.requestId("a", "bc"));
        assertTrue(PaymentFirestore.validResourceId(id), id);
    }

    @Test
    void rejectsSelfRequestsMissingCallersAndInvalidInputBeforeStorage() {
        assertStatus(HttpStatus.UNAUTHORIZED, () -> service.create("home", null, "rent", "debtor", null));
        assertStatus(HttpStatus.UNAUTHORIZED, () -> service.create("home", " ", "rent", "debtor", null));
        assertBadRequest(() -> service.create("home", "creditor", "rent", "creditor", null));
        assertBadRequest(() -> service.create("home", "creditor", "rent", " ", null));
        assertBadRequest(() -> service.create("home", "creditor", "rent", "debtor", "2026-11-01"));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create("home/other", "creditor", "rent", "debtor", null));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.create("home", "creditor", "../rent", "debtor", null));
        assertStatus(HttpStatus.NOT_FOUND, () -> service.find("home", "share/1", "creditor"));
        assertStatus(HttpStatus.UNAUTHORIZED, () -> service.list("home", null));
    }

    private static void assertBadRequest(Runnable call) {
        assertStatus(HttpStatus.BAD_REQUEST, call);
    }

    private static void assertStatus(HttpStatus expected, Runnable call) {
        var exception = assertThrows(ResponseStatusException.class, call::run);
        assertEquals(expected, exception.getStatusCode());
    }
}
