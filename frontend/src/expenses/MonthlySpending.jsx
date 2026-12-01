import { useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthProvider.jsx';
import { formatBalanceCents } from './money.js';

const CATEGORIES = {
  HOUSING: 'Housing', UTILITIES: 'Utilities', GROCERIES: 'Groceries',
  HOUSEHOLD_SUPPLIES: 'Household supplies', TRANSPORTATION: 'Transportation',
  ENTERTAINMENT: 'Entertainment', OTHER: 'Other',
};

function currentMonth() {
  const now = new Date();
  return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
}

function errorMessage(error) {
  if (error.status === 401) return 'Your session expired. Sign in again to view spending.';
  if (error.status === 403 || error.status === 404) return 'You can no longer view this household’s spending.';
  return 'We could not load monthly spending. Please try again.';
}

export default function MonthlySpending({ household, refreshToken = 0 }) {
  const { request } = useAuth();
  const [month, setMonth] = useState(currentMonth);
  const [result, setResult] = useState(null);
  const [retryVersion, setRetryVersion] = useState(0);
  const key = JSON.stringify([household.id, month, refreshToken, retryVersion]);

  useEffect(() => {
    const controller = new AbortController();
    setResult({ key, loading: true, summary: null, error: '' });
    async function load() {
      if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(month)) {
        setResult({ key, loading: false, summary: null, error: 'Choose a valid month.' });
        return;
      }
      try {
        const summary = await request(`/api/households/${encodeURIComponent(household.id)}/expenses/summary?month=${month}`, {
          signal: controller.signal,
        });
        if (!controller.signal.aborted) setResult({ key, loading: false, summary, error: '' });
      } catch (failure) {
        if (failure.name !== 'AbortError' && !controller.signal.aborted) {
          setResult({ key, loading: false, summary: null, error: errorMessage(failure) });
        }
      }
    }
    load();
    return () => controller.abort();
  }, [key, household.id, month, request]);

  const active = result?.key === key ? result : null;
  const currencies = active?.summary?.currencies || [];

  return <section className="card monthly-spending" aria-labelledby="monthly-spending-title">
    <div className="monthly-spending-heading">
      <div><p className="eyebrow">YOUR SPENDING AT A GLANCE</p><h2 id="monthly-spending-title">Monthly spending</h2></div>
      <div className="monthly-spending-actions">
        <label htmlFor="spending-month">Month</label>
        <input id="spending-month" type="month" value={month} onChange={event => setMonth(event.target.value)} />
      </div>
    </div>
    {!active || active.loading ? <p role="status">Loading monthly spending…</p>
      : active.error ? <div><p className="error" role="alert">{active.error}</p>
          <button type="button" className="secondary" onClick={() => setRetryVersion(version => version + 1)}>Try again</button></div>
        : currencies.length === 0 ? <p className="muted">No expenses recorded for this month.</p>
          : <div className="monthly-spending-currencies">{currencies.map(currency => <section key={currency.currency} className="monthly-spending-currency">
            <div className="monthly-spending-total"><div><span className="muted">Household spend ({currency.currency})</span>
              <strong>{formatBalanceCents(currency.totalCents, currency.currency)}</strong></div>
              <div><span className="muted">Your share ({currency.currency})</span>
                <strong>{formatBalanceCents(currency.personalShareCents, currency.currency)}</strong></div>
              <span className="muted">{currency.expenseCount} {currency.expenseCount === 1 ? 'expense' : 'expenses'}</span></div>
            <div className="monthly-spending-table-wrap"><table className="monthly-spending-table">
              <caption>Spending by category ({currency.currency})</caption>
              <thead><tr><th scope="col">Category</th><th scope="col">Household spend</th><th scope="col">Your share</th></tr></thead>
              <tbody>{currency.categories.map(category => <tr key={category.category}>
                <th scope="row">{CATEGORIES[category.category] || category.category}</th>
                <td>{formatBalanceCents(category.totalCents, currency.currency)}</td>
                <td>{formatBalanceCents(category.personalShareCents, currency.currency)}</td>
              </tr>)}</tbody>
              <tfoot><tr><th scope="row">Grand total</th>
                <td>{formatBalanceCents(currency.totalCents, currency.currency)}</td>
                <td>{formatBalanceCents(currency.personalShareCents, currency.currency)}</td>
              </tr></tfoot>
            </table></div>
          </section>)}</div>}
    <p className="field-help">Household spend is the full expense amount. Your share is the amount allocated to you, regardless of who paid.</p>
  </section>;
}
