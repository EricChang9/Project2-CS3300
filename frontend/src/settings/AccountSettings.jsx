import { useAuth } from '../auth/AuthProvider.jsx';
import { clearWorkspaceTab } from './useWorkspaceTab.js';

export default function AccountSettings() {
  const { user, logout } = useAuth();
  const name = user.displayName || user.email?.split('@')[0] || 'Housemate';

  function signOut() {
    clearWorkspaceTab();
    logout();
  }

  return <section className="card account-settings" aria-labelledby="account-settings-title">
    <p className="eyebrow">YOUR ACCOUNT</p>
    <h2 id="account-settings-title">Account</h2>
    <div className="account-identity">
      <span className="avatar" aria-hidden="true">{name.charAt(0).toUpperCase()}</span>
      <dl className="account-fields">
        <div><dt>Name</dt><dd>{user.displayName || 'Not set'}</dd></div>
        <div><dt>Email</dt><dd>{user.email || 'Not available'}</dd></div>
      </dl>
    </div>
    <p className="field-help">You sign in with your email and password.</p>
    <button type="button" className="secondary" onClick={signOut}>Sign out</button>
  </section>;
}
