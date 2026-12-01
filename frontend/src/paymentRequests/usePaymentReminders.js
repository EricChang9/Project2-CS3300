import { useEffect, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider.jsx';
import { paymentRequestPath } from './api.js';

const uncertainRequest = {
  phase: 'retry', message: 'We could not confirm the reminder. Retry to check the same attempt.',
};

function receiptState(receipt, requestId) {
  if (receipt?.requestId !== requestId) return uncertainRequest;
  if (receipt.pending === true && receipt.result == null) {
    return { phase: 'checking', message: 'The reminder is still being sent.' };
  }
  if (receipt.pending !== false) return uncertainRequest;

  const failurePhase = receipt.retryable === true ? 'retryable' : 'blocked';
  switch (receipt.result) {
    case 'SENT': return { phase: 'sent', message: 'Reminder sent.' };
    case 'SIMULATED': return { phase: 'sent', message: 'Reminder simulated.' };
    case 'AUTHORIZATION_REQUIRED':
      return { phase: failurePhase, message: 'Gmail authorization is required to send the reminder.' };
    case 'THROTTLED':
      return { phase: failurePhase, message: 'Gmail is limiting how fast reminders can be sent. Try again later.' };
    case 'UNAVAILABLE':
      return { phase: failurePhase, message: 'We could not send the reminder. Please try again.' };
    case 'REJECTED':
      return { phase: 'blocked', message: 'The reminder was rejected.' };
    case 'DELIVERY_UNCONFIRMED':
      return { phase: 'unconfirmed', message: 'Delivery could not be confirmed. The reminder may already have been sent.' };
    default: return uncertainRequest;
  }
}

function requestFailure(status) {
  switch (status) {
    case 400:
      return { phase: 'blocked', message: 'We could not submit the reminder. Refresh the request and try again.' };
    case 403:
      return { phase: 'blocked', message: 'You are not allowed to send a reminder for this request.' };
    case 404:
      return { phase: 'blocked', message: 'This payment request is no longer available.' };
    case 409:
      return { phase: 'blocked', message: 'This payment request is no longer outstanding.' };
    case 422:
      return { phase: 'blocked', message: 'Both housemates need a verified email address to send a reminder.' };
    default: return uncertainRequest;
  }
}

function readKey(storageId) {
  try {
    const key = window.sessionStorage.getItem(storageId);
    return /^[a-f0-9-]{36}$/.test(key) ? key : null;
  } catch {
    return null;
  }
}

function rememberKey(storageId, key) {
  try {
    if (key) window.sessionStorage.setItem(storageId, key);
    else window.sessionStorage.removeItem(storageId);
  } catch {
    // The current component can still reuse the key if browser storage is unavailable.
  }
}

export default function usePaymentReminders(householdId, { onAuthorizationRequired, onRequestChanged }) {
  const { user, request } = useAuth();
  const [attempts, setAttempts] = useState(() => new Map());
  const inFlight = useRef(new Map());

  useEffect(() => {
    const requests = inFlight.current;
    return () => {
      requests.forEach(controller => controller.abort());
      requests.clear();
    };
  }, [householdId, user.uid]);

  function storageId(requestId) {
    return `fair-share:reminder:${JSON.stringify([user.uid, householdId, requestId])}`;
  }

  function getAttempt(requestId) {
    if (attempts.has(requestId)) return attempts.get(requestId);
    const key = readKey(storageId(requestId));
    return key ? { key, phase: 'checking', message: 'Check the status of your previous reminder.' } : null;
  }

  function updateAttempt(requestId, next) {
    setAttempts(previous => new Map(previous).set(requestId, next));
  }

  function leaveDetail(requestId) {
    if (!['sent', 'blocked'].includes(attempts.get(requestId)?.phase)) return;
    setAttempts(previous => {
      const next = new Map(previous);
      next.delete(requestId);
      return next;
    });
  }

  async function submit(requestId) {
    const previous = getAttempt(requestId);
    if (inFlight.current.has(requestId) || ['sent', 'blocked'].includes(previous?.phase)) return;

    const key = previous?.key ?? crypto.randomUUID();
    const stored = storageId(requestId);
    const controller = new AbortController();
    inFlight.current.set(requestId, controller);
    rememberKey(stored, key);
    updateAttempt(requestId, { key, phase: 'sending' });

    function record(state) {
      const unresolved = ['retry', 'checking', 'unconfirmed'].includes(state.phase);
      rememberKey(stored, unresolved ? key : null);
      updateAttempt(requestId, unresolved ? { ...state, key } : state);
    }

    try {
      const receipt = await request(`${paymentRequestPath(householdId, requestId)}/reminders`, {
        method: 'POST', headers: { 'Idempotency-Key': key }, signal: controller.signal,
      });
      if (controller.signal.aborted) return;
      const state = receiptState(receipt, requestId);
      record(state);
      if (state !== uncertainRequest && receipt.result === 'AUTHORIZATION_REQUIRED') onAuthorizationRequired?.();
    } catch (failure) {
      if (controller.signal.aborted || failure.name === 'AbortError') return;
      record(requestFailure(failure.status));
      if (failure.status === 409) onRequestChanged?.();
    } finally {
      if (inFlight.current.get(requestId) === controller) inFlight.current.delete(requestId);
    }
  }

  return { getAttempt, leaveDetail, submit };
}
