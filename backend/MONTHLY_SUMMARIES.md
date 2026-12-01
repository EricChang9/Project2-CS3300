# Monthly spending summary API

`GET /api/households/{householdId}/expenses/summary?month=YYYY-MM` returns expenses for one household in the selected calendar month. A valid Firebase bearer token is required and the caller must be a household member. Nonmembers cannot read another household's totals.

Expense creation stores `expenseDate` as an ISO `LocalDate` (`YYYY-MM-DD`) and `category` as an `ExpenseCategory` code. The summary uses `expenseDate`, **not** `createdAt` or the payment/settlement date. The date range is inclusive of the first day and exclusive of the first day of the next month. A December summary includes December 31 and excludes January 1, including across year boundaries. Since `expenseDate` is a date without a time or timezone, no UTC or local timezone conversion occurs. The reporting month is the month of the explicitly selected expense date.

Each currency has `currency`, `totalCents`, `personalShareCents`, `expenseCount`, and `categories`. Each category has `category`, `totalCents`, and `personalShareCents`. All amounts are integer minor units (cents). `totalCents` sums the full household expense amounts, while `personalShareCents` sums the authenticated caller's saved per-expense shares. The payer may be different from the caller or may not participate in the split; paying does not automatically count as the payer's personal share. An expense that does not include the caller has a personal share of zero.

The per-currency totals are the grand totals for that currency. Different currencies are never added together. Category entries appear only when the category has expenses. A month with no expenses returns `{"month":"2026-11","currencies":[]}`. Settlements and payment requests do not create additional spending and are excluded.

Example response:

```json
{
  "month": "2026-11",
  "currencies": [
    {
      "currency": "USD",
      "totalCents": 3000,
      "personalShareCents": 1200,
      "expenseCount": 2,
      "categories": [
        { "category": "HOUSING", "totalCents": 2500, "personalShareCents": 1000 },
        { "category": "GROCERIES", "totalCents": 500, "personalShareCents": 200 }
      ]
    }
  ]
}
```

The query reads only `households/{householdId}/expenses` with a range filter on `expenseDate`. Firestore's default single-field index on `expenseDate` supports this query, so no new composite index is required. The existing `firestore.indexes.json` remains unchanged. The caller's persisted share documents are read from each matching expense's `shares` subcollection.

Run `./mvnw -Dtest=ExpenseServiceTest,ExpenseControllerTest test` for unit/API tests. For Firestore integration coverage, start the emulator at `127.0.0.1:8081`, set `FIRESTORE_EMULATOR_HOST=127.0.0.1:8081`, and run `./mvnw -Dtest=ExpenseIntegrationTest test` from `backend`.
