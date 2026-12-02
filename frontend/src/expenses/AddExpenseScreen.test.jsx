import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';
import { backToHousehold, openAddExpense } from '../test/addExpense.js';

const maple = { id: 'maple', name: 'Maple House', createdBy: 'alice',
  members: [{ uid: 'alice', username: 'Alice' }, { uid: 'bob', username: 'Bob' }] };

function renderWorkspace() {
  mockApi(path => path === '/api/households' ? response([maple]) : undefined);
  render(<App authClient={fakeAuth(sdkUser('alice'))} />);
}

const householdPageVisible = () => screen.queryByRole('region', { name: 'Maple House' }) !== null;

describe('add expense screen', () => {
  it('opens from a button on the household page and returns with Back', async () => {
    renderWorkspace();
    const open = await screen.findByRole('button', { name: 'Add expense' });
    // The form is no longer on the household page itself.
    expect(screen.queryByRole('heading', { name: 'Add an expense' })).not.toBeInTheDocument();

    await openAddExpense();
    expect(window.location.hash).toBe('#add-expense');
    expect(householdPageVisible()).toBe(false);
    expect(screen.getByRole('button', { name: 'Back to Maple House' })).toHaveFocus();
    expect(screen.queryByRole('button', { name: 'Refresh households' })).not.toBeInTheDocument();

    await backToHousehold();
    expect(window.location.hash).toBe('');
    expect(householdPageVisible()).toBe(true);
    await waitFor(() => expect(open).toHaveFocus());
  });

  it('closes when the browser Back button is used', async () => {
    renderWorkspace();
    await openAddExpense();
    await act(async () => {
      window.history.back();
      await new Promise(resolve => window.addEventListener('popstate', resolve, { once: true }));
    });
    expect(screen.queryByRole('heading', { name: 'Add an expense' })).not.toBeInTheDocument();
    expect(householdPageVisible()).toBe(true);
  });

  it('opens directly from the URL and leaves without going back past the app', async () => {
    window.history.replaceState(null, '', '/#add-expense');
    const entries = window.history.length;
    renderWorkspace();
    expect(await screen.findByRole('heading', { name: 'Add an expense' })).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Back to Maple House' }));
    expect(await screen.findByRole('region', { name: 'Maple House' })).toBeInTheDocument();
    expect(window.location.hash).toBe('');
    expect(window.history.length).toBe(entries);
  });

  it('closes when switching to Settings and stays closed on returning', async () => {
    renderWorkspace();
    await openAddExpense();
    fireEvent.click(screen.getByRole('tab', { name: 'Settings' }));
    expect(screen.queryByRole('heading', { name: 'Add an expense' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('tab', { name: 'Household' }));
    expect(screen.queryByRole('heading', { name: 'Add an expense' })).not.toBeInTheDocument();
    expect(householdPageVisible()).toBe(true);
  });

  it('saves and shows the result on the screen, then the household page shows the new expense', async () => {
    let saved = false;
    const created = { id: 'e1', householdId: 'maple', description: 'Dinner', amountCents: 1000, currency: 'USD',
      payerId: 'alice', participantIds: ['alice', 'bob'], sharesCents: { alice: 500, bob: 500 },
      expenseDate: '2026-12-01', category: 'FOOD', splitType: 'EQUAL', createdBy: 'alice', createdAt: '2026-12-01T12:00:00Z' };
    mockApi((path, options = {}) => {
      if (path === '/api/households') return response([maple]);
      if (path === '/api/households/maple/expenses' && options.method === 'POST') { saved = true; return response(created, 201); }
      if (path === '/api/households/maple/expenses?limit=20') return response({ items: saved ? [created] : [], nextCursor: null });
      if (path === '/api/households/maple/payment-requests' && options.method === 'POST') return response({}, 201);
    });
    render(<App authClient={fakeAuth(sdkUser('alice'))} />);
    await openAddExpense();
    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Dinner' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '10.00' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
    // The confirmation and request progress stay on the screen after saving.
    expect(await screen.findByRole('status', { name: 'Expense saved' })).toHaveTextContent('Dinner saved.');
    expect(screen.getByRole('heading', { name: 'Add an expense' })).toBeInTheDocument();

    await backToHousehold();
    expect(await screen.findByRole('button', { name: 'View Dinner' })).toBeInTheDocument();
  });
});
