# Fair Share | Group 17's Project 2

Fair Share is a web app for roommates who share expenses. Housemates create a household, invite each other with a code, record shared bills with equal or custom splits, and see who owes whom. They can request payment for a share, mark requests paid through a simulated payment, discuss individual charges, and review monthly spending by category, all without separate spreadsheets and group chats. It has a React frontend and a Spring Boot backend, stores data in Cloud Firestore, and deploys to Google Cloud Run. No real money is transferred.

## Project links

- **Live application (GCP):** https://roommate-expenses-844512724242.us-east1.run.app/
- **Project 2 Report (GitHub Pages):** https://ericchang9.github.io/Project2-CS3300/
- **[Release Notes](#release-notes)**
- **[Install Guide](#install-guide)**

## Team

| Project member | GitHub account |
| --- | --- |
| Robert Ives | [@mnfu](https://github.com/mnfu) |
| Yitian Yu | [@YitianYu69](https://github.com/YitianYu69) |
| Eric Chang | [@EricChang9](https://github.com/EricChang9) |
| Joseph Huang | [@huangjoseph45](https://github.com/huangjoseph45) |
| Georgii Miskovets | [@georgii-miskovets](https://github.com/georgii-miskovets) |

## Release Notes

### New features

| MMF | Status | What is included |
| --- | --- | --- |
| 1. Accounts and households | Complete | Email/password registration and sign-in, household creation, reusable invitation codes that expire after 48 hours, and member-only access |
| 2. Expense splitting and balances | Complete | Description, amount, payer, participants, category and date; validated equal/custom splits; expense history and details; net balances |
| 3. Payment requests and email reminders | Complete | Outstanding shares, automatic or manual requests, optional due dates, payment tracking, Gmail connection, and manual reminders. Reminders need verified emails, but the app has no verification step (see known defects) |
| 4. Payments and settlements | Complete | A Pay button marks a request paid and updates balances, with protection against double settlement. Simulated failure works through the API but cannot be triggered in the UI |
| 5. Internal messaging | Complete | Discussion threads on expenses and payment requests with sender and timestamp |
| 6. Spending summaries | Complete | Monthly household totals by category and the signed-in member's personal share |

Also in this release: a Settings tab, dark mode, a separate Add expense screen, a housemates dropdown, and automated Cloud Run deployment.

### Bug fixes

- Invalid and expired invitation codes now return their real status (404/410) instead of always 403, so the join form can show a specific message (`775f4e1`).
- Replaced the misleading backend-connected indicator with a message shown only when the connection fails, with retries (`1625c0f`).
- Removed an unnecessary Firestore index that production rejected, which failed deployment (`e93d47b`).
- Allowed authenticated settlement requests that the security rules had blocked (`3ce3d01`).
- Restored the monthly spending panel missing from the household page (`7368f7c`).
- Fixed Playwright compatibility on the Ubuntu CI runner (`bf43348`).
- Fixed unreliable balance, housemates dropdown, and monthly spending tests and the expense history alert test (`bf9b636`, `a17680b`, `176216a`, `fbb0c31`).

### Known bugs and defects

- **Email verification is missing.** Reminders require verified emails for both people, but the app never sends a verification email. Accounts registered only through the app therefore cannot send or receive reminders (HTTP 422).
- **Reminders are manual.** They are not scheduled around due dates. Email is simulated unless Gmail is configured.
- **Uncertain reminder delivery.** If Gmail's response is lost, the result is "delivery unconfirmed"; starting a new attempt can send a duplicate.
- **Simulated payment failure is API-only.** The Pay button always requests a successful outcome. Payments never move real money.
- **Expenses cannot be edited or deleted** after they are saved.
- **Invitation codes cannot be revoked** before they expire. Invitations use codes, not links.
- **No password reset or social sign-in.**
- **Limited currency support.** Only currencies with two decimal digits are accepted, and currencies are not converted.
- **Cold starts.** The Cloud Run service scales to zero, so the first request after inactivity can take several seconds.

## Install Guide

### Prerequisites

- Windows, macOS, or Linux, with a modern browser. No special hardware is required.
- Git.
- Node.js **22.12 or newer within Node 22**, with npm (`.nvmrc` selects Node 22).
- JDK **21**, with `JAVA_HOME` pointing to it. Maven is downloaded by the included wrapper.
- Internet access for dependencies and Firebase sign-in.
- A Firebase project with Email/Password sign-in enabled and a registered web app.
- Firebase CLI for the local Firestore emulator: `npm install -g firebase-tools`.
- Optional: Docker for the combined image; `gcloud` and a billing-enabled GCP project for deployment.

Check your tools:

```sh
git --version
node --version
java -version
firebase --version
```

If you use nvm, run `nvm install 22` and `nvm use` from the repository root. On macOS, select JDK 21 in each backend terminal:

```sh
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
export PATH="$JAVA_HOME/bin:$PATH"
```

### Dependencies

| Area | Libraries and services | How they are installed |
| --- | --- | --- |
| Frontend | React 19, Firebase Web SDK 12, Vite 8 | `npm ci` in `frontend/` |
| Frontend tests | Vitest, React Testing Library, jsdom | `npm ci` in `frontend/` |
| Browser tests | Playwright | `npm ci` in `frontend/e2e/` |
| Backend | Spring Boot 4.1.1, Spring Security, Google Cloud Firestore client, Angus Mail | Maven wrapper |
| Sign-in | Firebase Authentication | Enable in the Firebase console |
| Database | Cloud Firestore | Emulator locally; created by the GCP setup script |
| Email (optional) | Gmail REST API and Google OAuth | [Gmail setup](backend/GMAIL_OAUTH.md) |
| Hosting | Cloud Run, Artifact Registry, Secret Manager (Gmail only) | [Deployment guide](DEPLOY.md) |

### Download

```sh
git clone https://github.com/EricChang9/Project2-CS3300.git
cd Project2-CS3300
```

### Build

Configure the [frontend environment](#installation-and-configuration) before the frontend build, since Vite includes those values in the bundle. Run each block from the repository root.

```sh
cd backend
./mvnw verify
```

```sh
cd frontend
npm ci
npm test
npm run build
```

On Windows, use `mvnw.cmd` instead of `./mvnw`. Output is written to `backend/target/` and `frontend/dist/`. Firestore integration tests are skipped unless the emulator is configured.

### Installation and configuration

1. In the Firebase console, enable Email/Password under **Authentication** and register a web app.
2. From the repository root, copy the example environment files:

   ```sh
   cp frontend/.env.example frontend/.env
   cp backend/.env.example backend/.env
   ```

3. Fill in the four `VITE_FIREBASE_*` values in `frontend/.env`.
4. In `backend/.env`, set `FIREBASE_AUTH_PROJECT_ID` to the same Firebase project ID. Keep the emulator settings for local use.

No directories need to be created by hand.

| Variable | Used by | Purpose |
| --- | --- | --- |
| `VITE_FIREBASE_API_KEY`, `VITE_FIREBASE_AUTH_DOMAIN`, `VITE_FIREBASE_PROJECT_ID`, `VITE_FIREBASE_APP_ID` | Frontend build | Public Firebase web configuration |
| `API_PROXY_TARGET` | Vite dev server | Backend address; default `http://127.0.0.1:8080` |
| `PORT` | Backend | Server port; default `8080` |
| `FIRESTORE_ENABLED` | Backend | Must be `true` for household features; default `false` |
| `GOOGLE_CLOUD_PROJECT` | Backend | Firestore project ID; `demo-roommate-expenses` locally |
| `FIRESTORE_EMULATOR_HOST` | Backend | `127.0.0.1:8081` locally; unset in production |
| `FIREBASE_AUTH_PROJECT_ID` | Backend | Project that issues sign-in tokens; defaults to `GOOGLE_CLOUD_PROJECT` |
| `EMAIL_PROVIDER` | Backend | `fake` (default) or `gmail` |
| `GMAIL_OAUTH_ENABLED`, `GMAIL_OAUTH_CLIENT_ID`, `GMAIL_OAUTH_REDIRECT_URI` | Backend | Optional Gmail configuration |
| `GMAIL_OAUTH_CLIENT_SECRET`, `GMAIL_OAUTH_TOKEN_ENCRYPTION_KEY` | Backend | Optional Gmail **secrets** |

#### Keeping secrets out of the repository

Never commit passwords, private API keys, access tokens, OAuth secrets, or service-account files.

- **Locally:** supply settings through environment variables. `.env` files are ignored by Git; commit only `.env.example` files without secret values.
- **Frontend:** never put secrets in `VITE_*` variables, which are visible in the browser. The Firebase web values are public identifiers; the backend enforces access.
- **On GCP:** Gmail secrets are stored in **Secret Manager** and injected by Cloud Run. GitHub Actions signs in through Workload Identity Federation, and the app uses its runtime service account, so no key files are needed.
- **If a secret is exposed:** revoke or rotate it immediately. Deleting the file does not remove it from Git history.

### Run

#### Locally

Terminal 1, Firestore emulator, from the repository root:

```sh
firebase emulators:start --only firestore --project demo-roommate-expenses
```

Terminal 2, backend, from the repository root. Spring Boot does not load `.env` by itself:

```sh
cd backend
set -a; source .env; set +a
./mvnw spring-boot:run
```

On Windows PowerShell, set the variables in the shell instead:

```powershell
cd backend
$env:FIRESTORE_ENABLED = "true"
$env:GOOGLE_CLOUD_PROJECT = "demo-roommate-expenses"
$env:FIRESTORE_EMULATOR_HOST = "127.0.0.1:8081"
$env:FIREBASE_AUTH_PROJECT_ID = "your-firebase-project-id"
.\mvnw.cmd spring-boot:run
```

Terminal 3, frontend, from the repository root:

```sh
cd frontend
npm ci
npm run dev
```

Open **http://127.0.0.1:5173**. If Firebase rejects this host, add `127.0.0.1` under **Authentication → Settings → Authorized domains**. Check the backend with `curl --fail http://127.0.0.1:8080/api/health`; it should report `"status":"UP"`.

Emulator data is cleared when the emulator stops.

#### Deployed to GCP

Pushes to `main` that pass CI deploy automatically through [GitHub Actions](.github/workflows/deploy.yml). The workflow builds one Docker image serving both React and the API, pushes it to Artifact Registry, deploys the Firestore rules and indexes, deploys to Cloud Run, and checks `/api/health`.

For a new environment, run the one-time setup, then add the repository variables it prints and the Firebase web values:

```sh
gcloud auth login
PROJECT_ID=<your-firebase-project-id> ./scripts/gcp-setup.sh
```

See [DEPLOY.md](DEPLOY.md) for the full steps, including authorizing the Cloud Run domain for sign-in, Gmail secrets, logs, and rollback.

### Troubleshooting

| Problem | Fix |
| --- | --- |
| `node:util` does not export `styleText`, or unsupported Node version | Switch to Node 22.12+, then rerun `npm ci` in `frontend/` |
| Wrong Java version | Check `JAVA_HOME` and `./mvnw -version`; Maven may use a different JDK |
| Dependency downloads fail | Check access to npm and Maven Central, then retry |
| Port already in use | Stop the other process. The app uses 5173, 8080, and 8081 (emulator). If you change `PORT`, also update `API_PROXY_TARGET` and restart Vite |
| "We're having trouble connecting." | Check the backend terminal, `/api/health`, and `API_PROXY_TARGET` |
| Account form is disabled | Set all four `VITE_FIREBASE_*` values and restart Vite |
| Sign-in fails after entering valid details, or API returns 401 | Ensure `FIREBASE_AUTH_PROJECT_ID` matches the frontend's Firebase project |
| "Unauthorized domain" | Add the app's host to Firebase's authorized domains |
| Household features fail locally | Start the emulator, set `FIRESTORE_ENABLED=true`, and load `backend/.env` before starting the backend |
| PowerShell blocks npm | Use `npm.cmd` and `npx.cmd` |
| Reminder returns 422 | The creditor and debtor both need verified emails; see [known defects](#known-bugs-and-defects) |
| Deploy reports a missing variable | Add the named repository variable from [DEPLOY.md](DEPLOY.md) |

## Additional information

### Stack

| Area | Technology |
| --- | --- |
| Frontend | React 19, JavaScript, HTML, CSS, Vite |
| Backend | Java 21, Spring Boot 4.1.1, Spring Security, Maven wrapper |
| Database | Firebase Cloud Firestore |
| Deployment target | GCP Cloud Run; one image serving React and the API |
| Email | Gmail REST API with OAuth 2.0 through an Adapter |
| Payments | Local mock; API supports success and failure; no Stripe API or real money |
| Tests | JUnit, Spring MockMvc, Vitest, React Testing Library, Playwright |
| Collaboration | GitHub issues, pull requests, GitHub Actions |

### Repository layout

```text
backend/                 Spring Boot app, security, Maven wrapper, JUnit tests
frontend/                React app, Vite proxy, Vitest tests
frontend/e2e/            Separate Playwright package and browser smoke test
.github/workflows/       GitHub Actions build/test workflow
Dockerfile               Combined frontend/backend container
DEPLOY.md                Cloud Run deployment with GitHub Actions
firebase.json            Local Firestore emulator configuration
firestore.rules          Deny direct client database access
```

### Architecture and invariants

- **Strategy:** equal and custom expense-splitting implementations behind a shared contract.
- **Observer:** notifications react to expense/payment-request events.
- **Adapter:** email notification interface backed by Gmail REST/OAuth 2.0, with
  provider details kept outside domain logic so another provider can be added.
- React calls Spring Boot APIs; Spring Security establishes identity, while
  application services enforce household membership and resource ownership.
- Use integer cents or Java `BigDecimal` for money, never floating-point arithmetic.
  Equal splits distribute leftover cents deterministically; custom shares must
  add up exactly to the total. Final validation rules belong with the feature issue.
- Payment settlement and reminders must handle retries without double settlement
  or duplicate notifications. Gmail authorization is separate from app sign-in.

### Tests and builds

Backend (JUnit and MockMvc integration tests):

```sh
cd backend
./mvnw verify
```

Frontend (Vitest and React Testing Library):

```sh
cd frontend
npm ci
npm test
npm run build
```

`npm run test:watch` runs frontend tests interactively. Tests cover the
account, household, expense, payment, reminder, discussion, and summary features.

Playwright is isolated from the frontend unit-test installation. With Node 22
and Java 21 installed, run these commands from the repository root:

```sh
cd frontend
npm ci
cd e2e
npm ci
npx playwright install chromium
npm test
```

On Windows PowerShell, use `npm.cmd` and `npx.cmd` in place of `npm` and `npx` if
script execution is disabled. Playwright starts Spring Boot on port 8080 and
Vite on port 5173, waits for both to become ready, and stops the servers it
started after the test run. No Firebase credentials or Firestore emulator are
needed for this health-only smoke test. Both ports must be available; local
servers already running on those ports can be reused outside CI.

The browser smoke test exercises the real React → Vite proxy → Spring Boot
connection. CI runs the same test using `npm ci` and Chromium. When it fails,
GitHub Actions uploads the HTML report and failure traces/screenshots.

GitHub Actions runs backend verification, frontend tests/builds, and both the
Playwright health smoke test and an isolated household expense and payment flow
on pushes and pull requests. See the [core browser flow guide](frontend/e2e/README.md).

### Optional Firestore emulator

Install the [Firebase CLI](https://firebase.google.com/docs/cli) and follow the
[Local Emulator Suite setup](https://firebase.google.com/docs/emulator-suite/install_and_configure).
Use Java 21 for the emulator as well. From the repository root:

```sh
firebase emulators:start --only firestore --project demo-roommate-expenses
```

- Firestore: `127.0.0.1:8081` (separate from Spring Boot on 8080).
- Emulator UI: **http://127.0.0.1:4000**.
- The `demo-` project is local-only; this command does not provision cloud resources.
- Data is ephemeral by default. Optional exports can be stored in ignored `.firebase-data/`.

Enable the backend Firestore client with `FIRESTORE_ENABLED=true`,
`GOOGLE_CLOUD_PROJECT=demo-roommate-expenses`, and
`FIRESTORE_EMULATOR_HOST=127.0.0.1:8081`.
For deployed Firestore, remove the emulator variable and use Application Default
Credentials with a Cloud Run service account.

`firestore.rules` denies direct client reads/writes. Admin SDK calls bypass
these rules, so backend authorization must check household membership for every
read and write. See [backend setup](backend/README.md) for the emulator integration test.

### Creating household expenses

Authenticated household members can create expenses with
`POST /api/households/{householdId}/expenses`. Amounts and calculated shares are
integer cents; `currency` is an uppercase ISO 4217 code with exactly two
minor-unit digits. `expenseDate` is an ISO-8601 calendar
date (`YYYY-MM-DD`) in the household's chosen local calendar, with no timezone
conversion. Categories use the stable codes `HOUSING`, `UTILITIES`,
`GROCERIES`, `HOUSEHOLD_SUPPLIES`, `TRANSPORTATION`, `ENTERTAINMENT`, and
`OTHER`. Summaries should group by currency and category before totaling.

The authenticated token supplies `createdBy`. The server checks that the
creator, payer, and every participant are household members, calculates shares
with the existing equal/custom split strategies, and writes the expense plus
its per-participant `shares` documents atomically under
`households/{householdId}/expenses/{expenseId}`. Equal splits distribute
remainder cents in participant order. Custom allocations must include exactly
the participant IDs and sum to `amountCents`.

Members can read history from `GET /api/households/{householdId}/expenses` and
an expense from `GET /api/households/{householdId}/expenses/{expenseId}`. History
uses `limit` (default 20, maximum 50) and an opaque `cursor` returned as
`nextCursor`. Results sort by `expenseDate` descending, then expense document
ID descending, so entries on the same date have a stable order. Each page
returns `{ "items": [...], "nextCursor": "..." }`; a null cursor means there
are no more results. Cursors are scoped to the household and should be passed
back unchanged. Ordering by `expenseDate` then document ID (same direction) is
served by Firestore's automatic single-field index, so `firestore.indexes.json`
declares no composite indexes. Production Firestore rejects unnecessary ones.

### Docker and Cloud Run

From the repository root:

```sh
docker build -t roommate-expenses .
docker run --rm -p 8080:8080 roommate-expenses
```

Open **http://localhost:8080** for the compiled frontend and API in one container.
The runtime uses Java 21 and a non-root user; Spring listens on Cloud Run's `PORT`.
The app shell, its assets, `GET /api/health`, and the Gmail callback are public.
Listed application APIs require Firebase authentication; all other requests are denied.
Pass the `VITE_FIREBASE_*` build arguments described in [DEPLOY.md](DEPLOY.md), or
sign-in will not work in the image.

Pushes to `main` that pass CI deploy to Cloud Run through GitHub Actions
(`.github/workflows/deploy.yml`). See [DEPLOY.md](DEPLOY.md) for the one-time GCP
setup (`scripts/gcp-setup.sh`), the repository variables, and optional Gmail
secrets. No service account keys or OAuth tokens belong in the repository or
container image.

### AI-assisted development and proposed agent workflow

ChatGPT and Claude may help with implementation, debugging, and test generation.
Team members review generated code and expected results, manually test usability,
and review changes before merging. Use both blackbox requirements-based cases
and whitebox implementation-based cases, including rounding, invalid splits,
unauthorized household access, and repeated notifications.

The proposed first agentic task is the **backend expense-splitting component**,
not the whole app. Acceptance criteria: valid equal/custom splits preserve the
original total, invalid input is rejected, and tests cover cents/rounding and
edge cases.

The proposed `agent-ready` GitHub label would trigger implementation, testing,
and review agents on a branch/PR, with a bounded retry limit and a report when
unresolved. A human performs the final review before merge. This automation is
**not configured** here; the team will confirm the Claude Code/GitHub Actions
approach with the mentor before enabling it. The included workflow only builds
and tests the scaffold.
