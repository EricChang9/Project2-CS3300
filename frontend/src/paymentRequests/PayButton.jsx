export default function PayButton({ attempt, onPay }) {
  const pending = attempt?.phase === 'pending';
  return <button type="button" className="primary pay-button" disabled={pending} onClick={onPay}>
    {pending ? 'Paying…' : attempt?.phase === 'retry' ? 'Retry payment' : 'Pay'}
  </button>;
}
