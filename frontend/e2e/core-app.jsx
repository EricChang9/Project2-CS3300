import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import App from '../src/App.jsx';
import '../src/styles.css';

if (!import.meta.env.DEV || import.meta.env.MODE !== 'e2e') {
  throw new Error('The browser test entry point requires Vite e2e mode.');
}

const accounts = new Map([
  ['alice@example.test', 'alice'],
  ['bob@example.test', 'bob'],
]);
const listeners = new Set();
let user = null;

function updateUser(nextUser) {
  user = nextUser;
  for (const listener of listeners) listener(user);
}

const authClient = {
  configured: true,
  subscribe(listener) {
    listeners.add(listener);
    queueMicrotask(() => { if (listeners.has(listener)) listener(user); });
    return () => listeners.delete(listener);
  },
  async signIn(email, password) {
    const account = accounts.get(email);
    if (!account || password !== 'local-test-password') throw new Error('Invalid browser test account');
    const response = await fetch(`/api/test-support/identity/${account}`, { cache: 'no-store' });
    if (!response.ok) throw new Error('Browser test identity is unavailable');
    const { uid, token } = await response.json();
    updateUser({ uid, getIdToken: async () => token });
  },
  async register() {
    throw new Error('Use one of the configured browser test accounts');
  },
  async signOut() {
    updateUser(null);
  },
};

createRoot(document.getElementById('root')).render(<StrictMode><App authClient={authClient} /></StrictMode>);
