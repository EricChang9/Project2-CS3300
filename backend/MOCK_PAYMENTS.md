# Mock payment gateway

`PaymentGateway` defines a small backend contract that accepts a positive amount in integer cents and returns a `PaymentResult` with an attempt reference and status.

`MockPaymentGateway` is a local implementation for testing and development. It **does not charge money**, call Stripe or any other payment provider, access the network, or require credentials. It does not persist attempts or change payment-request or household balances.

Choose the outcome explicitly when creating the mock:

```java
PaymentGateway gateway = new MockPaymentGateway(PaymentStatus.SUCCEEDED);
PaymentResult result = gateway.attempt(1250);
```

Use `PaymentStatus.FAILED` to simulate a failed payment. The chosen outcome is returned for every valid attempt on that mock instance. References are predictable (`mock-attempt-1`, `mock-attempt-2`, etc.) and are unique only within a single instance; they are not durable transaction IDs. Invalid amounts (zero or negative cents) throw `IllegalArgumentException` without creating an attempt. A missing scenario is also rejected.

Run the JUnit tests from the `backend` directory:

```powershell
.\mvnw.cmd "-Dtest=MockPaymentGatewayTest" test
```

## Pay a stored request

Send a Firebase ID token and an `Idempotency-Key` header with a request to
`POST /api/households/{householdId}/payment-requests/{requestId}/pay`. The JSON body
is `{"scenario":"SUCCEEDED"}` or `{"scenario":"FAILED"}`. The API takes the amount,
currency, and recipient from the stored request. Only the authenticated debtor can pay.

Both scenarios return HTTP 200 with an attempt receipt. Its `id` identifies the
stored attempt, `status` is `SUCCEEDED` or `FAILED`, and `settlementId` is present
on success. Success updates the request to `PAID` and records a settlement in the
same transaction. Failure records the attempt and leaves the request and balance
outstanding.

Use a new key for each intentional attempt and reuse it when retrying that same
request and scenario. Keys are scoped to the authenticated debtor in the household
and accept 1–128 characters from `A–Z`, `a–z`, `0–9`, `.`, `_`, `~`, and `-`.
Replays return the original receipt. A changed request or scenario with the same
key, a new attempt on a paid request, or a debt that has already been reduced
below the request amount returns HTTP 409.

The endpoint consumes documents written by the payment-request API in GitHub issue
#19. Store requests under `households/{householdId}/paymentRequests/{requestId}`
with `householdId`, `debtorId`, `creditorId`, `currency`, `amountCents` (integer),
and `status` (`OUTSTANDING` or `PAID`). Issue #19 supplies the creation and query
endpoints. The emulator tests seed these documents directly.

## Payment notification events

Register a Spring bean implementing `PaymentNotificationObserver` to receive
typed `PaymentNotification` events. Both event types include the household and
request IDs, debtor and creditor IDs, currency, and amount in cents.

- `PaymentRequestCreated` includes the expense ID and optional due date. Its ID
  is `payment-request-created:{householdId}:{requestId}`.
- `PaymentSucceeded` includes the attempt and settlement IDs. Its ID is
  `payment-succeeded:{householdId}:{requestId}`.

The payment endpoint publishes `PaymentSucceeded` after Firestore commits a new
successful attempt. Issue #19's creation API can use `PaymentRequestCreation.create`.
Its transaction callback authorizes the caller, derives request data from the
stored expense share, and validates that the request can be created. The creation
method writes an `OUTSTANDING` request and publishes `PaymentRequestCreated` after
Firestore acknowledges the commit.

Firestore may rerun transaction callbacks. Dispatch runs once after a successful
return from the transaction. Rollbacks, failed mock payments, and idempotent
payment replays produce no event. Delivery is synchronous and best effort. Each
observer runs independently, and an observer exception leaves the committed
change intact. A process exit or lost commit acknowledgment can prevent delivery.
There is no automatic redelivery. Observers can use `eventId` as a deduplication key.
