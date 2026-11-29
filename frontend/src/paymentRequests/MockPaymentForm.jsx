import { useState } from 'react';

export default function MockPaymentForm({ attempt, onSubmit }) {
  const [scenario, setScenario] = useState('SUCCEEDED');
  const pending = attempt?.phase === 'pending';
  const retry = attempt?.phase === 'retry';
  const outcome = pending || retry ? attempt.scenario : scenario;

  return <form className="mock-payment-form" aria-busy={pending} onSubmit={event => {
    event.preventDefault();
    onSubmit(outcome);
  }}>
    <p className="field-help">This is a simulation. No money will be transferred.</p>
    <fieldset disabled={pending || retry}>
      <legend>Simulated outcome</legend>
      <label><input type="radio" name="payment-scenario" value="SUCCEEDED" checked={outcome === 'SUCCEEDED'}
        onChange={event => setScenario(event.target.value)} /> Success</label>
      <label><input type="radio" name="payment-scenario" value="FAILED" checked={outcome === 'FAILED'}
        onChange={event => setScenario(event.target.value)} /> Failure</label>
    </fieldset>
    <button type="submit" className="primary" disabled={pending}>
      {pending ? 'Simulating…' : retry ? 'Retry payment' : 'Simulate payment'}
    </button>
  </form>;
}
