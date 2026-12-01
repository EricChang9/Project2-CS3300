package edu.group17.roommates.payment;

import java.time.Instant;
import java.util.List;

/** A payment request as returned to its debtor or creditor; amounts are integer cents. */
public record PaymentRequestView(String id, String householdId, String expenseId, String expenseDescription,
                                 String creditorId, String debtorId, long amountCents, String currency,
                                 String dueDate, String status, Instant createdAt, Instant paidAt) {

    public record Page(List<PaymentRequestView> items) {
        public Page {
            items = List.copyOf(items);
        }
    }
}
