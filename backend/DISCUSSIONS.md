# Discussion API

Household members can post and read messages on either of these routes using a Firebase ID token.

- `/api/households/{householdId}/expenses/{expenseId}/messages`
- `/api/households/{householdId}/payment-requests/{requestId}/messages`

`POST` takes a JSON object with one string field, `text`. Supply nonblank text of up to 2,000 UTF-16 code units. The backend trims edge whitespace, uses the authenticated UID and display claims for the sender, and saves a Firestore commit timestamp. A successful response is `201 Created` with `id`, `text`, `senderId`, `senderName`, and `createdAt`. The text is plain text and should be rendered as such.

`GET` returns `{ "items": [...], "nextCursor": "..." }`. `limit` defaults to 20 and accepts values from 1 to 50. The first page is the latest window of messages. Items within each page appear oldest first, ordered by timestamp and message ID. Pass the returned `nextCursor` as `cursor` to load the immediately older window and prepend it. A null cursor marks the end of the history. Treat cursors as opaque and use them only on the same household and parent thread. [Firestore cursor guide](https://firebase.google.com/docs/firestore/query-data/query-cursors)

Invalid text, extra request fields, invalid limits, and malformed or mismatched cursors return `400`. Missing authentication returns `401`. Missing parents, parents under another household, and access by a nonmember return `404`. The backend stores each thread in the parent document's `messages` subcollection. A successful append and its response read are separate, so reload the thread before retrying an append with an uncertain result.

The payment-request emulator tests seed a stored parent while its creation and query API remains tracked in issue #19.
