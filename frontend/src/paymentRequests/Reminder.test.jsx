import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';

const household = {
  id: 'maple', name: 'Maple House', createdBy: 'alice',
  members: [{ uid: 'alice', username: 'Alice' }, { uid: 'bob', username: 'Bob' }],
};
const outstanding = {
  id: 'rent-request', householdId: household.id, expenseId: 'rent-expense', expenseDescription: 'Rent',
  creditorId: 'alice', debtorId: 'bob', currency: 'USD', amountCents: 1250, dueDate: null, status: 'OUTSTANDING',
};
const requestsPath = '/api/households/maple/payment-requests';
const detailPath = `${requestsPath}/${outstanding.id}`;
const remindersPath = `${detailPath}/reminders`;
const unconfirmedMessage = 'Delivery could not be confirmed. The reminder may already have been sent.';

function receipt(result, { pending = false, retryable = false } = {}) {
  return response({ id: 'reminder-attempt', requestId: outstanding.id, result, pending, retryable }, pending ? 202 : 200);
}

function renderReminder({ item = outstanding, detail = item, connection = 'CONNECTED', send = () => receipt('SENT') } = {}) {
  const api = mockApi((path, options) => {
    if (path === '/api/households') return response([household]);
    if (path === '/api/gmail/connection') return response({ status: connection });
    if (path === requestsPath) return response({ items: [item] });
    if (path === detailPath) return response(detail);
    if (path === remindersPath && options?.method === 'POST') return send();
  });

  return { api, ...render(<App authClient={fakeAuth(sdkUser())} />) };
}

async function openRequest() {
  const view = within(await screen.findByRole('region', { name: 'Payment requests' }));
  fireEvent.click(await view.findByRole('button', { name: `View request ${outstanding.id}` }));
  await view.findByRole('heading', { name: 'Rent' });
  return view;
}

function reminderPosts(api) {
  return api.mock.calls.filter(([path]) => path === remindersPath).map(([, options]) => ({
    method: options.method, key: options.headers.get('Idempotency-Key'), body: options.body,
  }));
}

describe('manual payment request reminders', () => {
  beforeEach(() => sessionStorage.clear());
  afterEach(() => sessionStorage.clear());

  it.each([
    ['a request that is paid in its detail', { status: 'PAID' }, 'Paid'],
    ['the request debtor', { creditorId: 'bob', debtorId: 'alice' }, 'Outstanding'],
  ])('hides the reminder action for %s', async (_, overrides, status) => {
    const { api } = renderReminder({ detail: { ...outstanding, ...overrides } });
    const view = await openRequest();

    expect(view.getByText(status, { exact: true })).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Send reminder' })).not.toBeInTheDocument();
    expect(reminderPosts(api)).toHaveLength(0);
  });

  it.each([
    ['DISCONNECTED', 'Connect Gmail to send reminders.'],
    ['REAUTHORIZATION_REQUIRED', 'Reconnect Gmail to send reminders.'],
  ])('explains Gmail consent when its connection is %s', async (connection, label) => {
    const { api } = renderReminder({ connection });
    const view = await openRequest();

    expect(await view.findByRole('link', { name: label })).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Send reminder' })).not.toBeInTheDocument();
    expect(reminderPosts(api)).toHaveLength(0);
  });

  it('asks the creditor to reconnect when Gmail authorization expires during a send', async () => {
    const { api } = renderReminder({ send: () => receipt('AUTHORIZATION_REQUIRED', { retryable: true }) });
    const view = await openRequest();
    fireEvent.click(await view.findByRole('button', { name: 'Send reminder' }));

    expect(await view.findByRole('alert')).toHaveTextContent('Gmail authorization is required to send the reminder.');
    expect(view.queryByRole('button', { name: 'Retry reminder' })).not.toBeInTheDocument();
    // The link opens the Settings tab, where Gmail is managed.
    fireEvent.click(view.getByRole('link', { name: 'Reconnect Gmail to send reminders.' }));
    const connection = within(await screen.findByRole('region', { name: 'Gmail connection' }));
    expect(connection.getByRole('button', { name: 'Reconnect Gmail' })).toBeEnabled();
    expect(reminderPosts(api)).toHaveLength(1);
  });

  it.each([
    ['SENT', 'Reminder sent.'],
    ['SIMULATED', 'Reminder simulated.'],
  ])('prevents duplicate clicks and reports %s delivery', async (result, text) => {
    const pending = Promise.withResolvers();
    const { api } = renderReminder({ send: () => pending.promise });
    const view = await openRequest();

    fireEvent.click(await view.findByRole('button', { name: 'Send reminder' }));
    const sending = view.getByRole('button', { name: 'Sending reminder…' });
    expect(sending).toBeDisabled();
    fireEvent.click(sending);
    await waitFor(() => expect(reminderPosts(api)).toHaveLength(1));

    pending.resolve(receipt(result));
    expect(await view.findByText(text)).toHaveAttribute('role', 'status');
    expect(view.getByText('Outstanding', { exact: true })).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Send reminder' })).not.toBeInTheDocument();
    expect(reminderPosts(api)).toEqual([{
      method: 'POST', key: expect.stringMatching(/^[A-Za-z0-9._~-]{1,128}$/), body: undefined,
    }]);
  });

  it('retries a confirmed failure with a fresh key', async () => {
    let calls = 0;
    const { api } = renderReminder({ send: () => ++calls === 1
      ? receipt('UNAVAILABLE', { retryable: true }) : receipt('SENT') });
    const view = await openRequest();

    fireEvent.click(await view.findByRole('button', { name: 'Send reminder' }));
    const retry = await view.findByRole('button', { name: 'Retry reminder' });
    expect(view.getByRole('alert')).toBeInTheDocument();
    expect(view.getByText('Outstanding', { exact: true })).toBeInTheDocument();
    fireEvent.click(retry);

    expect(await view.findByText('Reminder sent.')).toBeInTheDocument();
    const requests = reminderPosts(api);
    expect(requests).toHaveLength(2);
    expect(requests[0].key).toBeTruthy();
    expect(requests[1].key).toBeTruthy();
    expect(requests[1].key).not.toBe(requests[0].key);
  });

  it.each([
    ['a network error', 'Retry reminder'],
    ['HTTP 202', 'Check reminder status'],
  ])('keeps the same key when recovering from %s', async (failure, label) => {
    let calls = 0;
    const { api } = renderReminder({ send: () => {
      if (++calls === 2) return receipt('SENT');
      if (failure === 'a network error') throw new TypeError('Connection dropped');
      return receipt(null, { pending: true });
    } });
    const view = await openRequest();

    fireEvent.click(await view.findByRole('button', { name: 'Send reminder' }));
    fireEvent.click(await view.findByRole('button', { name: label }));

    expect(await view.findByText('Reminder sent.')).toBeInTheDocument();
    const requests = reminderPosts(api);
    expect(requests).toHaveLength(2);
    expect(requests[0].key).toBeTruthy();
    expect(requests[1]).toEqual(requests[0]);
  });

  it('only offers a same-key status check when delivery is unconfirmed', async () => {
    const { api } = renderReminder({ send: () => receipt('DELIVERY_UNCONFIRMED') });
    const view = await openRequest();

    fireEvent.click(await view.findByRole('button', { name: 'Send reminder' }));
    expect(await view.findByText(unconfirmedMessage)).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Send reminder' })).not.toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Retry reminder' })).not.toBeInTheDocument();
    fireEvent.click(view.getByRole('button', { name: 'Check reminder status' }));

    expect(await view.findByText(unconfirmedMessage)).toBeInTheDocument();
    const requests = reminderPosts(api);
    expect(requests).toHaveLength(2);
    expect(requests[0].key).toBeTruthy();
    expect(requests[1]).toEqual(requests[0]);
  });

  it('recovers an unresolved attempt with its original key after opening the app again', async () => {
    const original = renderReminder({ send: () => receipt(null, { pending: true }) });
    const firstView = await openRequest();
    fireEvent.click(await firstView.findByRole('button', { name: 'Send reminder' }));
    await firstView.findByRole('button', { name: 'Check reminder status' });
    const [firstRequest] = reminderPosts(original.api);
    original.unmount();

    const { api } = renderReminder();
    const restored = await openRequest();
    fireEvent.click(await restored.findByRole('button', { name: 'Check reminder status' }));

    expect(await restored.findByText('Reminder sent.')).toBeInTheDocument();
    expect(firstRequest.key).toBeTruthy();
    expect(reminderPosts(api)).toEqual([firstRequest]);
  });
});
