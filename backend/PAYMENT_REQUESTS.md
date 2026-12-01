# Payment requests API

All endpoints require a Firebase bearer token, and the caller must be a member of the household.

| Method | Path | Result |
| --- | --- | --- |
| `POST` | `/api/households/{householdId}/payment-requests` | `201` with the created request |
| `GET` | `/api/households/{householdId}/payment-requests` | `{ "items": [...] }`, newest first |
| `GET` | `/api/households/{householdId}/payment-requests/{requestId}` | One request |

## Creating a request

Send `{"expenseId": "...", "debtorId": "...", "dueDate": "YYYY-MM-DD"}`. `dueDate` is optional.
The token supplies the creditor. The server reads the stored expense and the debtor's share to get
the amount and currency. Client-supplied amounts, currencies, and creditors are ignored.

| Status | When |
| --- | --- |
| `400` | Self-request, zero share, share already settled, invalid or past due date, missing fields |
| `403` | The caller is a member but did not pay for the expense |
| `404` | Unknown or other-household expense, debtor not a participant or member, caller not a member |
| `409` | An `OUTSTANDING` request already exists for this share |

A due date may be today (one day of leeway allows for time zones behind UTC) and at most five
years ahead. It is stored as a calendar date with no time-zone conversion.

"Already settled" means the debtor's outstanding balance to the creditor in that currency is less than the
share. This uses the same balance check as mock payments, so the API never creates a request that couldn't
be paid. A request that has been `PAID` also counts as settled.

## Duplicate prevention

The request document ID is `share-` plus the SHA-256 of the expense ID and debtor ID, so each share maps
to exactly one document. Creation runs in a Firestore transaction that reads that document and then
`create`s it. Firestore `create` never overwrites, so of two simultaneous submissions only one commits.
The other is retried and sees the existing request (`409`). If its commit fails instead, the service re-reads
the document and also returns `409`. A successful creation publishes `PaymentRequestCreated` to
notification observers once, after commit.

## Reading requests

The list and detail endpoints only return requests where the caller is the debtor or the creditor.
Other household members get `404` for a request's detail, the same as for a missing request.
Each request includes `id`, `householdId`, `expenseId`, `expenseDescription` (current expense description,
or `null` if the expense is gone), `creditorId`, `debtorId`, `amountCents`, `currency`, `dueDate`
(or `null`), `status` (`OUTSTANDING` or `PAID`), `createdAt`, and `paidAt` (or `null`).

## Tests

`PaymentRequestServiceTest` and `PaymentRequestControllerTest` run without Firestore. With the emulator on
`127.0.0.1:8081`, run `FIRESTORE_EMULATOR_HOST=127.0.0.1:8081 ./mvnw -Dtest=PaymentRequestApiIntegrationTest test`
from `backend` for creation, due dates, duplicates (including concurrent submissions), and cross-household access.
