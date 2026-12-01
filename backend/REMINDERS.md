# Payment request reminders

Send an authenticated `POST /api/households/{householdId}/payment-requests/{requestId}/reminders` with a Firebase ID token and an `Idempotency-Key` header. The request needs no JSON body. The backend checks the caller's household membership, creditor role, and the stored request's `OUTSTANDING` status before claiming an attempt. It uses each participant's latest verified email from their `/api/me` profile sync. For Gmail, the creditor's verified address must be the address of the connected Gmail mailbox or one of its verified send-as aliases. [Gmail provider setup](GMAIL_OAUTH.md)

| HTTP status | Meaning |
| --- | --- |
| `200` | Completed attempt or replay of its receipt |
| `202` | An attempt for this key is in progress |
| `400` | Idempotency key is missing or invalid |
| `401` | Firebase authentication is required |
| `403` | The caller is a household member but is not the request creditor |
| `404` | The household or request is unavailable to the caller |
| `409` | The request is no longer outstanding and the key has no previous receipt |
| `422` | The creditor or debtor needs a valid verified email |
| `503` | The reminder storage operation could not be confirmed |

A receipt includes `id`, `requestId`, `pending`, `result`, and `retryable`. While `pending` is true, `result` is null. Completed results use the email provider outcomes. `AUTHORIZATION_REQUIRED`, `THROTTLED`, and `UNAVAILABLE` are retryable after the condition is resolved. Retrying a completed failure requires a fresh key. The payment request stays unchanged. [Email outcomes](GMAIL_OAUTH.md#email-provider)

## Idempotency and delivery

Use 1–128 ASCII characters from letters, digits, `.`, `_`, `~`, and `-` as the key. Reuse the original key for retries of the same reminder, including a request timeout or `503`. Keys are scoped to the creditor and payment request. A new key represents a deliberate new attempt.

Firestore commits the claim before the observer can deliver the message. The observer checks the request again and moves the attempt into dispatching state in a second transaction. If payment has already committed at that check, the attempt ends as `REJECTED`. A payment can still commit while an eligible reminder's email is in flight. Gmail's acceptance and Firestore's outcome write are separate operations.

A transport failure can occur after Gmail accepts the message. The adapter reports `DELIVERY_UNCONFIRMED`, and reusing the same key only reads the original attempt. An attempt still unfinished after two minutes also reports `DELIVERY_UNCONFIRMED`. Sending with a fresh key after an uncertain result can deliver a duplicate. Confirm the previous disposition before starting another attempt.

Reminders save the caller UID, state, timestamps, and provider outcome under the payment request's `reminderAttempts` collection. Contact addresses and message contents stay out of attempt records and receipts. Local development uses the simulated email provider. The emulator tests seed payment requests while the creation and query endpoints are tracked in issue #19.
