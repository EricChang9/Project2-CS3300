import { useEffect, useRef } from 'react';
import ExpenseEntryForm from './ExpenseEntryForm.jsx';

/** A screen of its own for recording an expense; the household page stays mounted behind it. */
export default function AddExpenseScreen({ household, onBack, onSaved, onRequestsChanged }) {
  const back = useRef(null);
  // Move focus into the new screen so keyboard and screen-reader users land on it.
  useEffect(() => { back.current?.focus(); }, []);

  return <div className="add-expense-screen">
    <button ref={back} type="button" className="back-link" onClick={onBack}>
      <span aria-hidden="true">←</span> Back to {household.name}
    </button>
    <ExpenseEntryForm household={household} onSaved={onSaved} onRequestsChanged={onRequestsChanged} />
  </div>;
}
