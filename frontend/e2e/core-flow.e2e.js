import { expect, test } from '@playwright/test';

const ALICE = { id: 'e2e-alice', name: 'Alice', email: 'alice@example.test' };
const BOB = { id: 'e2e-bob', name: 'Bob', email: 'bob@example.test' };
const HOUSEHOLD = 'Core flow household';
const GROCERIES = { description: 'Shared groceries', amount: '10.01', date: '2025-01-10', category: 'GROCERIES' };
const SUPPLIES = {
  description: 'Cleaning supplies', amount: '8.15', date: '2025-01-11', category: 'HOUSEHOLD_SUPPLIES',
  custom: { Alice: '2.40', Bob: '5.75' },
};

async function signIn(page, person) {
  await page.goto('/e2e/core-app.html');
  await page.getByLabel('Email address').fill(person.email);
  await page.getByLabel('Password', { exact: true }).fill('local-test-password');
  await page.getByRole('button', { name: 'Sign in', exact: true }).click();
  await expect(page.getByRole('heading', { name: `Welcome, ${person.name}.` })).toBeVisible();
}

async function responseAfterClick(page, path, method, button, status = 200) {
  const [response] = await Promise.all([
    page.waitForResponse(result => new URL(result.url()).pathname === path && result.request().method() === method),
    button.click(),
  ]);
  expect(response.status(), `${method} ${path}`).toBe(status);
  return response;
}

async function saveExpense(page, householdPath, expense, autoRequests = true) {
  // Expenses are recorded on their own screen, opened from the household page.
  await page.getByRole('button', { name: 'Add expense', exact: true }).click();
  const form = page.getByRole('region', { name: 'Add an expense' });
  await form.getByLabel('Description').fill(expense.description);
  await form.getByLabel('Amount (USD)').fill(expense.amount);
  await form.getByLabel('Expense date').fill(expense.date);
  await form.getByLabel('Paid by').selectOption({ label: ALICE.name });
  await form.getByLabel('Category').selectOption(expense.category);
  await form.getByRole('checkbox', { name: ALICE.name, exact: true }).check();
  await form.getByRole('checkbox', { name: BOB.name, exact: true }).check();
  const automatic = form.getByRole('checkbox', { name: 'Automatically send payment requests' });
  await expect(automatic).toBeChecked();
  if (!autoRequests) await automatic.uncheck();
  if (expense.custom) {
    await form.getByRole('radio', { name: 'Set custom shares' }).check();
    for (const [name, amount] of Object.entries(expense.custom)) {
      await form.getByLabel(`Share for ${name} (USD)`).fill(amount);
    }
  }
  const response = await responseAfterClick(page, `${householdPath}/expenses`, 'POST',
    form.getByRole('button', { name: 'Save expense' }), 201);
  await expect(form.getByRole('status', { name: 'Expense saved' })).toContainText(`${expense.description} saved.`);
  await expect(form.getByRole('button', { name: 'Save expense' })).toBeEnabled();
  if (autoRequests) await expect(form.getByText('1 payment request ready.', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: `Back to ${HOUSEHOLD}` }).click();
  await expect(form).toBeHidden();
  return response.json();
}

async function openExpense(page, expense, splitLabel, aliceShare, bobShare) {
  const history = page.getByRole('region', { name: 'Expense history' });
  await history.getByRole('button', { name: `View ${expense.description}`, exact: true }).click();
  await expect(history.getByRole('heading', { name: expense.description, exact: true })).toBeVisible();
  await expect(history.getByText(splitLabel, { exact: true })).toBeVisible();
  const shares = history.getByRole('region', { name: 'Participant shares' });
  await expect(shares.getByRole('listitem').filter({ hasText: ALICE.name })).toContainText(aliceShare);
  await expect(shares.getByRole('listitem').filter({ hasText: BOB.name })).toContainText(bobShare);
  return history;
}

/** Housemates sit in a dropdown next to the household name; open it, check the name, and close it again. */
async function expectHousemate(page, name) {
  const banner = page.getByRole('region', { name: HOUSEHOLD });
  await banner.locator('summary', { hasText: 'Housemates' }).click();
  await expect(banner.getByRole('listitem').getByText(name, { exact: true })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(banner.getByRole('list')).toBeHidden();
}

async function checkBalance(page, householdPath, expectedCents, viewText) {
  const balances = page.getByRole('region', { name: 'Household balances' });
  const response = await responseAfterClick(page, `${householdPath}/balances`, 'GET',
    balances.getByRole('button', { name: 'Refresh balances' }));
  const balance = await response.json();
  expect(balance.debts).toEqual([{ debtorId: BOB.id, creditorId: ALICE.id, currency: 'USD', amountCents: expectedCents }]);
  expect(balance.totals).toEqual([{ currency: 'USD', totalOwingCents: expectedCents, totalOwedCents: expectedCents }]);
  expect(balance.members.find(member => member.memberId === ALICE.id).byCurrency.USD)
    .toEqual({ owesCents: 0, owedCents: expectedCents, netBalanceCents: expectedCents });
  expect(balance.members.find(member => member.memberId === BOB.id).byCurrency.USD)
    .toEqual({ owesCents: expectedCents, owedCents: 0, netBalanceCents: -expectedCents });
  await expect(balances.getByText(viewText, { exact: true })).toBeVisible();
}

test('housemates share expenses, request payment, and replay a simulated settlement safely', async ({ page: alice, browser, baseURL }) => {
  const bobContext = await browser.newContext({ baseURL, locale: 'en-US', timezoneId: 'UTC' });
  let householdId;
  let creatorAuthorization;
  try {
    const bob = await bobContext.newPage();
    await test.step('Sign in separately, create a household, and join by invitation', async () => {
      await Promise.all([signIn(alice, ALICE), signIn(bob, BOB)]);
      await alice.getByLabel('Household name').fill(HOUSEHOLD);
      const created = await responseAfterClick(alice, '/api/households', 'POST',
        alice.getByRole('button', { name: 'Create household', exact: true }), 201);
      creatorAuthorization = await created.request().headerValue('authorization');
      householdId = (await created.json()).id;
      expect(householdId).toEqual(expect.any(String));
      expect(creatorAuthorization).toMatch(/^Bearer /);
      await expect(alice.getByRole('heading', { name: HOUSEHOLD, exact: true })).toBeVisible();

      await alice.getByRole('button', { name: 'Create invitation code' }).click();
      const invite = alice.getByLabel('Invitation code', { exact: true });
      await expect(invite).not.toHaveValue('');
      await bob.getByLabel('Your invitation code').fill(await invite.inputValue());
      await bob.getByRole('button', { name: 'Join household', exact: true }).click();
      await expect(bob.getByText(`You joined ${HOUSEHOLD}. Welcome home!`)).toBeVisible();
      await expectHousemate(bob, ALICE.name);
      await alice.getByRole('button', { name: 'Refresh households' }).click();
      await expectHousemate(alice, BOB.name);
    });

    const householdPath = `/api/households/${encodeURIComponent(householdId)}`;
    const groceries = await test.step('Save uneven equal and custom splits and check history and balances', async () => {
      // Opt out for groceries to retain manual-request/due-date coverage below.
      const equal = await saveExpense(alice, householdPath, GROCERIES, false);
      expect(equal).toMatchObject({ amountCents: 1001, splitType: 'EQUAL', participantIds: [ALICE.id, BOB.id] });
      expect(equal.sharesCents).toEqual({ [ALICE.id]: 501, [BOB.id]: 500 });
      const custom = await saveExpense(alice, householdPath, SUPPLIES);
      expect(custom).toMatchObject({ amountCents: 815, splitType: 'CUSTOM' });
      expect(custom.sharesCents).toEqual({ [ALICE.id]: 240, [BOB.id]: 575 });
      const listed = await responseAfterClick(bob, `${householdPath}/payment-requests`, 'GET',
        bob.getByRole('region', { name: 'Payment requests' }).getByRole('button', { name: 'Refresh requests' }));
      expect((await listed.json()).items).toEqual([expect.objectContaining({ expenseId: custom.id,
        creditorId: ALICE.id, debtorId: BOB.id, amountCents: 575, status: 'OUTSTANDING', dueDate: null })]);

      const history = await openExpense(alice, SUPPLIES, 'Custom shares', '$2.40', '$5.75');
      await history.getByRole('button', { name: /Back to expenses/ }).click();
      await openExpense(alice, GROCERIES, 'Equal shares', '$5.01', '$5.00');
      await checkBalance(alice, householdPath, 1075, 'You’re owed $10.75');
      await checkBalance(bob, householdPath, 1075, 'You owe $10.75');
      return equal;
    });

    const requestPath = `${householdPath}/payment-requests`;
    const dueDate = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
    const debtorRequests = bob.getByRole('region', { name: 'Payment requests' });
    const request = await test.step('Request the grocery share with a due date and open it as Bob', async () => {
      const requestShare = alice.getByRole('region', { name: 'Request a share' });
      await requestShare.getByRole('button', { name: 'Request $5.00 from Bob' }).click();
      await requestShare.getByLabel('Due date (optional)').fill(dueDate);
      const created = await responseAfterClick(alice, requestPath, 'POST',
        requestShare.getByRole('button', { name: 'Send request' }), 201);
      await expect(requestShare.getByText('Payment request sent.')).toBeVisible();
      const received = await created.json();
      expect(received).toMatchObject({ expenseId: groceries.id, creditorId: ALICE.id, debtorId: BOB.id,
        amountCents: 500, currency: 'USD', dueDate, status: 'OUTSTANDING' });

      await debtorRequests.getByRole('button', { name: 'Refresh requests' }).click();
      const receivedList = debtorRequests.getByRole('region', { name: 'Received requests' });
      const detailPath = `${requestPath}/${encodeURIComponent(received.id)}`;
      const detail = await responseAfterClick(bob, detailPath, 'GET',
        receivedList.getByRole('button', { name: `View request ${received.id}` }));
      expect(await detail.json()).toMatchObject({ id: received.id, dueDate, status: 'OUTSTANDING', amountCents: 500 });
      await expect(debtorRequests.getByText(dueDate, { exact: true })).toBeVisible();
      await expect(debtorRequests.getByText('Outstanding', { exact: true })).toBeVisible();
      return received;
    });

    const detailPath = `${requestPath}/${encodeURIComponent(request.id)}`;
    const payCalls = [];
    await bob.route(url => url.pathname === `${detailPath}/pay`, async route => {
      const outgoing = route.request();
      const { scenario } = outgoing.postDataJSON();
      const key = await outgoing.headerValue('idempotency-key');
      const response = await route.fetch({ maxRetries: 0 });
      const receipt = response.ok() ? await response.json() : null;
      const lost = scenario === 'SUCCEEDED' && receipt?.status === 'SUCCEEDED'
        && !payCalls.some(call => call.lost);
      payCalls.push({ scenario, key, status: response.status(), receipt, lost });
      // Forward every payment to the backend. Lose just the first committed success response.
      if (lost) await route.abort('connectionreset');
      else await route.fulfill({ response });
    });

    await test.step('A simulated failure leaves the payment request and balance outstanding', async () => {
      await debtorRequests.getByRole('radio', { name: 'Failure', exact: true }).check();
      await debtorRequests.getByRole('button', { name: 'Simulate payment' }).click();
      await expect(debtorRequests.getByRole('alert')).toHaveText('Simulated payment failed. The request is still outstanding.');
      await expect(debtorRequests.getByText('Outstanding', { exact: true })).toBeVisible();
      expect(payCalls).toHaveLength(1);
      expect(payCalls[0]).toMatchObject({ scenario: 'FAILED', status: 200, receipt: { status: 'FAILED', settlementId: null } });
      const refreshed = await responseAfterClick(bob, detailPath, 'GET',
        debtorRequests.getByRole('button', { name: 'Refresh requests' }));
      expect(await refreshed.json()).toMatchObject({ id: request.id, status: 'OUTSTANDING', amountCents: 500 });
      await checkBalance(bob, householdPath, 1075, 'You owe $10.75');
    });

    await test.step('Retry a committed payment after a lost response without reducing the balance twice', async () => {
      await debtorRequests.getByRole('radio', { name: 'Success', exact: true }).check();
      await debtorRequests.getByRole('button', { name: 'Simulate payment' }).click();
      const retry = debtorRequests.getByRole('button', { name: 'Retry payment' });
      await expect(retry).toBeEnabled();
      expect(payCalls).toHaveLength(2);
      expect(payCalls[1]).toMatchObject({ scenario: 'SUCCEEDED', status: 200, lost: true,
        receipt: { requestId: request.id, amountCents: 500, status: 'SUCCEEDED' } });
      expect(payCalls[1].key).toMatch(/^[A-Za-z0-9._~-]{1,128}$/);
      expect(payCalls[1].key).not.toBe(payCalls[0].key);
      await checkBalance(bob, householdPath, 575, 'You owe $5.75');

      const refreshed = await responseAfterClick(bob, detailPath, 'GET', retry);
      expect(await refreshed.json()).toMatchObject({ id: request.id, dueDate, status: 'PAID', amountCents: 500 });
      await expect(debtorRequests.getByText('Simulated payment succeeded. No money was transferred.')).toBeVisible();
      await expect(debtorRequests.getByText('Paid', { exact: true })).toBeVisible();
      await expect(debtorRequests.getByRole('button', { name: 'Simulate payment' })).toHaveCount(0);
      expect(payCalls).toHaveLength(3);
      expect(payCalls[2]).toMatchObject({ scenario: 'SUCCEEDED', key: payCalls[1].key, status: 200, lost: false });
      expect(payCalls[2].receipt).toEqual(payCalls[1].receipt);
      await checkBalance(bob, householdPath, 575, 'You owe $5.75');

      await debtorRequests.getByRole('button', { name: /Back to requests/ }).click();
      const received = debtorRequests.getByRole('region', { name: 'Received requests' });
      await expect(received.getByRole('button', { name: `View request ${request.id}` })).toContainText('Paid');
      await checkBalance(alice, householdPath, 575, 'You’re owed $5.75');
    });
  } finally {
    try {
      if (householdId && creatorAuthorization) {
        const cleanup = await alice.request.delete(`/api/test-support/households/${encodeURIComponent(householdId)}`, {
          headers: { Authorization: creatorAuthorization }, timeout: 10_000,
        });
        expect(cleanup.status(), 'Delete the test household and its nested fixtures').toBe(204);
      }
    } finally {
      await bobContext.close();
    }
  }
});
