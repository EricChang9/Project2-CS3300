import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';

const household = {
  id: 'maple', name: 'Maple House', createdBy: 'alice',
  members: [{ uid: 'alice', username: 'Alice' }, { uid: 'bob', username: 'Bob' }],
};
const outstandingRequest = {
  id: 'power-request', expenseId: 'power-expense', expenseDescription: 'Power bill',
  householdId: household.id, debtorId: 'alice', creditorId: 'bob', currency: 'USD',
  amountCents: 500, dueDate: null, status: 'OUTSTANDING',
};
const requestsUrl = '/api/households/maple/payment-requests';
const requestUrl = `${requestsUrl}/${outstandingRequest.id}`;
const paymentUrl = `${requestUrl}/pay`;
const balancesUrl = '/api/households/maple/balances';
const successMessage = 'Simulated payment succeeded. No money was transferred.';

function receipt(status) {
  return response({
    id: 'attempt-1', requestId: outstandingRequest.id, debtorId: 'alice', creditorId: 'bob',
    currency: 'USD', amountCents: 500, gatewayReference: 'mock-attempt-1', status,
    settlementId: status === 'SUCCEEDED' ? 'payment-request-power-request' : null,
  });
}

function renderPayment({ item = outstandingRequest, pay = () => response({}, 500) } = {}) {
  let status = item.status;
  function settle() {
    status = 'PAID';
    return receipt('SUCCEEDED');
  }

  const api = mockApi((path, options) => {
    if (path === '/api/households') return response([household]);
    if (path === requestsUrl) return response({ items: [{ ...item, status }] });
    if (path === requestUrl) return response({ ...item, status });
    if (path === paymentUrl && options.method === 'POST') return pay(settle);
    if (path === balancesUrl) {
      const debts = status === 'PAID' ? [] : [{ debtorId: item.debtorId, creditorId: item.creditorId,
        amountCents: item.amountCents, currency: item.currency }];
      return response({ householdId: household.id, debts, members: [{ memberId: 'alice', byCurrency: {} }], totals: [] });
    }
  });

  render(<App authClient={fakeAuth(sdkUser())} />);
  return api;
}

async function openRequest() {
  const view = within(await screen.findByRole('region', { name: 'Payment requests' }));
  fireEvent.click(await view.findByRole('button', { name: `View request ${outstandingRequest.id}` }));
  await view.findByRole('heading', { name: 'Power bill' });
  return view;
}

async function expectPaidInReceivedList(view) {
  fireEvent.click(await view.findByRole('button', { name: '← Back to requests' }));
  const received = within(await view.findByRole('region', { name: 'Received requests' }));
  expect(received.getByRole('button', { name: `View request ${outstandingRequest.id}` })).toHaveTextContent('Paid');
}

function payments(api) {
  return api.mock.calls.filter(([path]) => path === paymentUrl).map(([, options]) => ({
    method: options.method, key: options.headers.get('Idempotency-Key'), body: JSON.parse(options.body),
  }));
}

describe('mock payment on a payment request', () => {
  it('prevents duplicate clicks while pending and refreshes requests and balances after success', async () => {
    const pending = Promise.withResolvers();
    const api = renderPayment({ pay: async settle => {
      await pending.promise;
      return settle();
    } });
    const balances = within(await screen.findByRole('region', { name: 'Household balances' }));
    await balances.findByRole('button', { name: 'Mark paid (demo)' });
    const view = await openRequest();

    expect(view.getByText('This is a simulation. No money will be transferred.')).toBeInTheDocument();
    expect(view.getByRole('radio', { name: 'Success' })).toBeChecked();
    const submit = view.getByRole('button', { name: 'Simulate payment' });
    fireEvent.click(submit);
    const pendingSubmit = view.getByRole('button', { name: 'Simulating…' });
    expect(pendingSubmit).toBeDisabled();
    expect(view.getByRole('radio', { name: 'Failure' })).toBeDisabled();
    fireEvent.click(pendingSubmit);
    await waitFor(() => expect(payments(api)).toHaveLength(1));

    pending.resolve();
    expect(await view.findByText(successMessage)).toHaveAttribute('role', 'status');
    expect(await view.findByText('Paid', { exact: true })).toBeInTheDocument();
    expect(await balances.findByText('Everyone is settled up.')).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Simulate payment' })).not.toBeInTheDocument();
    await expectPaidInReceivedList(view);
    expect(api.mock.calls.filter(([path]) => path === requestUrl).length).toBeGreaterThanOrEqual(2);
    expect(payments(api)).toEqual([{
      method: 'POST', key: expect.stringMatching(/^[A-Za-z0-9._~-]{1,128}$/), body: { scenario: 'SUCCEEDED' },
    }]);
  });

  it('leaves the request and balances outstanding after a failed simulation and gives a new attempt a new key', async () => {
    const api = renderPayment({ pay: () => receipt('FAILED') });
    const balances = within(await screen.findByRole('region', { name: 'Household balances' }));
    await balances.findByRole('button', { name: 'Mark paid (demo)' });
    const view = await openRequest();

    fireEvent.click(view.getByRole('radio', { name: 'Failure' }));
    fireEvent.click(view.getByRole('button', { name: 'Simulate payment' }));
    expect(await view.findByRole('alert')).toHaveTextContent('Simulated payment failed. The request is still outstanding.');
    expect(view.getByText('Outstanding', { exact: true })).toBeInTheDocument();
    expect(balances.getByRole('button', { name: 'Mark paid (demo)' })).toBeInTheDocument();
    expect(view.queryByText(successMessage)).not.toBeInTheDocument();

    fireEvent.click(view.getByRole('radio', { name: 'Failure' }));
    fireEvent.click(view.getByRole('button', { name: 'Simulate payment' }));
    await view.findByRole('alert');
    expect(payments(api).map(payment => payment.body)).toEqual([{ scenario: 'FAILED' }, { scenario: 'FAILED' }]);
    const [first, second] = payments(api);
    expect(first.key).toBeTruthy();
    expect(second.key).toBeTruthy();
    expect(second.key).not.toBe(first.key);
  });

  it.each(['network error', 'server error'])('reuses the same key and scenario after a %s', async failure => {
    let attempts = 0;
    const api = renderPayment({ pay: settle => {
      if (++attempts === 2) return settle();
      if (failure === 'network error') throw new TypeError('Connection lost');
      return response({}, 503);
    } });
    const view = await openRequest();
    fireEvent.click(view.getByRole('button', { name: 'Simulate payment' }));

    const retry = await view.findByRole('button', { name: 'Retry payment' });
    expect(view.getByRole('alert')).toBeInTheDocument();
    expect(view.getByText('Outstanding', { exact: true })).toBeInTheDocument();
    fireEvent.click(retry);
    expect(await view.findByText(successMessage)).toBeInTheDocument();
    const [first, second] = payments(api);
    expect(payments(api)).toHaveLength(2);
    expect(first.key).toBeTruthy();
    expect(second).toEqual(first);
    expect(first.body).toEqual({ scenario: 'SUCCEEDED' });
  });

  it('refreshes balances when a request was paid before its payment response was lost', async () => {
    const api = renderPayment({ pay: settle => {
      settle();
      throw new TypeError('Connection lost after settlement');
    } });
    const balances = within(await screen.findByRole('region', { name: 'Household balances' }));
    await balances.findByRole('button', { name: 'Mark paid (demo)' });
    const view = await openRequest();

    fireEvent.click(view.getByRole('button', { name: 'Simulate payment' }));
    expect(await view.findByRole('button', { name: 'Retry payment' })).toBeInTheDocument();
    expect(view.getByText('Outstanding', { exact: true })).toBeInTheDocument();
    fireEvent.click(view.getByRole('button', { name: 'Refresh requests' }));

    expect(await view.findByText('Paid', { exact: true })).toBeInTheDocument();
    expect(await balances.findByText('Everyone is settled up.')).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Retry payment' })).not.toBeInTheDocument();
    expect(view.queryByRole('alert')).not.toBeInTheDocument();
    expect(view.queryByText(successMessage)).not.toBeInTheDocument();
    await expectPaidInReceivedList(view);
    expect(payments(api)).toHaveLength(1);
  });

  it.each([
    ['creditor', { debtorId: 'bob', creditorId: 'alice' }, 'Outstanding'],
    ['debtor on a paid request', { status: 'PAID' }, 'Paid'],
  ])('does not offer payment controls to the %s', async (_, overrides, label) => {
    const api = renderPayment({ item: { ...outstandingRequest, ...overrides } });
    const view = await openRequest();

    expect(view.getByText(label, { exact: true })).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Simulate payment' })).not.toBeInTheDocument();
    expect(view.queryByRole('group', { name: 'Simulated outcome' })).not.toBeInTheDocument();
    expect(payments(api)).toHaveLength(0);
  });

  it('reports a server authorization rejection and removes the payment action', async () => {
    const api = renderPayment({ pay: () => response({}, 403) });
    const view = await openRequest();
    fireEvent.click(view.getByRole('button', { name: 'Simulate payment' }));

    expect(await view.findByRole('alert')).toHaveTextContent('You are not allowed to pay this request.');
    expect(view.queryByRole('button', { name: 'Simulate payment' })).not.toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Retry payment' })).not.toBeInTheDocument();
    expect(view.queryByText(successMessage)).not.toBeInTheDocument();
    expect(payments(api)).toHaveLength(1);
  });

  it('refreshes a request and its balance when the payment has already been settled elsewhere', async () => {
    const api = renderPayment({ pay: settle => {
      settle();
      return response({}, 409);
    } });
    const balances = within(await screen.findByRole('region', { name: 'Household balances' }));
    await balances.findByRole('button', { name: 'Mark paid (demo)' });
    const view = await openRequest();

    fireEvent.click(view.getByRole('button', { name: 'Simulate payment' }));
    expect(await view.findByRole('alert')).toHaveTextContent(/request or balance has changed/i);
    expect(await view.findByText('Paid', { exact: true })).toBeInTheDocument();
    expect(await balances.findByText('Everyone is settled up.')).toBeInTheDocument();
    expect(view.queryByRole('button', { name: 'Simulate payment' })).not.toBeInTheDocument();
    expect(view.queryByText(successMessage)).not.toBeInTheDocument();
    await expectPaidInReceivedList(view);
    expect(payments(api)).toHaveLength(1);
  });
});
