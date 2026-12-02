import { useEffect, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider.jsx';
import { paymentRequestPath } from './api.js';

const retryMessage = 'We could not confirm the payment. Retry to check the same attempt.';

function paymentError(status) {
  switch (status) {
    case 400:
      return { phase: 'failed', message: 'We could not submit this payment. Refresh the request and try again.' };
    case 403:
      return { phase: 'blocked', message: 'You are not allowed to pay this request.' };
    case 404:
      return { phase: 'blocked', message: 'This payment request is no longer available.' };
    case 409:
      return { phase: 'failed', message: 'The request or balance has changed. Review the updated details.' };
    default:
      return { phase: 'retry', message: retryMessage };
  }
}

export default function useMockPayments(householdId, onPaymentChanged) {
  const { request } = useAuth();
  const [attempts, setAttempts] = useState(() => new Map());
  const pending = useRef(null);

  useEffect(() => () => pending.current?.abort(), [householdId]);

  function updateAttempt(requestId, attempt) {
    setAttempts(previous => new Map(previous).set(requestId, attempt));
  }

  async function submit(requestId) {
    const previous = attempts.get(requestId);
    if (pending.current || ['succeeded', 'blocked'].includes(previous?.phase)) return;

    const attempt = previous?.phase === 'retry' ? previous : { key: crypto.randomUUID() };
    const controller = new AbortController();
    pending.current = controller;
    updateAttempt(requestId, { phase: 'pending' });

    let receipt;
    try {
      receipt = await request(`${paymentRequestPath(householdId, requestId)}/pay`, {
        method: 'POST',
        headers: { 'Idempotency-Key': attempt.key },
        // The API's mock gateway requires an outcome; the app always pays successfully.
        body: JSON.stringify({ scenario: 'SUCCEEDED' }),
        signal: controller.signal,
      });
    } catch (failure) {
      if (controller.signal.aborted || failure.name === 'AbortError') return;
      const result = paymentError(failure.status);
      updateAttempt(requestId, result.phase === 'retry' ? { ...attempt, ...result } : result);
      if (failure.status === 409) onPaymentChanged();
      return;
    } finally {
      pending.current = null;
    }

    if (controller.signal.aborted) return;
    if (receipt?.status === 'SUCCEEDED') {
      updateAttempt(requestId, { phase: 'succeeded', message: 'Marked as paid. No money was transferred.' });
      onPaymentChanged();
    } else if (receipt?.status === 'FAILED') {
      updateAttempt(requestId, { phase: 'failed', message: 'Payment failed. The request is still outstanding.' });
    } else {
      updateAttempt(requestId, { ...attempt, phase: 'retry', message: retryMessage });
    }
  }

  return { attempts, submit };
}
