# Payment-request frontend

This UI uses the payment-request creation and query API from Issue #19, documented in [backend/PAYMENT_REQUESTS.md](../backend/PAYMENT_REQUESTS.md).

The frontend expects these authenticated, household-scoped endpoints:

- `GET /api/households/{householdId}/payment-requests` returns `{ "items": [ ... ] }` with the requests visible to the current household member.
- `POST /api/households/{householdId}/payment-requests` accepts `{ "expenseId": "...", "debtorId": "...", "dueDate": "YYYY-MM-DD" }`. `dueDate` may be omitted. The backend derives the creditor, amount, and currency from the stored expense share.
- `GET /api/households/{householdId}/payment-requests/{requestId}` returns an authorized request detail.

Each returned request must include `id`, `expenseId`, `creditorId`, `debtorId`, `amountCents`, `currency`, `dueDate`, and `status` (`OUTSTANDING` or `PAID`). Returning `expenseDescription` allows the UI to display the expense name; otherwise it falls back to `expenseId`.

The backend remains responsible for authorization, validating unsettled shares and due dates, preventing duplicate active requests, and transitioning to paid status. The frontend hides obviously ineligible actions and handles 400, 403, 404, and 409 responses.

## Mock payments

Expense entry defaults to **Automatically send payment requests**. When the
signed-in user is the payer, saving sends a request for each other current
household participant with a positive share in the saved server response.
Uncheck the option to request shares later. When someone else paid, the option
is disabled because only that payer can request payment.

The expense saves before requests are sent. A partial failure keeps the expense
and successful requests, identifies the remaining housemates, and offers
**Retry failed requests** without saving another expense. Existing active
requests count as ready after an uncertain response. Requests have no due date
by default and do not send Gmail reminders or transfer money.

An authenticated debtor can select a simulated success or failure on an outstanding request. The form sends only the scenario to `POST /api/households/{householdId}/payment-requests/{requestId}/pay` with an `Idempotency-Key` header. The simulation transfers no money.

A `SUCCEEDED` receipt shows the request as paid and refreshes the request list, details, and household balances. A `FAILED` receipt leaves the request outstanding and allows a new attempt. If the result is unknown after a transport or server error, Retry payment sends the original scenario and key.

## Gmail and reminders

The workspace's **Settings** tab (`#settings`) shows Gmail connection status and provides connect, reconnect, and disconnect controls, next to the account details and Sign out. The browser includes same-origin credentials on the connect request so the backend can set the consent binding cookie. When the callback returns to the workspace (`/?gmail=...`), the app opens the Settings tab, shows the consent outcome, and reads the current connection status from the backend. On a request's detail view, the "Connect Gmail to send reminders" link opens the Settings tab.

An outstanding request shows reminder controls on its creditor's detail view. Sending requires a Gmail connection. A pending or interrupted reminder uses the same idempotency key when checked again, including after a reload in the same tab. A confirmed retryable failure starts a new attempt when the creditor chooses Retry reminder. When delivery is unconfirmed, Check reminder status replays the existing attempt.

Run the focused UI tests from the `frontend` directory with `npm test -- src/paymentRequests src/gmail`. Run `npm test` and `npm run build` before merging.
