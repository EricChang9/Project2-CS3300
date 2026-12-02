import { useCallback, useEffect, useRef, useState } from 'react';

export const TABS = ['household', 'settings'];
const SETTINGS_HASH = '#settings';

/** Settings opens from `#settings`, or when Google returns from Gmail consent with `?gmail=`. */
export function tabFromLocation(location = window.location) {
  return location.hash === SETTINGS_HASH || new URLSearchParams(location.search).has('gmail')
    ? 'settings' : 'household';
}

function urlForTab(tab) {
  const url = new URL(window.location.href);
  url.hash = tab === 'settings' ? SETTINGS_HASH : '';
  return url;
}

/** Keeps the selected workspace tab in the URL so reloads and the Back button work. */
export default function useWorkspaceTab() {
  const [tab, setTab] = useState(() => tabFromLocation());
  // Read before the Gmail hook strips `?gmail=` from the URL.
  const [initialTab] = useState(tab);

  useEffect(() => {
    // A Gmail consent return lands on `/?gmail=...`; record Settings so a reload stays there.
    if (initialTab === 'settings' && !window.location.hash) {
      window.history.replaceState(window.history.state, '', urlForTab('settings'));
    }
    const sync = () => setTab(tabFromLocation());
    window.addEventListener('hashchange', sync);
    window.addEventListener('popstate', sync);
    return () => {
      window.removeEventListener('hashchange', sync);
      window.removeEventListener('popstate', sync);
    };
  }, []);

  const current = useRef(tab);
  current.current = tab;

  const select = useCallback(next => {
    // Re-selecting the open tab leaves the URL alone.
    if (!TABS.includes(next) || next === current.current) return;
    setTab(next);
    const url = urlForTab(next);
    if (url.href !== window.location.href) window.history.pushState(window.history.state, '', url);
  }, []);

  return [tab, select];
}

/** Leaves Settings (or any workspace screen) without adding a history entry, e.g. when signing out. */
export function clearWorkspaceTab() {
  // Also leaves the Add expense screen, so the next sign-in starts on the household page.
  if (window.location.hash) {
    window.history.replaceState(window.history.state, '', urlForTab('household'));
    // replaceState fires no event; tell the app shell's tab state to resync.
    window.dispatchEvent(new PopStateEvent('popstate', { state: window.history.state }));
  }
}
