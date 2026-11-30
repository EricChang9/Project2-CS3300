export default function ReminderControls({ gmail, attempt, onSend }) {
  if (!gmail || ['sent', 'blocked'].includes(attempt?.phase)) return null;
  if (gmail.loading) return <p className="field-help">Checking Gmail connection…</p>;

  const sending = attempt?.phase === 'sending';
  if (gmail.status !== 'CONNECTED' && !sending) {
    const connectionAction = gmail.status === 'REAUTHORIZATION_REQUIRED' ? 'Reconnect Gmail'
      : gmail.status === 'UNAVAILABLE' ? 'Check Gmail connection' : 'Connect Gmail';
    return <p className="field-help reminder-controls"><a href="#gmail-connection-title">
      {connectionAction} to send reminders.
    </a></p>;
  }

  const label = sending ? 'Sending reminder…'
    : ['checking', 'unconfirmed'].includes(attempt?.phase) ? 'Check reminder status'
      : ['retry', 'retryable'].includes(attempt?.phase) ? 'Retry reminder' : 'Send reminder';
  return <div className="reminder-controls">
    <button type="button" className="secondary" disabled={sending || Boolean(gmail.action)} onClick={onSend}>{label}</button>
  </div>;
}
