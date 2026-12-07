---
title: Fair Share | Project 2 Technical Report
---

# Fair Share

**CS 3300 · Project 2 · Group 17 · Release v2.0**

[Live application][live] · [Source repository][repo] · [v2.0 release][release] · [Release CI run][ci]

## Contents

1. [Introduction and background](#1-introduction-and-background)
2. [Software technologies and tool rationale](#2-software-technologies-and-tool-rationale)
3. [Requirements and MMFs](#3-requirements-and-mmfs)
4. [Architecture and design](#4-architecture-and-design)
5. [Design patterns](#5-design-patterns)
6. [AI-assisted implementation and agentic workflow](#6-ai-assisted-implementation-and-agentic-workflow)
7. [Testing strategy, execution and AI tool analysis](#7-testing-strategy-execution-and-ai-tool-analysis)
8. [Deployment and delivery](#8-deployment-and-delivery)
9. [Challenges and innovations](#9-challenges-and-innovations)
10. [Project outcomes and evaluation](#10-project-outcomes-and-evaluation)
11. [Future directions](#11-future-directions)

[Extra credit](#extra-credit)

12. [Team contributions and professional presentation](#12-team-contributions-and-professional-presentation)

## 1. Introduction and background

Fair Share helps roommates keep a shared record of household expenses, who paid, and how much each person owes. It is designed for people who split costs repeatedly, such as students sharing rent, groceries, and utilities. A housemate can enter an expense once, choose who participated, and use the same record to see balances, request repayment, or discuss a charge. Fair Share records simulated payments. Roommates transfer money separately.

We prioritized four minimum marketable features (MMFs) that connect account setup to a recorded settlement. Expense and payment-request discussions and monthly spending summaries extended that workflow. We worked issue by issue, without formal sprints or scheduled team meetings. We tracked features, dependencies, and acceptance criteria in GitHub Issues, implemented them on short-lived branches, and merged through pull requests into `main`. We built accounts and households first, followed by expense entry and balances, then settlement, reporting, and deployment. CI ran on pushes and pull requests. Reviewers approved the expense-splitting and core browser PRs. [Issue backlog][issues] · [Split PR and approval][pr4review] · [Core browser PR and approval][pr80review]

### Related work

| Approach | Overlap with Fair Share | Relevant difference |
| --- | --- | --- |
| Shared spreadsheet and group chat | Roommates can keep a shared ledger and discuss charges. | The group must maintain formulas and match conversations to expenses manually. Fair Share calculates shares and stores the discussion on the expense or request. |
| Splitwise | Supports groups, equal and unequal splits, shared balances, and settlement records. | Splitwise serves multiple group types and advertises payment integrations and Pro tools such as receipt scanning and currency conversion. Fair Share focuses on a recurring household workflow with bill-level discussions, manual Gmail reminders, and simulated settlement. [Splitwise][splitwise] |
| Tricount | Lets people record who paid, select participants, and see how to balance the group. | Tricount promotes use across trips, dinners, and households. Fair Share’s demo centered on ongoing household history, monthly category totals, and personal spending shares. [Tricount][tricount] |

## 2. Software technologies and tool rationale

| Tool or service | Purpose and rationale | Where used |
| --- | --- | --- |
| React 19, JavaScript, CSS | Components keep account forms, household views, expense entry, and payment controls independently testable. | [Frontend][frontend] |
| Vite 8, Node.js 22, npm | Vite serves the UI with an API proxy in development and emits static assets for the production JAR. The npm lockfile makes dependency installs reproducible. | [Frontend package][frontend-package] · [Vite config][vite] |
| Java 21, Spring Boot 4.1.1, Spring MVC, Bean Validation, Maven | Typed money and domain models, declarative input checks, REST controllers, dependency injection, and a repeatable JVM build. | [Backend build][pom] |
| Firebase Authentication, Firebase Web SDK, Spring Security | Firebase handles email/password sign-in. The API verifies ID tokens and applies household membership and resource checks. | [Auth UI][auth-ui] · [Backend security][security] |
| Cloud Firestore and Firebase Emulator Suite | Firestore provides managed document storage and transactions. The emulator gives integration tests isolated, disposable data. | [Expense store][expense-store] · [Firestore setup][firestore-setup] |
| Gmail REST API, OAuth 2.0, Angus Mail | Optional authorized mail delivery. An adapter handles token and MIME details, and a fake provider makes reminder tests deterministic. | [Gmail adapter][gmail-adapter] · [Gmail setup][gmail-doc] |
| Mock payment gateway | Produces deterministic success or failure without a payment account or real transfer. | [Mock payment design][mock-doc] |
| JUnit, Mockito, Spring MockMvc, JaCoCo | Exercise calculation logic, mocked failures, and HTTP contracts. JaCoCo measures coverage for explicitly instrumented code. | [Backend tests][backend-tests] · [Profile test comparison][pr59] |
| Vitest, React Testing Library, jsdom, Playwright, Chromium | Exercise component behavior, user-visible regressions, server connectivity, and the integrated household flow. | [Frontend tests][frontend] · [Browser suite][e2e] |
| GitHub Issues, pull requests, GitHub Actions, Docker, Cloud Run, Artifact Registry, Secret Manager | Coordinate changes and pair review with automated tests. Deploy a single image and inject optional Gmail secrets at runtime. | [Issues][issues] · [CI configuration][ci-config] · [Deployment guide][deploy] |
| OpenAI Codex | Generate tests for expense splitting, household APIs, browser workflows, and profile sync. | [Test plan](assets/testing-plan.pdf) · [Profile test PR][pr59] |
| Claude Code and Google Gemini | Claude Code reviewed coverage gaps. Gemini generated test cases. | [Test plan](assets/testing-plan.pdf) |
| ChatGPT and Claude | Proposed for implementation, debugging, and review. | [Project AI plan][repo-ai] |

In Project 1, we used Codex and Claude Code to prototype a favorite-places feature, then improved it through manual usability testing. For Fair Share, we started with expense splitting because we could check its inputs, outputs, and errors without running the rest of the app.

## 3. Requirements and MMFs

We prioritized four features covering household setup through settlement. We broke them into frontend and backend issues and tracked dependencies such as those for the browser test. Discussions and monthly summaries reused the existing expense and request records. [Feature backlog][issues] · [Core browser test acceptance criteria][issue34]

| Requirement type | Cross-cutting requirements |
| --- | --- |
| Functional | Authenticate the caller, enforce household membership, validate public API inputs, maintain accurate per-currency balances, and prevent duplicate settlement on retry. |
| Non-functional | Keep accounting deterministic, isolate credentials from committed source, make builds and tests repeatable, and give users actionable error feedback. The project did not define a numeric latency or availability target. |

| MMF and user story | Acceptance criteria | v2.0 status |
| --- | --- | --- |
| **1. Accounts and households.** As a roommate, I want to sign in and join a household so I can share expenses privately. | Register and sign in with email/password, create a household, redeem a valid invitation, reject invalid or expired codes, and restrict household data to members. | **Complete.** Codes are reusable for 48 hours and cannot be revoked. The release has no password reset, email verification, or leave-household flow. [Invitations][invite-doc] · [Access checks][guard] |
| **2. Expense splitting and balances.** As the person who paid, I want to enter a bill and allocate shares so housemates know what they owe. | Capture amount, currency, payer, participants, category, date, and description. Support equal and custom shares, preserve the total in cents, reject invalid allocations, and display history and net balances. | **Complete for the supported flow.** The browser uses USD for expense entry. The API accepts ISO currencies with two minor digits and keeps balances separate by currency. Saved expenses cannot be edited or deleted. An API test caught fractional-cent truncation. [Expense form][expense-form] · [Expense service][expense-service] · [Balances][balances-doc] |
| **3. Payment requests and email reminders.** As a creditor, I want to request an outstanding share and remind the debtor so I can follow up on an unpaid bill. | Create an authorized request against an unpaid share, optionally set a due date, prevent duplicate requests, display status, and send a manual reminder. | **Partial for normal sign-up.** Automatic and manual request creation and tracking shipped. Reminders require both accounts to have verified email addresses, and v2.0 provides no verification flow. With Gmail enabled, the connected creditor’s mailbox sends the reminder to the debtor. [Requests][requests-doc] · [Reminders][reminders-doc] |
| **4. Mock payments and settlement.** As a debtor, I want to mark a request paid and see the balance update so the household can track settlement. | Record one settlement for a successful attempt, keep the amount outstanding on simulated failure, and avoid applying a repeat payment twice. | **Complete for simulated settlement.** The final Pay UI exercises the success path and the API supports simulated failure. A recorded settlement is a self-reported bookkeeping event. [Mock payments][mock-doc] · [Pay UI change][pr90] |
| **5. Expense and request discussions (additional).** As a housemate, I want to ask about a particular charge in context. | Post and read messages on an expense or payment request, show sender and timestamp, and enforce the parent record’s access rules. | **Complete.** [Discussion API][discussion-doc] · [Discussion UI PR][pr76] |
| **6. Monthly spending summaries (additional).** As a housemate, I want a monthly category breakdown with my share so I can understand household spending. | Select a month, show household and personal category totals, and report each currency separately. | **Complete.** [Summary API][summary-doc] · [Summary UI PR][pr78] |

The team used shareable codes for onboarding and manual reminder sends for outstanding requests. A due date is available for tracking even though it does not schedule email. For the final demo the team simplified the payment screen to one Pay button, which removed the visible failure simulation while retaining the backend scenario. A roommate who is temporarily away can stay in the household and be left off individual bills. [Demo Pay change][pr90] · [Presentation Q&A](assets/presentation-qa.pdf)

## 4. Architecture and design

### System architecture

![Logical architecture showing React, Firebase Authentication, Spring Boot, Firestore, mock payments, and optional Gmail](assets/architecture.svg)

*Figure 1. React signs in with Firebase and sends an ID token to Spring Boot. Services apply authorization and use stores for Firestore access. The mail provider and payment gateway sit behind application interfaces.*

Cloud Firestore stores household membership, expenses and participant shares, requests, settlements, discussions, and reminder state. Browser clients call the API. Firestore rules deny direct client access, and the authenticated backend checks access before reading or writing household data. Financial writes that must change together use transactions. [API security][security] · [Firestore rules][rules] · [Expense store][expense-store] · [Payment service][payment-service]

### Deployment architecture

![Delivery and runtime topology including GitHub Actions, Workload Identity Federation, Artifact Registry, Cloud Run, and managed services](assets/deployment.svg)

*Figure 2. GitHub Actions builds and deploys the commit that passed main-branch CI. Cloud Run serves the static UI and API from one image. The runtime identity accesses Firestore and optionally receives Gmail secrets from Secret Manager.*

### MMF 2 sequence

![UML sequence for entering an expense, validating it, computing shares, writing it to Firestore, and returning the saved record](assets/expense-sequence.svg)

*Figure 3. The save-expense sequence ends with the result of the Firestore transaction. The form can issue a follow-up request-creation call after saving the expense.*

### Design decisions and trade-offs

| Decision | Alternative | Impact |
| --- | --- | --- |
| Use one container with a static React bundle served by Spring Boot. | Deploy static UI and API independently. | Same-origin production simplifies API routing and gives one image and revision to deploy. UI and API releases move together. |
| Store integer cents and require exact allocations. | Use decimal arithmetic at every layer. | Integer arithmetic makes the split invariant explicit. The API boundary must still reject fractional input before JSON coercion can truncate it. |
| Store shared bills as an expense plus one share document per participant. | Embed all shares in one document or use a relational schema. | The API can work with participant-level records, and a transaction commits the bill and its shares together. The write count grows with household size. |
| Record mock gateway results through a settlement transaction. | Record a paid flag directly or use a real processor. | The release tests replay and concurrent settlement deterministically. A real processor would require asynchronous confirmation, reconciliation, and reversal. |
| Use expiring, hashed invitation codes. | Send account-specific invitation links. | Codes can be shared in existing channels. They remain reusable until expiry and no revocation UI is available. |

## 5. Design patterns

### Strategy — expense splitting

![Strategy class diagram linking ExpenseService, ExpenseSplitStrategy, EqualSplitStrategy, and CustomSplitStrategy](assets/strategy.svg)

*Figure 4. ExpenseService selects one of the two strategies through their shared split contract.*

Equal and custom splits need different input types and validation. Both return a participant-to-cent map. Equal splitting assigns the quotient to everyone and distributes leftover cents in participant order. Custom splitting checks keys and amounts, uses `Math.addExact` to detect overflow, and verifies the final total. The service handles request-specific validation and strategy selection. The algorithms can be tested independently and the returned maps are immutable. A new split type still requires changes to selection and API input handling. [Strategy interface][split-interface] · [Equal strategy][split-equal] · [Custom strategy][split-custom] · [Service selection][expense-service]

```java
Map<String, Long> shares;
if (request.splitType() == SplitType.EQUAL) {
    if (request.customAllocations() != null) throw new IllegalArgumentException("Equal split cannot include custom allocations");
    shares = equalSplit.split(request.amountCents(), participantIds);
} else {
    if (request.customAllocations() == null
            || !request.customAllocations().keySet().equals(new HashSet<>(participantIds))) {
        throw new IllegalArgumentException("Custom allocations must match the participants");
    }
    shares = customSplit.split(request.amountCents(), request.customAllocations());
}
```

### Observer — payment notifications

![Observer class diagram linking PaymentNotifications, PaymentNotificationObserver, ReminderEmailObserver, and collaborators](assets/observer.svg)

*Figure 5. PaymentNotifications dispatches to registered observers. ReminderEmailObserver handles reminder events and records delivery outcomes.*

Request and settlement logic publish notifications without knowing which listeners consume them. The dispatcher isolates a runtime exception from one listener so later listeners can still run. The reminder listener claims the attempt before sending and records its outcome. The pattern makes additional listeners straightforward, but dispatch is synchronous and in-process. A listener failure or process interruption can still leave delivery uncertain. [Dispatcher][dispatcher] · [Observer contract][observer] · [Reminder observer][reminder-observer]

```java
for (var observer : observers) {
    try {
        observer.onPaymentNotification(event);
    } catch (RuntimeException failure) {
        LOGGER.warn("Payment notification {} failed in {} ({})", event.eventId(),
                observer.getClass().getName(), failure.getClass().getSimpleName());
    }
}
```

### Adapter — Gmail email

![Adapter class diagram linking ReminderEmailObserver, EmailProvider, GmailEmailProvider, FakeEmailProvider, and Gmail collaborators](assets/adapter.svg)

*Figure 6. GmailEmailProvider adapts the generic email interface to Gmail REST, OAuth tokens, and Gmail’s MIME request format.*

The reminder flow uses `EmailProvider.send`. The Gmail implementation builds the MIME payload, fetches a sender token, and maps Gmail outcomes to the app’s delivery statuses. An explicit HTTP 401 can trigger token refresh and a retry. The fake provider supports tests without accounts or outgoing mail. This keeps OAuth and Gmail details outside payment logic while adding a provider contract whose error mappings and token behavior must be maintained. [Provider interface][provider] · [Gmail adapter][gmail-adapter] · [Fake provider][fake-provider]

```java
String accessToken = tokens.accessToken(message.senderUid());
var initial = sendOnce(accessToken, body);
if (initial.isPresent()) return initial.get();

// An explicit 401 confirms Gmail refused the send, so this retry cannot duplicate it.
String refreshed = tokens.refreshAccessToken(message.senderUid(), accessToken);
return sendOnce(refreshed, body).orElse(AUTHORIZATION_REQUIRED);
```

## 6. AI-assisted implementation and agentic workflow

### Expense-splitting strategies

- **Prompt summary.** Implement equal and custom splits in Java behind a common interface. Preserve the total in cents, assign leftover cents in participant order, reject invalid inputs, and write and run JUnit tests. [Task brief][issue3] · [Agentic AI Workflow Report](assets/agentic-workflow-report.pdf)
- **AI output.** The agent wrote the interface, two strategies, and 13 JUnit tests. One test split 10¢ among three people and checked for 4¢, 3¢, and 3¢. The production classes compiled, but Maven dependency downloads blocked the initial test run.
- **Human review and changes.** Review flagged unchecked addition in the test helper and asked for multiple remainder cents and custom-result immutability to be tested. The tagged suite uses `Math.addExact`, checks the 3¢, 3¢, 3¢, and 2¢ split of 11¢ among four people, and verifies that both returned maps reject mutation. Joseph Huang approved the PR. All 14 tests passed when rerun from the tag. [Implementation approval][pr4review] · [Final tests][split-tests] · [Rerun output](assets/split-verification.txt)

### Profile-sync and household tests

- **Prompt summary.** Have Codex trace the profile-sync branches and add tests using the existing JUnit, Mockito, and emulator setup. [Profile PR][pr59]
- **AI output.** Codex generated seven unit cases and two API integration cases. Mocked futures let the tests exercise write timeouts and interruptions immediately.
- **Human review and changes.** Yitian wrote the 80- and 81-character household name boundary tests by hand. Robert added invitation expiry and membership identity checks and updated CI to start the Firestore emulator so Maven would run the emulator-dependent tests. The profile-sync PR reported 61 passing backend tests and an increase from 7/10 to 10/10 branches for `UserProfileStore`. [Profile PR][pr59] · [Manual white-box PR][pr61]

The issue-triggered automation for implementation, testing, and review remained open. We did not measure implementation time saved or count prompt iterations. [Agent automation issue][issue39]

## 7. Testing strategy, execution and AI tool analysis

### 7.1 Test strategy

| Level | Method | Tools and test boundary |
| --- | --- | --- |
| Unit and component | Black-box tests derive expected split totals and user-visible behavior from requirements. White-box tests target branches such as null inputs, mismatched IDs, overflow, timeout, and interruption. | JUnit, Mockito, Vitest, React Testing Library and jsdom. Replace external dependencies with mocks or fakes where relevant. |
| Integration | Assert HTTP status and payloads, authenticated ownership, atomic writes, rollback, and replay. | Spring MockMvc with test identities and the Firestore emulator. Integration tests isolate their data and use fake email delivery. |
| System | Walk through the app as a user and assert observable results in the browser. Pair manual checks with a connectivity smoke test and an isolated two-user scenario. | Playwright/Chromium against React and Spring Boot, with separate browser sessions, test-signed identities, and emulator data. We also ran Selenium and checked failures manually in Chrome. |

GitHub Actions ran Maven with the Firestore emulator, ran the frontend tests and build, and ran both browser scenarios. The automated tests used local test accounts, fake email, and mock payments. We did not test live Gmail delivery, real payments, load, or production security. [Test plan, §3–4](assets/testing-plan.pdf) · [CI configuration][ci-config] · [Browser test design][e2e]

### 7.2 Representative cases and results

| Stage and case | Expected result | Actual result and disposition |
| --- | --- | --- |
| Test plan BBU02 · 13¢ split among five in a specified order | 3¢, 3¢, 3¢, 2¢, 2¢ in that order. | Returned the expected allocation and total. **Pass.** |
| Test plan BBA08 · concurrent invitation redemption | One new membership and three already-member responses. | One joined and three already-member outcomes. **Pass.** |
| Test plan BBA12 · fractional-cent expense | Reject 1.5¢ and persist nothing. | The API accepted it with HTTP 201 and saved 1¢. **Fail.** Recorded as BBD01. |
| Test plan BBA07 · well-formed nonexistent code | HTTP 404. | Returned HTTP 403 at the time. **Fail.** A later fix restored HTTP 404 and 410 for missing and expired invitations. [Fix commit][status-fix] |
| Test plan B03/B10 · invalid credentials and negative expense | Show a useful error and prevent the action. | Manual browser checks observed both rejections. **Pass.** Related Selenium checks had timed out. |
| Test plan white-box case 5.3 · interrupted profile write | Wrap the failure and restore the thread interrupt flag. | Wrapper returned the expected cause and the flag was restored. **Pass.** |
| Test plan white-box case 7 · redeem at the expiry instant | HTTP 410 and no membership write. | Both conditions observed. **Pass.** [Manual regression PR][pr61] |
| Release browser scenario · lost settlement response and retry | 1,075¢ outstanding before payment, 575¢ after the 500¢ settlement, and 575¢ after retry with the same key. | Browser scenario passed in release CI. The committed settlement and original receipt survived the lost response without an extra debit. [Core-flow assertions][core-flow] · [Release CI][ci] |
| Release JUnit rerun · multiple remainder cents and overflow | 11¢ across four people gives 3/3/3/2. A custom allocation whose sum exceeds the signed 64-bit range is rejected. | Both passed in the 14-test release rerun. [Rerun transcript](assets/split-verification.txt) |

### Execution and coverage summary

| Test suite | Result |
| --- | --- |
| November test plan, enumerated black-box cases | **18 passed and 5 failed** across 23 listed AI-assisted cases. All **12 manual browser checks passed**. |
| November test plan, white-box rows | All **15 listed cases passed**. |
| Profile-sync PR, historical backend run | **61 passed**, with zero failures, errors, or skips in that run. Focused `UserProfileStore` branch coverage increased from **70% (7/10) to 100% (10/10)**. [PR verification][pr59] |
| Release CI, commit `0b7f9fde9e2b` | Backend Maven verification with Firestore emulator, frontend tests and build, and **both Playwright scenarios** passed. Job wall times were about 83 seconds (backend), 20 seconds (frontend), and 91 seconds (browser). [Release CI][ci] |
| Tagged frontend suite and build, fresh local run | **132 passed** across **15 test files**, and the Vite production build succeeded. Vitest V8 coverage of production source was **93.97% (1060/1128) lines** and **77.19% (904/1171) branches**. [Frontend verification](assets/frontend-verification.txt) |
| Tagged expense split, fresh isolated run | **14 passed, 0 failed, 0 skipped**. JaCoCo measured **100% lines (38/38)** and **100% branches (36/36)** across the two concrete strategy implementations. [JUnit and JaCoCo results](assets/split-verification.txt) |

Backend coverage was measured for the two split strategies and `UserProfileStore`.

### 7.3 AI in test design

For black-box testing, the team asked Codex to derive cent allocations independently and cover valid and invalid public API input. Its cases included a total of 13¢ for five people, credentials that failed identity verification, concurrent invitation redemption, and fractional-cent JSON input. The browser test harness later exercised two independent sessions and deliberately lost the first payment response so it could verify idempotent recovery. For white-box testing, Codex traced profile synchronization paths and generated tests for unusable email claims and failed, timed-out, or interrupted writes. Claude Code reviewed coverage gaps, and Gemini generated test cases. [Test plan, §4–5](assets/testing-plan.pdf) · [Core browser PR][pr80] · [Profile tests][pr59]

The team calculated expected cents independently, refined a timestamp comparison to match Firestore’s microsecond precision, and rechecked Selenium failures in the browser. Reviewers also wrote missing expiry and identity cases directly from the implementation. [Test plan, cases BBA15 and B03/B06/B10/B12](assets/testing-plan.pdf) · [Manual white-box PR][pr61]

### 7.4 AI-assisted versus traditional testing

| Dimension | Traditional / manually designed | AI-assisted | Interpretation |
| --- | --- | --- | --- |
| **Black-box development time** | Unrecorded. | About **10 minutes**. | Manual authoring and review times were unrecorded. |
| **Black-box defects found** | No application defect recorded across the **12 passing manual browser checks**. Four Selenium checks required follow-up. | **Two defect categories** across five failed cases: fractional-cent truncation and incorrect HTTP statuses. | A release fix restored invitation status codes. The causes of the other status mismatches were unconfirmed. |
| **Black-box coverage and edges** | Chrome checks covered sign-in, sign-out, name length, expense validation, and details. | The **23 labeled rows** cover numeric precision, concurrent redemption, API auth and error contracts, timestamp precision, and expense boundaries. | Manual checks focused on the browser. Codex added API boundary and concurrency cases. Code coverage was unmeasured for both groups. |
| **Black-box maintenance** | Manual reruns diagnosed four Selenium failures as assertion, timing, or element-selection problems. | The timestamp assertion had to accommodate storage precision. Manual checks confirmed the intended UI behavior. | The fixes addressed selectors and timing in the browser and timestamp precision in the API. |
| **White-box development time** | About **15 minutes** to add tests in existing classes. | About **5 minutes** to generate cases. | The estimates differ by **10 minutes**. The tasks covered different code, and we did not track review or maintenance time. |
| **White-box defects and coverage** | **Zero new application defects** in the compared cases. Hand-authored tests targeted household name validation and API persistence. | **Zero new application defects** in the compared cases. The `UserProfileStore` unit baseline moved from **7/10 to 10/10 branches**, a **30-percentage-point** increase. | The 30-point increase applies to `UserProfileStore`. |
| **White-box edges and maintenance** | Exact invitation expiry, missing parent household, mismatched stored member UID, and 80/81-character raw names with trailing whitespace. | Unusable claims and asynchronous write failures, with mocked futures for timeout and interruption and disposable Firestore fixtures for integration. | Both sets reused existing test fixtures. The manual tests checked access and expiry. The generated tests checked claim validation and write failures. |

Codex added API boundary cases and profile write-failure tests. Manual testing caught gaps around invitation expiry and household access. We estimated initial test-writing time only. Review and maintenance time were unmeasured. [Full test plan, §4–6](assets/testing-plan.pdf) · [Profile coverage and run evidence][pr59]

## 8. Deployment and delivery

After CI passed for v2.0 commit `0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55`, GitHub Actions built a Docker image, tagged it with the commit SHA, and pushed it to Artifact Registry. The deployment job updated Firestore rules and indexes, deployed to Cloud Run in `us-east1`, and passed its health smoke test. The deployed `/api/health` endpoint returned HTTP 200 and `status: UP`. [Release tag][release] · [Successful deployment run][deploy-run] · [Live health endpoint][health]

The Dockerfile uses Node 22 to build the React assets and Java 21/Maven to package them under Spring Boot’s static resources. The final stage runs the JAR on a Java 21 JRE as user `10001:10001`. The workflow handles testing separately from image packaging. Cloud Run uses one CPU and 1 GiB of memory, allows zero to three instances, and uses startup CPU boost. Scaling to zero saves idle resources and can delay the first request after inactivity. [Dockerfile][docker] · [Deployment workflow][deploy-config]

| Configuration | Handling |
| --- | --- |
| `VITE_FIREBASE_API_KEY`, `VITE_FIREBASE_AUTH_DOMAIN`, `VITE_FIREBASE_PROJECT_ID`, `VITE_FIREBASE_APP_ID` | Public Firebase web settings built into the React bundle. The deployed hostname must be authorized in Firebase Authentication. |
| `FIRESTORE_ENABLED`, `GOOGLE_CLOUD_PROJECT`, `FIREBASE_AUTH_PROJECT_ID`, `PORT` | Runtime configuration. The Cloud Run service account supplies application credentials for Firestore. The emulator host is set only for local and CI use. |
| `EMAIL_PROVIDER`, `GMAIL_OAUTH_ENABLED`, `GMAIL_OAUTH_CLIENT_ID`, `GMAIL_OAUTH_REDIRECT_URI` | Gmail is optional. The deployment workflow defaults to the fake email provider and OAuth disabled. |
| `GMAIL_OAUTH_CLIENT_SECRET`, `GMAIL_OAUTH_TOKEN_ENCRYPTION_KEY` | Optional secrets injected into Cloud Run from Secret Manager. GitHub uses Workload Identity Federation for deployment and a separate runtime identity serves the application. |

[Live application][live] · [Source repository][repo] · [v2.0 release][release] · [Project GitHub Pages site][pages] · [Deployment guide and rollback instructions][deploy]

## 9. Challenges and innovations

- **Cent-level correctness.** The splitting code addresses remainder order and overflow explicitly, but the November API test showed that JSON binding could truncate fractional cents before the strategy saw them. [Split tests][split-tests] · [Test plan, BBA12](assets/testing-plan.pdf)
- **Settlement retries and partial failure.** A lost response leaves the user uncertain whether a settlement committed. An idempotency key lets the same attempt return its original receipt. A transaction writes the settlement and paid status together, and concurrency tests assert that two attempts cannot apply the same balance change twice. [Payment service][payment-service] · [Payment integration tests][payment-tests]
- **Integration tests appearing green while skipping storage work.** The team fixed the backend CI workflow to start the Firestore emulator before Maven verification. The release browser flow uses independent expected amounts and keeps an unrelated outstanding share so a duplicate 500¢ settlement would produce an observable incorrect balance. [CI fix][pr61] · [Browser flow calculations][e2e]
- **Deployment and delivery failures.** Removing an unnecessary composite index fixed a production deployment obstacle. The team also preserved meaningful invitation errors, simplified misleading connection feedback, and stabilized browser and component tests. Gmail explicitly tracks an uncertain delivery outcome because resending after a lost response could produce a duplicate. [Release notes][release-notes] · [Reminder behavior][reminders-doc]

## 10. Project outcomes and evaluation

| MMF or objective | Final status | Result |
| --- | --- | --- |
| MMF 1 · Household onboarding and access | **Complete** | Authenticated create/join and repeated redemption were exercised. Users cannot leave a household in v2.0. |
| MMF 2 · Expense splitting and balances | **Complete for the supported flow** | The split implementations passed 14 tests. The tagged browser scenario verifies exact changes across both split types. An API test caught fractional-cent truncation. |
| MMF 3 · Requests and reminders | **Partial** | Requests and tracking work in the integrated flow. Accounts made solely through v2.0 cannot complete the verified-email reminder path. |
| MMF 4 · Record mock settlement | **Complete for simulated payments** | CI exercised browser success and replay. The API provides the failure scenario and the release UI assumes success. |
| MMF 5 · Discuss expenses and requests | **Complete** | Merged API/UI and component/integration tests exercise contextual messages. |
| MMF 6 · Monthly household and personal summaries | **Complete** | Merged summary API/UI and automated checks cover category and personal totals. |
| Deliver a reproducible cloud release | **Complete** | Tagged CI and deployment succeeded. The health endpoint responded with HTTP 200. |
| Evaluate AI-assisted implementation and testing | **Complete with measurement limits** | Reviewers approved the split implementation. AI-assisted tests found two API defect categories and raised `UserProfileStore` branch coverage from 7/10 to 10/10. We did not measure whole-project time savings. |

Roommates can question a charge in its discussion thread. Fair Share does not verify receipts, require approval, impose a spending cap, or confirm payments made outside the app. When same-currency debts net to zero, the original requests can still appear as outstanding. Closing those requests would bring the request list in line with the balance view. [Presentation Q&A](assets/presentation-qa.pdf)

## 11. Future directions

1. **Make reminders reachable after registration.** Add email verification and password recovery, cover both users in the reminder acceptance test, and distinguish a known failed send from an uncertain delivery. Evaluate opt-in due-date scheduling once attempt tracking is in place.
2. **Improve the accuracy of the household record.** Reject fractional-cent JSON at the API boundary, add an auditable correction flow for saved bills and settlements, and resolve requests whose balances net to zero. Add a way to pause or end membership while retaining transaction history.
3. **Verify real settlement.** Keep the existing gateway boundary and evaluate one-time payments confirmed by a provider. Plan for duplicate confirmations, reversals, refunds, and delayed settlement before calling a request paid. Receipt review and household-configured high-amount warnings could help roommates identify unexpected entries.
4. **Measure AI contribution consistently.** Record the exact task prompt, generated diff, reviewer corrections, time spent, and final run for each bounded task. Compare manual and AI-assisted test work on matched requirements and check output with the same test and coverage tools.

## Extra credit

### Two additional MMFs (+10)

| Additional MMF | User story and acceptance criteria | Final status |
| --- | --- | --- |
| **MMF 5 · Internal messaging** | As a roommate, I want to discuss a specific charge in context. A housemate can post and read messages on an expense or a payment request. The thread displays the author and timestamp and follows the access rules for its parent record. | **Complete.** The implementation includes expense and request threads, message validation, and tests for posting and error handling. [Discussion API][discussion-doc] · [Discussion UI and tests][pr76] |
| **MMF 6 · Monthly spending summaries** | As a roommate, I want to see where household money went and what share was mine. Selecting a month loads household and personal totals by category, with totals kept separate by currency. | **Complete.** The implementation includes month selection, household and personal totals, and tests for month changes and empty states. [Summary API][summary-doc] · [Summary UI and tests][pr78] |

![Deployed Fair Share expense detail with participant shares, a discussion message with its author and timestamp, and a new-message field](assets/mmf-5-expense-discussion.webp)

*Figure 7. MMF 5 shows a discussion attached to a saved expense. The thread displays the author and timestamp, and the new-message field appears below the existing message.*

![Deployed Fair Share monthly spending screen showing the December 2026 selector, nine expenses, and separate household and personal totals by category](assets/mmf-6-monthly-spending.webp)

*Figure 8. MMF 6 shows December 2026 spending in USD. The household spent $4,275.00 across nine expenses, and the signed-in roommate’s share was $283.34. The table shows both amounts by category.*

### Containerization with Docker (+5)

The [release Dockerfile][docker] builds React with Node 22, packages the UI and API into one Spring Boot JAR using Maven and Java 21, and runs that JAR on a Java 21 JRE as a non-root user. The [deployment workflow][deploy-config] pushes the image to Artifact Registry with the source commit SHA, deploys it to Cloud Run, and checks the health endpoint. This gives the frontend and backend one versioned deployment artifact, serves the UI and API from the same origin, and allows rollback to a previous Cloud Run revision. The [v2.0 deployment][deploy-run] passed its smoke test. The [deployment guide][deploy] includes local image setup and rollback steps.

### Extensive automated black-box testing (+5)

The project extended its original browser connectivity smoke test with an automated two-user workflow. Playwright drove two separate browser sessions through household creation and invitation redemption, equal and custom splits, expense history, a dated payment request, and recovery after a deliberately lost payment response. From independently calculated starting debt of 1,075¢, a 500¢ settlement reduced the balance to 575¢. Retrying with the original key preserved 575¢ and returned the recorded settlement. Both the connectivity and core workflow scenarios passed in [release CI][ci]. [Original scope and extension][issue34] · [Automated scenario][core-flow] · [Expected balances][e2e]

The earlier automated black-box run also exercised input precision, concurrent invitation redemption, authorization, and API errors. Of the 23 listed AI-assisted cases, 18 passed and 5 failed. The failures exposed two defect categories: fractional-cent truncation and incorrect HTTP error statuses. [Test plan, §4.1](assets/testing-plan.pdf)

## 12. Team contributions and professional presentation

| Team member | Implementation and delivery | Testing and documentation |
| --- | --- | --- |
| **Robert Ives** (`mnfu`) | Expense splitting and persistence, expense entry and history, household balance calculation and views, and dark mode. [Split PR][pr4] · [Expense API PR][pr52] · [Balances PR][pr57] · [Dark mode PR][pr92] | Added manual white-box expiry and authorization cases and fixed CI’s emulator setup. [White-box PR][pr61] |
| **Yitian Yu** (`YitianYu69`) | Idempotent mock payments, notification events, Gmail OAuth and reminder API/UI, discussion APIs, and the core browser flow. [Payments PR][pr67] · [Gmail PR][pr71] · [Discussion API PR][pr75] · [Core browser PR][pr80] | Wrote household name boundary tests, directed Codex profile-sync testing, and documented white-box results and comparison. [White-box PR][pr59] |
| **Eric Chang** (`EricChang9`) | Payment-request API and tests, Cloud Run deployment, settings and household layout, final Add Expense and Pay flows, and release notes/install guide. [Request API PR][pr81] · [Deployment PR][pr86] · [Pay flow PR][pr90] · [Release notes PR][pr94] | Contributed testing strategy, technologies, terminology, and limitations to the test plan. |
| **Joseph Huang** (`huangjoseph45`) | Project scaffold, Firebase identity and Firestore setup, account/household workflow, invitation APIs and UI, and automatic requests from expenses. [Scaffold PR][pr1] · [Identity PR][pr44] · [Invitation API PR][pr49] · [Automatic requests PR][pr83] | Drove Codex-assisted black-box testing, documented the two defect categories, and refined CI and timestamp checks. |
| **Georgii Miskovets** (`georgii-miskovets`) | Mock gateway, payment-request UI, discussion UI, monthly and personal spending summaries, and Playwright smoke automation. [Gateway PR][pr65] · [Discussion UI PR][pr76] · [Summary PR][pr78] · [Smoke CI PR][pr79] | Verified 12 manual black-box cases, investigated four Selenium failures, and contributed quality-control material to the test plan. |

[Team testing assignments](assets/testing-plan.pdf)

[auth-ui]: https://github.com/EricChang9/Project2-CS3300/tree/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/src/auth
[backend-tests]: https://github.com/EricChang9/Project2-CS3300/tree/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/test/java/edu/group17/roommates
[balances-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/BALANCES.md
[ci]: https://github.com/EricChang9/Project2-CS3300/actions/runs/47032961211
[ci-config]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/.github/workflows/ci.yml
[core-flow]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/e2e/core-flow.e2e.js
[deploy]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/DEPLOY.md
[deploy-config]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/.github/workflows/deploy.yml
[deploy-run]: https://github.com/EricChang9/Project2-CS3300/actions/runs/47032978747
[discussion-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/DISCUSSIONS.md
[dispatcher]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/notification/PaymentNotifications.java
[docker]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/Dockerfile
[e2e]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/e2e/README.md
[expense-form]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/src/expenses/ExpenseEntryForm.jsx
[expense-service]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/expense/ExpenseService.java
[expense-store]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/expense/FirestoreExpenseStore.java
[fake-provider]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/email/FakeEmailProvider.java
[firestore-setup]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/README.md
[frontend]: https://github.com/EricChang9/Project2-CS3300/tree/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/src
[frontend-package]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/package.json
[gmail-adapter]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/gmail/GmailEmailProvider.java
[gmail-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/GMAIL_OAUTH.md
[guard]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/household/HouseholdAccessGuard.java
[health]: https://roommate-expenses-844512724242.us-east1.run.app/api/health
[invite-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/INVITATIONS.md
[issue3]: https://github.com/EricChang9/Project2-CS3300/issues/3
[issue34]: https://github.com/EricChang9/Project2-CS3300/issues/34
[issue39]: https://github.com/EricChang9/Project2-CS3300/issues/39
[issues]: https://github.com/EricChang9/Project2-CS3300/issues?q=is%3Aissue
[live]: https://roommate-expenses-844512724242.us-east1.run.app/
[mock-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/MOCK_PAYMENTS.md
[observer]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/notification/PaymentNotificationObserver.java
[pages]: https://ericchang9.github.io/Project2-CS3300/
[payment-service]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/payment/PaymentService.java
[payment-tests]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/test/java/edu/group17/roommates/payment/PaymentRequestPaymentIntegrationTest.java
[pom]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/pom.xml
[pr1]: https://github.com/EricChang9/Project2-CS3300/pull/1
[pr4]: https://github.com/EricChang9/Project2-CS3300/pull/4
[pr44]: https://github.com/EricChang9/Project2-CS3300/pull/44
[pr49]: https://github.com/EricChang9/Project2-CS3300/pull/49
[pr4review]: https://github.com/EricChang9/Project2-CS3300/pull/4#pullrequestreview-5946349006
[pr52]: https://github.com/EricChang9/Project2-CS3300/pull/52
[pr57]: https://github.com/EricChang9/Project2-CS3300/pull/57
[pr59]: https://github.com/EricChang9/Project2-CS3300/pull/59
[pr61]: https://github.com/EricChang9/Project2-CS3300/pull/61
[pr65]: https://github.com/EricChang9/Project2-CS3300/pull/65
[pr67]: https://github.com/EricChang9/Project2-CS3300/pull/67
[pr71]: https://github.com/EricChang9/Project2-CS3300/pull/71
[pr75]: https://github.com/EricChang9/Project2-CS3300/pull/75
[pr76]: https://github.com/EricChang9/Project2-CS3300/pull/76
[pr78]: https://github.com/EricChang9/Project2-CS3300/pull/78
[pr79]: https://github.com/EricChang9/Project2-CS3300/pull/79
[pr80]: https://github.com/EricChang9/Project2-CS3300/pull/80
[pr80review]: https://github.com/EricChang9/Project2-CS3300/pull/80#pullrequestreview-6130533517
[pr81]: https://github.com/EricChang9/Project2-CS3300/pull/81
[pr83]: https://github.com/EricChang9/Project2-CS3300/pull/83
[pr86]: https://github.com/EricChang9/Project2-CS3300/pull/86
[pr90]: https://github.com/EricChang9/Project2-CS3300/pull/90
[pr92]: https://github.com/EricChang9/Project2-CS3300/pull/92
[pr94]: https://github.com/EricChang9/Project2-CS3300/pull/94
[provider]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/email/EmailProvider.java
[release]: https://github.com/EricChang9/Project2-CS3300/releases/tag/v2.0
[release-notes]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/readme.md#release-notes
[reminder-observer]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/payment/ReminderEmailObserver.java
[reminders-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/REMINDERS.md
[repo]: https://github.com/EricChang9/Project2-CS3300
[repo-ai]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/readme.md#ai-assisted-development-and-proposed-agent-workflow
[requests-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/PAYMENT_REQUESTS.md
[rules]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/firestore.rules
[security]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/config/SecurityConfig.java
[split-custom]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/expense/split/CustomSplitStrategy.java
[split-equal]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/expense/split/EqualSplitStrategy.java
[split-interface]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/main/java/edu/group17/roommates/expense/split/ExpenseSplitStrategy.java
[split-tests]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/src/test/java/edu/group17/roommates/expense/split/ExpenseSplitStrategyTest.java
[splitwise]: https://www.splitwise.com/
[status-fix]: https://github.com/EricChang9/Project2-CS3300/commit/775f4e1ac7cc
[summary-doc]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/backend/MONTHLY_SUMMARIES.md
[tricount]: https://www.tricount.com/
[vite]: https://github.com/EricChang9/Project2-CS3300/blob/0b7f9fde9e2bb41bdb499cf94d2a15bd3358ef55/frontend/vite.config.js
