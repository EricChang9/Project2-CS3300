import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';
import { backToHousehold, openAddExpense } from '../test/addExpense.js';

const home = id => ({ id, name: id === 'maple' ? 'Maple House' : 'Cedar House',
  createdBy: 'alice', members: [{ uid: 'alice', username: 'Alice' }] });
const monthOf = date => `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}`;
const month = () => monthOf(new Date());
const previousMonth = () => monthOf(new Date(new Date().getFullYear(), new Date().getMonth() - 1, 1));
const path = (id, value) => `/api/households/${id}/expenses/summary?month=${value}`;
const spending = (total = 1500, personal = 650) => ({ month: month(), currencies: [{ currency: 'USD',
  totalCents: total, personalShareCents: personal, expenseCount: 2,
  categories: [{ category: 'GROCERIES', totalCents: total - 400, personalShareCents: personal - 250 },
    { category: 'UTILITIES', totalCents: 400, personalShareCents: 250 }] }] });
const panel = () => screen.getByRole('region', { name: 'Monthly spending' });
const table = () => within(panel()).getByRole('table', { name: 'Spending by category (USD)' });

describe('monthly spending', () => {
  it('shows household totals, personal shares, and grand totals by category', async () => {
    mockApi(requestPath => requestPath === '/api/households' ? response([home('maple')])
      : requestPath === path('maple', month()) ? response(spending()) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);

    const view = await screen.findByRole('region', { name: 'Monthly spending' });
    expect(await within(view).findByText('2 expenses')).toBeInTheDocument();
    expect(within(view).getByText('Household spend (USD)')).toBeInTheDocument();
    expect(within(view).getByText('Your share (USD)')).toBeInTheDocument();
    expect(within(table()).getByRole('row', { name: 'Groceries $11.00 $4.00' })).toBeInTheDocument();
    expect(within(table()).getByRole('row', { name: 'Utilities $4.00 $2.50' })).toBeInTheDocument();
    expect(within(table()).getByRole('row', { name: 'Grand total $15.00 $6.50' })).toBeInTheDocument();
  });

  it('changes the month and shows an empty state instead of the previous summary', async () => {
    const earlier = previousMonth();
    const fetchMock = mockApi(requestPath => requestPath === '/api/households' ? response([home('maple')])
      : requestPath === path('maple', month()) ? response(spending())
        : requestPath === path('maple', earlier) ? response({ month: earlier, currencies: [] }) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    const view = await screen.findByRole('region', { name: 'Monthly spending' });
    expect(await within(view).findByText('2 expenses')).toBeInTheDocument();
    fireEvent.change(within(panel()).getByLabelText('Month'), { target: { value: earlier } });
    expect(within(panel()).queryByText('2 expenses')).not.toBeInTheDocument();
    expect(await within(panel()).findByText('No expenses recorded for this month.')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([requestPath]) => requestPath === path('maple', earlier))).toBe(true);
  });

  it('does not show a late response from the previous month', async () => {
    const earlier = previousMonth();
    let resolveEarlier;
    const fetchMock = mockApi(requestPath => requestPath === '/api/households' ? response([home('maple')])
      : requestPath === path('maple', month()) ? response(spending())
        : requestPath === path('maple', earlier) ? new Promise(resolve => { resolveEarlier = resolve; }) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    await screen.findByRole('region', { name: 'Monthly spending' });
    await within(panel()).findByText('2 expenses');
    fireEvent.change(within(panel()).getByLabelText('Month'), { target: { value: earlier } });
    await waitFor(() => expect(fetchMock.mock.calls.some(([requestPath]) => requestPath === path('maple', earlier))).toBe(true));
    fireEvent.change(within(panel()).getByLabelText('Month'), { target: { value: month() } });
    expect(await within(panel()).findByText('2 expenses')).toBeInTheDocument();
    await act(async () => { resolveEarlier(response({ month: earlier, currencies: [] })); });
    expect(within(panel()).queryByText('No expenses recorded for this month.')).not.toBeInTheDocument();
    expect(within(table()).getByRole('row', { name: 'Grand total $15.00 $6.50' })).toBeInTheDocument();
  });

  it('loads the new household without showing the old household totals', async () => {
    let resolveCedar;
    const fetchMock = mockApi(requestPath => requestPath === '/api/households' ? response([home('maple'), home('cedar')])
      : requestPath === path('maple', month()) ? response(spending())
        : requestPath === path('cedar', month()) ? new Promise(resolve => { resolveCedar = resolve; }) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    await screen.findByRole('region', { name: 'Monthly spending' });
    await within(panel()).findByText('2 expenses');
    fireEvent.change(screen.getByLabelText('Current household'), { target: { value: 'cedar' } });
    await waitFor(() => expect(fetchMock.mock.calls.some(([requestPath]) => requestPath === path('cedar', month()))).toBe(true));
    expect(within(panel()).getByRole('status')).toHaveTextContent('Loading monthly spending');
    expect(within(panel()).queryByText('$15.00')).not.toBeInTheDocument();
    await act(async () => { resolveCedar(response(spending(400, 100))); });
    expect(await within(panel()).findByText('Household spend (USD)')).toBeInTheDocument();
    const newTable = await within(panel()).findByRole('table', { name: 'Spending by category (USD)' });
    expect(within(newTable).getByRole('row', { name: 'Grand total $4.00 $1.00' })).toBeInTheDocument();
    expect(within(panel()).queryByText('$15.00')).not.toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([requestPath]) => requestPath === path('cedar', month()))).toBe(true);
  });

  it('refreshes totals and shares after expense creation', async () => {
    let created = false;
    let reads = 0;
    mockApi((requestPath, options) => {
      if (requestPath === '/api/households') return response([home('maple')]);
      if (requestPath === '/api/households/maple/expenses' && options.method === 'POST') {
        created = true;
        return response({ id: 'new', description: 'Internet bill', amountCents: 300,
          sharesCents: { alice: 300 } }, 201);
      }
      if (requestPath === path('maple', month())) {
        reads += 1;
        return response(created ? spending() : { month: month(), currencies: [] });
      }
    });
    render(<App authClient={fakeAuth(sdkUser())} />);
    const view = await screen.findByRole('region', { name: 'Monthly spending' });
    expect(await within(view).findByText('No expenses recorded for this month.')).toBeInTheDocument();
    await openAddExpense();
    fireEvent.change(screen.getByLabelText('Description'), { target: { value: 'Internet bill' } });
    fireEvent.change(screen.getByLabelText('Amount (USD)'), { target: { value: '3.00' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save expense' }));
    await screen.findByRole('status', { name: 'Expense saved' });
    await backToHousehold();
    const newTable = await within(panel()).findByRole('table', { name: 'Spending by category (USD)' });
    expect(within(newTable).getByRole('row', { name: 'Grand total $15.00 $6.50' })).toBeInTheDocument();
    expect(reads).toBeGreaterThanOrEqual(2);
  });

  it('shows a loading state while the monthly summary is being fetched', async () => {
    let resolveSummary;
    const fetchMock = mockApi(requestPath => requestPath === '/api/households' ? response([home('maple')])
      : requestPath === path('maple', month()) ? new Promise(resolve => { resolveSummary = resolve; }) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    const view = await screen.findByRole('region', { name: 'Monthly spending' });
    expect(within(view).getByRole('status')).toHaveTextContent('Loading monthly spending');
    await waitFor(() => expect(fetchMock.mock.calls.some(([requestPath]) => requestPath === path('maple', month()))).toBe(true));
    resolveSummary(response(spending()));
    expect(await within(view).findByText('2 expenses')).toBeInTheDocument();
  });

  it('shows a retry action when the summary request fails', async () => {
    let failed = true;
    mockApi(requestPath => requestPath === '/api/households' ? response([home('maple')])
      : requestPath === path('maple', month()) ? failed ? response({}, 503) : response(spending()) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    const view = await screen.findByRole('region', { name: 'Monthly spending' });
    expect(await within(view).findByRole('alert')).toHaveTextContent('We could not load monthly spending.');
    failed = false;
    fireEvent.click(within(panel()).getByRole('button', { name: 'Try again' }));
    const newTable = await within(panel()).findByRole('table', { name: 'Spending by category (USD)' });
    expect(within(newTable).getByRole('row', { name: 'Grand total $15.00 $6.50' })).toBeInTheDocument();
  });

  it('shows independent grand totals for each currency', async () => {
    const twoCurrencies = spending();
    twoCurrencies.currencies.push({ currency: 'EUR', totalCents: 800, personalShareCents: 200,
      expenseCount: 1, categories: [{ category: 'HOUSING', totalCents: 800, personalShareCents: 200 }] });
    mockApi(requestPath => requestPath === '/api/households' ? response([home('maple')])
      : requestPath === path('maple', month()) ? response(twoCurrencies) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    const view = await screen.findByRole('region', { name: 'Monthly spending' });
    const eur = await within(view).findByRole('table', { name: 'Spending by category (EUR)' });
    expect(within(eur).getByRole('row', { name: 'Grand total 8.00 EUR 2.00 EUR' })).toBeInTheDocument();
    expect(within(table()).getByRole('row', { name: 'Grand total $15.00 $6.50' })).toBeInTheDocument();
  });
});
