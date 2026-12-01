# Core browser flow

Use Node 22 and Java 21. On a fresh checkout, install the dependencies from the repository root.

```sh
npm --prefix frontend ci
npm --prefix frontend/e2e ci
npm --prefix frontend/e2e exec -- playwright install chromium
```

Run the core flow from the repository root.

```sh
npx --yes firebase-tools@15.36.0 emulators:exec \
  --only firestore --project demo-roommate-expenses \
  'npm --prefix frontend/e2e run test:core'
```

Playwright starts its own loopback Spring Boot and Vite servers on ports 18080 and 15173. The test uses separate browser contexts for Alice and Bob. The test launcher signs local Firebase-shaped tokens for those two identities. Spring verifies them with the test public key, and the application stores data in the demo Firestore emulator. The test removes the household it creates, and the command stops the emulator when the suite exits.

The browser exercises the real household, invitation, expense, balance, and mock payment flows. The launcher supplies test-only payment request creation, list, and detail routes while issue #19 is open. Those routes use stored expense shares and the same Firestore request documents as the real settlement endpoint. The harness is separate from the production build.

## Independently calculated amounts

| Step | Calculation | Bob owes Alice |
| --- | --- | --- |
| Alice pays the equal-split expense | 1,001¢ split between two people gives 501¢ to Alice and 500¢ to Bob | 500¢ |
| Alice pays the custom-split expense | 240¢ for Alice plus 575¢ for Bob equals 815¢ | 1,075¢ |
| Bob simulates a failed payment | The 500¢ request stays outstanding | 1,075¢ |
| Bob simulates success | 1,075¢ minus the requested 500¢ equals 575¢ | 575¢ |
| Bob retries after the response is lost | The original key returns its receipt and applies zero additional cents | 575¢ |

The extra 575¢ of unrelated debt makes a duplicate 500¢ settlement visible in the final balance. The test checks the due date, expense history and details, request status, and the before and after balances. CI uploads the Playwright report, traces, screenshots, and startup and emulator logs on failure.
