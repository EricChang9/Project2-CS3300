export default function ReminderControls({ gmail, attempt, onSend }) {
  if (!gmail || ['sent', 'blocked'].includes(attempt?.phase)) return null;
  if (gmail.loading) return <p className="field-help">Checking Gmail connection…</p>;

  const sending = attempt?.phase === 'sending';
  if (gmail.status !== 'CONNECTED' && !sending) {
    const connectionAction = gmail.status === 'REAUTHORIZATION_REQUIRED' ? 'Reconnect Gmail'
      : gmail.status === 'UNAVAILABLE' ? 'Check Gmail connection' : 'Connect Gmail';
    // Gmail is managed on the Settings tab, which opens from this hash.
    return <p className="field-help reminder-controls"><a href="#settings">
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
