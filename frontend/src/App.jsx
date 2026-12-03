import { useEffect, useLayoutEffect, useState } from 'react';
import { AuthProvider, useAuth } from './auth/AuthProvider.jsx';
import AccountForm from './auth/AccountForm.jsx';
import { HouseholdProvider } from './households/HouseholdProvider.jsx';
import HouseholdWorkspace from './households/HouseholdWorkspace.jsx';
import WorkspaceTabs from './settings/WorkspaceTabs.jsx';
import useWorkspaceTab from './settings/useWorkspaceTab.js';

const HEALTH_RETRY_DELAYS = [5_000, 10_000, 15_000, 60_000];
const THEME_STORAGE_KEY = 'fair-share-theme';

function readDarkMode() {
  try {
    return window.localStorage.getItem(THEME_STORAGE_KEY) === 'dark';
  } catch {
    return false;
  }
}

function BackendStatus({ userId }) {
  const [connectionFailed, setConnectionFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    let retryTimer;
    let retryIndex = 0;

    function retryAfterInteraction() {
      window.removeEventListener('click', retryAfterInteraction);
      window.removeEventListener('keydown', retryAfterInteraction);
      retryIndex = 0;
      checkHealth();
    }

    async function checkHealth() {
      let healthy;
      try {
        const response = await fetch('/api/health', { signal: controller.signal });
        healthy = response.ok && (await response.json()).status === 'UP';
      } catch {
        healthy = false;
      }
      if (controller.signal.aborted) return;
      setConnectionFailed(!healthy);
      if (healthy) return;

      if (retryIndex < HEALTH_RETRY_DELAYS.length) {
        retryTimer = setTimeout(checkHealth, HEALTH_RETRY_DELAYS[retryIndex]);
        retryIndex += 1;
      } else {
        const options = { signal: controller.signal };
        window.addEventListener('click', retryAfterInteraction, options);
        window.addEventListener('keydown', retryAfterInteraction, options);
      }
    }

    checkHealth();
    return () => {
      controller.abort();
      clearTimeout(retryTimer);
    };
  }, [userId]);
  if (!connectionFailed) return null;
  return <span className="connection" role="alert">
    <span className="status-dot" aria-hidden="true" />We’re having trouble connecting.
  </span>;
}

function AppContent() {
  const { phase, user, logout, message, retryVerification } = useAuth();
  const [tab, selectTab] = useWorkspaceTab();
  const [darkMode, setDarkMode] = useState(readDarkMode);

  useLayoutEffect(() => {
    const root = document.documentElement;
    root.dataset.theme = darkMode ? 'dark' : 'light';
    return () => { delete root.dataset.theme; };
  }, [darkMode]);

  function changeDarkMode(enabled) {
    setDarkMode(enabled);
    try {
      window.localStorage.setItem(THEME_STORAGE_KEY, enabled ? 'dark' : 'light');
    } catch {
      // The setting can still change for this page when browser storage is unavailable.
    }
  }

  return <div className="app-shell">
    <header className="site-header">
      <a className="brand" href="/" aria-label="Fair Share home"><span className="brand-mark" aria-hidden="true">f.</span>fair share<span className="brand-period">.</span></a>
      <div className="header-actions">{user && <WorkspaceTabs tab={tab} onSelect={selectTab} />}<BackendStatus userId={user?.uid} /></div>
    </header>
    <main>
      {phase === 'loading' ? <section className="card centered"><h1>Getting things ready.</h1><p role="status">Checking your account…</p></section>
      : phase === 'error' ? <section className="card centered"><h1>Let’s reconnect.</h1><p role="alert">{message}</p><button className="primary" onClick={retryVerification}>Try again</button><button className="text-button" onClick={logout}>Return to sign in</button></section>
      : user ? <HouseholdProvider key={user.uid}>
        <HouseholdWorkspace tab={tab} darkMode={darkMode} onDarkModeChange={changeDarkMode} />
      </HouseholdProvider>
      : <div className="auth-layout"><section className="welcome-copy">
          <p className="eyebrow">A LITTLE MORE HARMONY AT HOME</p><h1>Roommate Expenses</h1>
          <p className="hero-line">One home.<br />A fair share.</p>
          <p className="hero-description">Make room for the good stuff. Keep shared bills, housemates, and the everyday in one place.</p>
          <div className="home-art" aria-hidden="true"><div className="roof" /><div className="house"><span /><span /><span /><span /></div><div className="art-caption">Better, together.</div></div>
          <p className="small-print">Built for the people you share a home with.</p>
        </section><AccountForm /></div>}
    </main>
    <footer className="site-footer"><span>Fair Share · Group 17</span><span>A shared home. A simpler everyday.</span></footer>
  </div>;
}

export default function App({ authClient }) {
  return <AuthProvider client={authClient}><AppContent /></AuthProvider>;
}
