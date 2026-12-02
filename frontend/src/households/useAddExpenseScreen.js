import { useCallback, useEffect, useState } from 'react';

export const ADD_EXPENSE_HASH = '#add-expense';
const isOpen = () => window.location.hash === ADD_EXPENSE_HASH;

function urlWithHash(hash) {
  const url = new URL(window.location.href);
  url.hash = hash;
  return url;
}

/**
 * The Add expense screen lives at `#add-expense`, so reload and the Back button work.
 * Whether it is open is read from the URL on every render, so a workspace tab change (which
 * also rewrites the hash and re-renders the workspace) closes it without extra wiring.
 */
export default function useAddExpenseScreen() {
  const [, setVersion] = useState(0);

  useEffect(() => {
    const sync = () => setVersion(version => version + 1);
    window.addEventListener('hashchange', sync);
    window.addEventListener('popstate', sync);
    return () => {
      window.removeEventListener('hashchange', sync);
      window.removeEventListener('popstate', sync);
    };
  }, []);

  const open = useCallback(() => {
    if (isOpen()) return;
    window.history.pushState({ addExpense: true }, '', urlWithHash(ADD_EXPENSE_HASH));
    setVersion(version => version + 1);
  }, []);

  const close = useCallback(() => {
    if (!isOpen()) return;
    // Opened from the household page: step back so Forward/Back stay natural.
    if (window.history.state?.addExpense) { window.history.back(); return; }
    // Landed here directly (e.g. a reload or shared link): there is no page to go back to.
    window.history.replaceState(null, '', urlWithHash(''));
    setVersion(version => version + 1);
  }, []);

  return [isOpen(), open, close];
}
