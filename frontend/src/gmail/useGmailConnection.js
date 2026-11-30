import { useCallback, useEffect, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider.jsx';
import { consentOutcomeMessage, googleConsentUrl, navigateToConsent, removeConsentOutcome } from './api.js';

const connectionPath = '/api/gmail/connection';
const statuses = new Set(['CONNECTED', 'DISCONNECTED', 'REAUTHORIZATION_REQUIRED']);

export default function useGmailConnection() {
  const { request } = useAuth();
  const [status, setStatus] = useState(null);
  const [loading, setLoading] = useState(true);
  const [version, setVersion] = useState(0);
  const [action, setAction] = useState(null);
  const [error, setError] = useState('');
  const [notice, setNotice] = useState(consentOutcomeMessage);
  const pending = useRef(null);

  useEffect(removeConsentOutcome, []);

  useEffect(() => {
    const controller = new AbortController();
    async function lookup() {
      try {
        const connection = await request(connectionPath, { signal: controller.signal });
        if (!controller.signal.aborted) {
          setStatus(statuses.has(connection?.status) ? connection.status : 'UNAVAILABLE');
        }
      } catch (failure) {
        if (failure.name !== 'AbortError' && !controller.signal.aborted) setStatus('UNAVAILABLE');
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }
    lookup();
    return () => controller.abort();
  }, [request, version]);

  const refresh = useCallback(() => {
    setLoading(true);
    setStatus(null);
    setVersion(previous => previous + 1);
  }, []);

  useEffect(() => {
    function restoreConnection(event) {
      if (!event.persisted) return;
      // Returning with the browser's Back button can restore a page that was waiting to navigate.
      pending.current?.abort();
      pending.current = null;
      setAction(null);
      refresh();
    }
    window.addEventListener('pageshow', restoreConnection);
    return () => {
      window.removeEventListener('pageshow', restoreConnection);
      pending.current?.abort();
    };
  }, [refresh]);

  const requireReauthorization = useCallback(() => {
    setStatus(previous => previous === 'CONNECTED' ? 'REAUTHORIZATION_REQUIRED' : previous);
  }, []);

  async function run(kind) {
    if (pending.current || loading || !statuses.has(status)) return;
    const controller = new AbortController();
    pending.current = controller;
    setAction(kind);
    setError('');
    setNotice('');
    let navigating = false;
    try {
      if (kind === 'connect') {
        const result = await request('/api/gmail/connect', {
          method: 'POST', credentials: 'same-origin', signal: controller.signal,
        });
        if (controller.signal.aborted) return;
        const url = googleConsentUrl(result?.authorizationUrl);
        if (!url) throw new Error('Invalid Gmail consent URL');
        navigateToConsent(url);
        navigating = true;
        return;
      }

      const result = await request(connectionPath, { method: 'DELETE', signal: controller.signal });
      if (controller.signal.aborted) return;
      if (result?.status !== 'DISCONNECTED') throw new Error('Invalid Gmail disconnection response');
      setStatus('DISCONNECTED');
      setNotice(result.revocation === 'CONFIRMED' || result.revocation === 'NOT_ATTEMPTED'
        ? 'Gmail disconnected.'
        : 'Gmail disconnected here. Google revocation could not be confirmed.');
    } catch (failure) {
      if (failure.name === 'AbortError' || controller.signal.aborted) return;
      if (kind === 'connect') {
        setError('We could not start Gmail authorization. Try connecting again.');
      } else {
        setError('We could not confirm Gmail disconnection. Check the connection status before trying again.');
        refresh();
      }
    } finally {
      if (!navigating && pending.current === controller) {
        pending.current = null;
        if (!controller.signal.aborted) setAction(null);
      }
    }
  }

  return { status, loading, action, error, notice, refresh, requireReauthorization,
    connect: () => run('connect'), disconnect: () => run('disconnect') };
}
