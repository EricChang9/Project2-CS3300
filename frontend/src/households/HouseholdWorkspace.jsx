import { useCallback, useEffect, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider.jsx';
import { useHouseholds } from './HouseholdProvider.jsx';
import InvitationShare from '../invitations/InvitationShare.jsx';
import JoinHousehold from '../invitations/JoinHousehold.jsx';
import AddExpenseScreen from '../expenses/AddExpenseScreen.jsx';
import ExpenseHistory from '../expenses/ExpenseHistory.jsx';
import MonthlySpending from '../expenses/MonthlySpending.jsx';
import HouseholdBalance from '../expenses/HouseholdBalance.jsx';
import PaymentRequests from '../paymentRequests/PaymentRequests.jsx';
import usePaymentRequests from '../paymentRequests/usePaymentRequests.js';
import GmailConnection from '../gmail/GmailConnection.jsx';
import useGmailConnection from '../gmail/useGmailConnection.js';
import AccountSettings from '../settings/AccountSettings.jsx';
import HousematesMenu from './HousematesMenu.jsx';
import useAddExpenseScreen from './useAddExpenseScreen.js';

function CreateHousehold() {
  const { create } = useHouseholds();
  const [name, setName] = useState('');
  const [pending, setPending] = useState(false);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState('');

  async function submit(event) {
    event.preventDefault();
    if (pending) return;
    setError(''); setNotice('');
    if (!name.trim()) { setError('Give your household a name.'); return; }
    setPending(true);
    try {
      const created = await create(name.trim());
      if (created) { setName(''); setNotice(`${created.name} was created.`); }
    } catch (failure) {
      if (failure.name !== 'AbortError') setError(failure.status === 400
        ? 'Use a household name between 1 and 80 characters.' : 'We could not create the household. Check your households before trying again.');
    } finally { setPending(false); }
  }

  return <section className="card" aria-labelledby="create-household-title">
    <p className="eyebrow">A PLACE FOR YOUR PEOPLE</p><h2 id="create-household-title">Create a household</h2>
    <p className="muted">Give your shared space a name, then invite the people who make it home.</p>
    {error && <p role="alert" className="error">{error}</p>}
    {notice && <p role="status" className="notice">{notice}</p>}
    <form onSubmit={submit} aria-busy={pending}><fieldset disabled={pending}>
      <label htmlFor="household-name">Household name</label>
      <div className="inline-form"><input id="household-name" name="householdName" maxLength={80} required placeholder="e.g. The Maple House" value={name} onChange={e => setName(e.target.value)} />
        <button className="primary" type="submit">{pending ? 'Creating…' : 'Create household'}</button></div>
    </fieldset></form>
  </section>;
}

/** `tab` comes from the app shell, which shows the tab buttons in the page header. */
export default function HouseholdWorkspace({ tab = 'household', darkMode = false, onDarkModeChange }) {
  const { user } = useAuth();
  const { households, selectedHousehold, selectedId, select, loading, error, refresh } = useHouseholds();
  const [expenseRefresh, setExpenseRefresh] = useState(0);
  const [paymentRefresh, setPaymentRefresh] = useState(0);
  const refreshBalances = useCallback(() => setPaymentRefresh(version => version + 1), []);
  const paymentRequests = usePaymentRequests(selectedHousehold?.id);
  // Gmail state lives here, outside both tabs, because payment reminders on the Household tab also use it.
  const gmail = useGmailConnection();
  const [addExpenseOpen, openAddExpense, closeAddExpense] = useAddExpenseScreen();
  const addingExpense = addExpenseOpen && tab === 'household' && !!selectedHousehold;
  const onExpenseSaved = useCallback(() => setExpenseRefresh(version => version + 1), []);
  // Coming back from the Add expense screen, return focus to the button that opened it.
  const addExpenseButton = useRef(null);
  const wasAdding = useRef(addingExpense);
  useEffect(() => {
    if (wasAdding.current && !addingExpense) addExpenseButton.current?.focus();
    wasAdding.current = addingExpense;
  }, [addingExpense]);
  return <div className="workspace">
    <div className="workspace-heading"><div><p className="eyebrow">YOUR SHARED SPACE</p>
      <h1>Welcome, {user.displayName || user.email || 'housemate'}.</h1><p className="muted">A little less admin. A little more feeling at home.</p></div>
      {tab === 'household' && !addingExpense && <button className="secondary" onClick={() => refresh()} disabled={loading}>{loading ? 'Refreshing…' : 'Refresh households'}</button>}
    </div>
    <div role="tabpanel" id="workspace-panel-settings" aria-labelledby="workspace-tab-settings" hidden={tab !== 'settings'}
      className="settings-panel">
      <AccountSettings />
      <section className="card" aria-labelledby="appearance-title">
        <h2 id="appearance-title">Appearance</h2>
        <label className="appearance-toggle">
          <input type="checkbox" role="switch" checked={darkMode}
            onChange={event => onDarkModeChange(event.target.checked)} />
          Dark mode
        </label>
      </section>
      <GmailConnection connection={gmail} />
    </div>
    {/* Both panels stay mounted so switching tabs keeps drafts and loaded data. */}
    <div role="tabpanel" id="workspace-panel-household" aria-labelledby="workspace-tab-household" hidden={tab !== 'household'}>
    {error && <div className="error" role="alert">{error} <button className="text-button" onClick={() => refresh()} disabled={loading}>Try again</button></div>}
    {addingExpense && <AddExpenseScreen key={`add-expense-${selectedHousehold.id}`} household={selectedHousehold}
      onBack={closeAddExpense} onSaved={onExpenseSaved} onRequestsChanged={paymentRequests.refresh} />}
    {/* Hidden, not unmounted, while adding an expense so history and balances keep their state. */}
    <div className="workspace-grid" hidden={addingExpense}><aside className="card household-sidebar" aria-label="Your households">
      <p className="eyebrow">HOME BASE</p><h2>Your households</h2>
      {loading && households.length === 0 ? <p role="status">Loading your households…</p>
        : households.length === 0 ? <p className="muted">No households yet. Create your first shared space to get started.</p>
        : <><label htmlFor="household-selection">Current household</label>
          <select id="household-selection" value={selectedId} onChange={e => select(e.target.value)}>{households.map(home => <option key={home.id} value={home.id}>{home.name}</option>)}</select>
          <p className="field-help">You belong to {households.length} {households.length === 1 ? 'household' : 'households'}.</p></>}
      <div className="sidebar-note"><span aria-hidden="true">⌂</span><p>Shared life works better when everyone is on the same page.</p></div>
    </aside><div className="workspace-content">
      {selectedHousehold && <section className="household-banner" key={`members-${selectedHousehold.id}`} aria-labelledby="current-home-title">
        <div><p className="eyebrow">CURRENT HOUSEHOLD</p><h2 id="current-home-title">{selectedHousehold.name}</h2></div>
        <div className="household-banner-actions">
          <HousematesMenu household={selectedHousehold} user={user} />
          <button ref={addExpenseButton} type="button" className="primary" onClick={openAddExpense}>
            <span aria-hidden="true">+</span> Add expense
          </button>
        </div>
      </section>}
      {selectedHousehold && <HouseholdBalance key={`balances-${selectedHousehold.id}`} household={selectedHousehold}
        refreshToken={expenseRefresh + paymentRefresh} />}
      {selectedHousehold && <ExpenseHistory key={`expense-history-${selectedHousehold.id}`} household={selectedHousehold} refreshToken={expenseRefresh}
        paymentRequests={paymentRequests.items} paymentRequestsLoading={paymentRequests.loading} onRequestCreated={paymentRequests.refresh} />}
      {selectedHousehold && <MonthlySpending key={`monthly-spending-${selectedHousehold.id}`} household={selectedHousehold} refreshToken={expenseRefresh} />}
      {selectedHousehold && <PaymentRequests key={`requests-${selectedHousehold.id}`} household={selectedHousehold}
        items={paymentRequests.items} loading={paymentRequests.loading} error={paymentRequests.error} onRefresh={paymentRequests.refresh}
        onPaymentChanged={refreshBalances} gmail={gmail} />}
      <div className="household-actions">
        {selectedHousehold && <InvitationShare key={`invitation-${selectedHousehold.id}`} household={selectedHousehold} />}
        <JoinHousehold />
        <CreateHousehold />
      </div>
    </div></div>
    </div>
  </div>;
}
