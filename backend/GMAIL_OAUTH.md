# Gmail OAuth

A Firebase-signed-in user can authorize a Gmail account for future reminder sending. Gmail consent uses the single scope `https://www.googleapis.com/auth/gmail.send`. [Gmail scope reference](https://developers.google.com/workspace/gmail/api/auth/scopes)

## Google and backend configuration

Enable the Gmail API, configure the OAuth consent screen and audience, and create a Google OAuth **Web application** client. Register the exact callback URL, such as `https://app.example.com/api/gmail/callback` in production or `http://localhost:8080/api/gmail/callback` for local development. Use the same browser origin for the connect request and callback. When using the Vite proxy, register the callback on the Vite origin. Configure test users or complete Google's verification as required for your audience. [Google web-server OAuth configuration](https://developers.google.com/identity/protocols/oauth2/web-server)

Enable Firebase authentication and Firestore as described in [the backend README](README.md). Gmail is disabled by default. Set the following variables on the backend when enabling it.

| Variable | Value |
| --- | --- |
| `GMAIL_OAUTH_ENABLED` | `true` |
| `GMAIL_OAUTH_CLIENT_ID` | Google OAuth web application client ID |
| `GMAIL_OAUTH_CLIENT_SECRET` | Client secret from your secret manager |
| `GMAIL_OAUTH_REDIRECT_URI` | Registered `/api/gmail/callback` URL on HTTPS or local loopback HTTP |
| `GMAIL_OAUTH_TOKEN_ENCRYPTION_KEY` | Base64-encoded 32-byte random key from your secret manager |

## HTTP flow

1. Send `POST /api/gmail/connect` with a Firebase ID token in the `Authorization` header and browser credentials set to `same-origin`. Navigate the same browser to the returned `authorizationUrl`. Connect sets a short-lived HttpOnly, SameSite=Lax cookie. The production cookie is Secure and host-only.
2. Google returns the browser to `GET /api/gmail/callback`. The backend consumes the one-time state after checking the cookie, initiator, expiration, and connection revision. The browser then goes to `/?gmail=connected`, `denied`, `invalid-state`, `reauthorization-required`, or `provider-unavailable`. These values report the callback outcome. Fetch the authenticated connection endpoint for the stored status.
3. `GET /api/gmail/connection` with a Firebase ID token returns a `status` of `DISCONNECTED`, `CONNECTED`, or `REAUTHORIZATION_REQUIRED`. A connected account remains connected while its access token can be refreshed. A rejected refresh clears the credentials and marks the connection for reauthorization. Start connect again to obtain new consent.
4. `DELETE /api/gmail/connection` with a Firebase ID token clears the local credentials and returns `status: DISCONNECTED`. Its `revocation` value is `CONFIRMED` if Google confirmed revocation, `UNCONFIRMED` if revocation failed or the stored credentials were unreadable, or `NOT_ATTEMPTED` if there was no stored grant. An unconfirmed grant can be revoked from the user's Google Account. [Google token revocation](https://developers.google.com/identity/protocols/oauth2/web-server#tokenrevoke)

`GmailOAuthService.accessToken(uid)` is the backend interface for an authorized sender. It refreshes near expiry and persists the resulting credentials only if the connection still matches the revision it read. API responses contain no access tokens or refresh tokens.

## Token protection

Keep the client secret and encryption key in a production secret manager and inject them only into the backend runtime. Use separate keys and OAuth clients per environment, and avoid persisting secrets in source, images, frontend configuration, shell history, and logs. All instances sharing a Firestore database must use the same encryption key. Plan key rotation with re-encryption or require reconnection after clearing the old grants.

The backend stores OAuth credentials and the temporary PKCE verifier encrypted with AES-GCM. Restrict Firestore IAM to the required backend service accounts and keep client access denied. Configure a Firestore TTL policy on `gmailOAuthStates.expiresAt` to clean up abandoned consent flows. The backend rejects expired state independently of TTL cleanup. Exclude callback query strings, authorization and cookie headers, and OAuth request or response bodies from reverse proxy, tracing, and application logs. [Firestore TTL configuration](https://cloud.google.com/firestore/docs/ttl)

The test suite uses fake OAuth responses and the Firestore emulator. No Google credentials are needed to run it.
