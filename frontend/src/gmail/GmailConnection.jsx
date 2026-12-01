const statusText = {
  CONNECTED: 'Gmail is connected.',
  DISCONNECTED: 'Gmail is disconnected.',
  REAUTHORIZATION_REQUIRED: 'Reconnect Gmail to send reminders.',
  UNAVAILABLE: 'Gmail connection is unavailable.',
};

export default function GmailConnection({ connection }) {
  const { status, loading, action, error, notice, connect, disconnect, refresh } = connection;
  const reconnect = status === 'REAUTHORIZATION_REQUIRED';
  const busy = loading || Boolean(action);

  return <section className="card gmail-connection" aria-labelledby="gmail-connection-title" aria-busy={busy}>
    <h2 id="gmail-connection-title">Gmail connection</h2>
    <p className="muted" aria-live="polite">{loading ? 'Checking Gmail connection…' : statusText[status]}</p>
    {notice && <p className="notice" role="status">{notice}</p>}
    {error && <p className="error" role="alert">{error}</p>}
    <div className="inline-form">
      {(status === 'DISCONNECTED' || reconnect) && <button type="button" className="primary" onClick={connect} disabled={busy}>
        {action === 'connect' ? 'Opening Google…' : reconnect ? 'Reconnect Gmail' : 'Connect Gmail'}
      </button>}
      {(status === 'CONNECTED' || reconnect) && <button type="button" className="secondary" onClick={disconnect} disabled={busy}>
        {action === 'disconnect' ? 'Disconnecting…' : 'Disconnect Gmail'}
      </button>}
      {status === 'UNAVAILABLE' && <button type="button" className="secondary" onClick={refresh} disabled={busy}>
        Refresh Gmail connection
      </button>}
    </div>
  </section>;
}
