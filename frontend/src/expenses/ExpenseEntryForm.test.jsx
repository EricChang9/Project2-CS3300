import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';
import { openAddExpense } from '../test/addExpense.js';

const members = [
  { uid: 'alice', username: 'Alice' },
  { uid: 'bob', username: 'Bob' },
];
const home = { id: 'maple', name: 'Maple House', createdBy: 'alice', members };
const expensePath = '/api/households/maple/expenses';

function createdExpense(body, sharesCents) {
  return {
    id: 'expense-1', householdId: 'maple', ...body, sharesCents,
    createdBy: 'alice', createdAt: '2026-11-18T12:00:00Z',
  };
}

function renderWorkspace(createExpense = () => response({}, 201), createRequest = () => response({}, 201), household = home) {
  const fetchMock = mockApi((path, options = {}) => {
    if (path === '/api/households' && options.method !== 'POST') return response([household]);
    if (path === expensePath && options.method === 'POST') return createExpense(options);
    if (path === '/api/households/maple/payment-requests' && options.method === 'POST') return createRequest(options);
    return undefined;
  });
  render(<App authClient={fakeAuth(sdkUser('alice'))} />);
  return fetchMock;
}

async function readyForm() {
  await openAddExpense();
}

describe('household expense entry', () => {
  async function saveExpense() {
    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Dinner' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '10.00' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
    await screen.findByRole('status', { name: 'Expense saved' });
  }

  it('defaults to automatic requests, uses saved shares, and refreshes the request list', async () => {
    const fetchMock = renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 500, bob: 500 }), 201));
    await readyForm();
    expect(screen.getByLabelText('Automatically send payment requests')).toBeChecked();
    await saveExpense();
    expect(await screen.findByText('1 payment request ready.')).toBeVisible();
    const calls = fetchMock.mock.calls.filter(([path, options]) => path.endsWith('/payment-requests') && options.method === 'POST');
    expect(calls).toHaveLength(1);
    expect(JSON.parse(calls[0][1].body)).toEqual({ expenseId: 'expense-1', debtorId: 'bob' });
    expect(calls[0][1].headers.get('Authorization')).toBe('Bearer test-token');
    await waitFor(() => expect(fetchMock.mock.calls.filter(([path, options]) =>
      path.endsWith('/payment-requests') && options.method !== 'POST').length).toBeGreaterThan(1));
  });

  it('saves without requests when unchecked, then defaults back to checked for the next expense', async () => {
    const fetchMock = renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 500, bob: 500 }), 201));
    await readyForm();
    fireEvent.click(screen.getByLabelText('Automatically send payment requests'));
    await saveExpense();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save expense' })).toBeEnabled());
    expect(fetchMock.mock.calls.filter(([path, options]) => path.endsWith('/payment-requests') && options.method === 'POST')).toHaveLength(0);
    expect(screen.getByLabelText('Automatically send payment requests')).toBeChecked();
  });

  it('does not request zero shares or the payer’s own share', async () => {
    const fetchMock = renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 1000, bob: 0 }), 201));
    await readyForm();
    await saveExpense();
    expect(await screen.findByText('No payment requests needed for this expense.')).toBeVisible();
    expect(fetchMock.mock.calls.filter(([path, options]) => path.endsWith('/payment-requests') && options.method === 'POST')).toHaveLength(0);
  });

  it('disables automatic requests for an expense paid by someone else', async () => {
    const fetchMock = renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 500, bob: 500 }), 201));
    await readyForm();
    fireEvent.change(screen.getByLabelText('Paid by'), { target: { value: 'bob' } });
    expect(screen.getByLabelText('Automatically send payment requests')).toBeDisabled();
    expect(screen.getByText(/Only the person who paid can send payment requests/)).toBeVisible();
    await saveExpense();
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save expense' })).toBeEnabled());
    expect(fetchMock.mock.calls.filter(([path, options]) => path.endsWith('/payment-requests') && options.method === 'POST')).toHaveLength(0);
  });

  it('keeps a saved expense after request failure and retries without creating another expense', async () => {
    let attempts = 0;
    const fetchMock = renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 500, bob: 500 }), 201),
      () => response({}, ++attempts === 1 ? 503 : 201));
    await readyForm();
    await saveExpense();
    expect(await screen.findByRole('alert')).toHaveTextContent('The expense is saved, but requests to Bob could not be sent.');
    fireEvent.click(screen.getByRole('button', { name: 'Retry failed requests' }));
    expect(await screen.findByText('1 payment request ready.')).toBeVisible();
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(fetchMock.mock.calls.filter(([path, options]) => path === expensePath && options.method === 'POST')).toHaveLength(1);
    expect(attempts).toBe(2);
  });

  it('treats an existing active request as ready after an uncertain response', async () => {
    renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 500, bob: 500 }), 201),
      () => response({}, 409));
    await readyForm();
    await saveExpense();
    expect(await screen.findByText('1 payment request ready.')).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Retry failed requests' })).not.toBeInTheDocument();
  });

  it('sends to every other participant and retries only the unsuccessful housemate', async () => {
    const debtors = [];
    let charlieAttempts = 0;
    renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 334, bob: 333, charlie: 333 }), 201),
      options => {
        const { debtorId } = JSON.parse(options.body);
        debtors.push(debtorId);
        return response({}, debtorId === 'charlie' && ++charlieAttempts === 1 ? 503 : 201);
      }, { ...home, members: [...members, { uid: 'charlie', username: 'Charlie' }] });
    await readyForm();
    await saveExpense();
    expect(await screen.findByRole('alert')).toHaveTextContent('requests to Charlie could not be sent');
    expect(debtors).toEqual(['bob', 'charlie']);
    fireEvent.click(screen.getByRole('button', { name: 'Retry failed requests' }));
    expect(await screen.findByText('2 payment requests ready.')).toBeVisible();
    expect(debtors).toEqual(['bob', 'charlie', 'charlie']);
  });

  it('keeps the form disabled while automatic requests are pending', async () => {
    let finish;
    renderWorkspace(options => response(createdExpense(JSON.parse(options.body), { alice: 500, bob: 500 }), 201),
      () => new Promise(resolve => { finish = resolve; }));
    await readyForm();
    await saveExpense();
    await waitFor(() => expect(finish).toBeTypeOf('function'));
    expect(screen.getByRole('button', { name: 'Saving expense…' })).toBeDisabled();
    await act(async () => finish(response({}, 201)));
    expect(await screen.findByText('1 payment request ready.')).toBeVisible();
  });

  it('submits equal splits in integer cents and displays the server allocations', async () => {
    let submitted;
    const fetchMock = renderWorkspace(options => {
      submitted = JSON.parse(options.body);
      return response(createdExpense(submitted, { alice: 501, bob: 500 }), 201);
    });
    await readyForm();

    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Electricity' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '10.01' } });
    fireEvent.change(screen.getByLabelText('Paid by'), { target: { value: 'bob' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));

    expect(await screen.findByRole('status', { name: 'Expense saved' })).toHaveTextContent('Alice: $5.01');
    expect(screen.getByRole('status', { name: 'Expense saved' })).toHaveTextContent('Bob: $5.00');
    expect(submitted).toMatchObject({
      description: 'Electricity', amountCents: 1001, currency: 'USD', payerId: 'bob',
      participantIds: ['alice', 'bob'], category: 'OTHER', splitType: 'EQUAL',
    });
    expect(submitted.expenseDate).toMatch(/^\d{4}-\d{2}-\d{2}$/);
    expect(submitted).not.toHaveProperty('customAllocations');
    const call = fetchMock.mock.calls.find(([path, options]) => path === expensePath && options.method === 'POST');
    expect(call[1].headers.get('Authorization')).toBe('Bearer test-token');
    expect(screen.getByLabelText('Description')).toHaveValue('');
    expect(screen.getByLabelText('Amount (USD)')).toHaveValue('');
  });

  it('submits custom allocations as integer cents only when they match the total', async () => {
    let submitted;
    renderWorkspace(options => {
      submitted = JSON.parse(options.body);
      return response(createdExpense(submitted, submitted.customAllocations), 201);
    });
    await readyForm();

    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Groceries' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '10.01' } });
    fireEvent.click(screen.getByLabelText('Set custom shares'));
    fireEvent.change(screen.getByLabelText('Share for Alice (USD)'), { target: { value: '3.00' } });
    fireEvent.change(screen.getByLabelText('Share for Bob (USD)'), { target: { value: '7.01' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));

    expect(await screen.findByRole('status', { name: 'Expense saved' })).toHaveTextContent('Alice: $3.00');
    expect(submitted).toMatchObject({
      amountCents: 1001,
      splitType: 'CUSTOM',
      customAllocations: { alice: 300, bob: 701 },
    });
  });

  it('rejects custom totals that do not equal the expense before sending', async () => {
    const fetchMock = renderWorkspace();
    await readyForm();
    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Groceries' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '10.00' } });
    fireEvent.click(screen.getByLabelText('Set custom shares'));
    fireEvent.change(screen.getByLabelText('Share for Alice (USD)'), { target: { value: '3.00' } });
    fireEvent.change(screen.getByLabelText('Share for Bob (USD)'), { target: { value: '5.00' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('Custom shares must add up to $10.00.');
    expect(fetchMock.mock.calls.some(([path, options]) => path === expensePath && options.method === 'POST')).toBe(false);
  });

  it('keeps the form pending until save completes, then shows a recoverable server error', async () => {
    let finish;
    const fetchMock = renderWorkspace(() => new Promise(resolve => { finish = resolve; }));
    await readyForm();
    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Internet' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '45.00' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
    expect(await screen.findByRole('button', { name: 'Saving expense…' })).toBeDisabled();
    expect(screen.getByLabelText('Description')).toBeDisabled();
    await waitFor(() => expect(finish).toBeTypeOf('function'));

    await act(async () => finish(response({}, 503)));
    expect(await screen.findByRole('alert')).toHaveTextContent('Expense saving is temporarily unavailable.');
    expect(screen.getByLabelText('Description')).toHaveValue('Internet');
    expect(screen.getByLabelText('Amount (USD)')).toHaveValue('45.00');
    expect(screen.getByRole('button', { name: 'Save expense' })).toBeEnabled();
    expect(fetchMock.mock.calls.filter(([path, options]) => path === expensePath && options.method === 'POST')).toHaveLength(1);
  });
});
