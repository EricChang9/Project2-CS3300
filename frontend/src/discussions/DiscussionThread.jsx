import { useEffect, useId, useRef, useState } from 'react';
import { useAuth } from '../auth/AuthProvider.jsx';

const LIMIT = 20;
const MAX_TEXT = 2000;

function discussionPath(householdId, parentType, parentId) {
  const collection = parentType === 'expense' ? 'expenses' : 'payment-requests';
  return `/api/households/${encodeURIComponent(householdId)}/${collection}/${encodeURIComponent(parentId)}/messages`;
}

function messageFor(error, action) {
  if (error.status === 401) return 'Your session expired. Sign in again.';
  if (error.status === 403 || error.status === 404) return 'This discussion is not available to you.';
  if (error.status === 400) return 'Your message is not valid. Check the text and try again.';
  return action === 'send' ? 'Could not send your message. Please try again.'
    : 'Could not load this discussion. Please try again.';
}

function displayTime(value) {
  if (!value) return 'Time unavailable';
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? 'Time unavailable' : date.toLocaleString();
}

export default function DiscussionThread({ householdId, parentType, parentId }) {
  const { request } = useAuth();
  const labelId = useId();
  const path = discussionPath(householdId, parentType, parentId);
  const [items, setItems] = useState([]);
  const [cursor, setCursor] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [loadError, setLoadError] = useState('');
  const [sendError, setSendError] = useState('');
  const [draft, setDraft] = useState('');
  const [sending, setSending] = useState(false);
  const [reload, setReload] = useState(0);
  const controllerRef = useRef(null);
  const sendingRef = useRef(false);
  const olderRef = useRef(false);

  useEffect(() => {
    const controller = new AbortController();
    controllerRef.current = controller;
    sendingRef.current = false;
    olderRef.current = false;
    setItems([]);
    setCursor(null);
    setLoading(true);
    setLoadingOlder(false);
    setLoadError('');
    setSendError('');
    setDraft('');
    setSending(false);

    async function load() {
      try {
        const page = await request(`${path}?limit=${LIMIT}`, { signal: controller.signal });
        if (controller.signal.aborted) return;
        setItems(Array.isArray(page.items) ? page.items : []);
        setCursor(page.nextCursor || null);
      } catch (error) {
        if (!controller.signal.aborted) setLoadError(messageFor(error, 'load'));
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }

    load();
    return () => controller.abort();
  }, [path, reload, request]);

  async function loadOlder() {
    if (!cursor || olderRef.current || loading || loadError) return;
    const controller = controllerRef.current;
    olderRef.current = true;
    setLoadingOlder(true);
    setLoadError('');
    try {
      const query = new URLSearchParams({ limit: String(LIMIT), cursor });
      const page = await request(`${path}?${query}`, { signal: controller.signal });
      if (controller.signal.aborted) return;
      setItems(previous => {
        const existing = new Set(previous.map(item => item.id));
        const older = (Array.isArray(page.items) ? page.items : []).filter(item => !existing.has(item.id));
        return [...older, ...previous];
      });
      setCursor(page.nextCursor || null);
    } catch (error) {
      if (!controller.signal.aborted) setLoadError(messageFor(error, 'load'));
    } finally {
      if (!controller.signal.aborted) {
        olderRef.current = false;
        setLoadingOlder(false);
      }
    }
  }

  async function send(event) {
    event.preventDefault();
    if (sendingRef.current || loading) return;
    const text = draft.trim();
    if (!text || text.length > MAX_TEXT) {
      setSendError(`Enter a message between 1 and ${MAX_TEXT} characters.`);
      return;
    }
    const controller = controllerRef.current;
    sendingRef.current = true;
    setSending(true);
    setSendError('');
    try {
      const message = await request(path, { method: 'POST', signal: controller.signal, body: JSON.stringify({ text }) });
      if (controller.signal.aborted) return;
      setItems(previous => previous.some(item => item.id === message.id) ? previous : [...previous, message]);
      setDraft('');
    } catch (error) {
      if (!controller.signal.aborted) setSendError(messageFor(error, 'send'));
    } finally {
      if (!controller.signal.aborted) {
        sendingRef.current = false;
        setSending(false);
      }
    }
  }

  const text = draft.trim();
  const invalid = text.length === 0 || text.length > MAX_TEXT;

  return <section className="discussion-thread" aria-label="Discussion">
    <h4>Discussion</h4>
    {loading ? <p role="status">Loading discussion…</p> : <>
      {loadError && <div className="discussion-error"><p role="alert" className="error">{loadError}</p>
        <button type="button" className="secondary" onClick={() => setReload(value => value + 1)}>Try again</button></div>}
      {!loadError && cursor && <button type="button" className="secondary" disabled={loadingOlder} onClick={loadOlder}>
        {loadingOlder ? 'Loading older messages…' : 'Load older messages'}
      </button>}
      {items.length ? <ul className="discussion-messages">{items.map(item => <li key={item.id}>
        <div className="discussion-message-heading"><strong>{item.senderName || item.senderId || 'Housemate'}</strong>
          <time dateTime={item.createdAt || undefined}>{displayTime(item.createdAt)}</time></div>
        <p>{item.text}</p>
      </li>)}</ul> : !loadError && <p className="muted">No messages yet.</p>}
      <form onSubmit={send} className="discussion-compose">
        <label htmlFor={labelId}>New message</label>
        <textarea id={labelId} value={draft} onChange={event => { setDraft(event.target.value); setSendError(''); }}
          rows={3} disabled={sending} />
        {text.length > MAX_TEXT && <p role="alert" className="error">Message must be {MAX_TEXT} characters or fewer.</p>}
        {sendError && <p role="alert" className="error">{sendError}</p>}
        <button type="submit" disabled={sending || invalid || !!loadError}>
          {sending ? 'Sending…' : 'Send message'}
        </button>
      </form>
    </>}
  </section>;
}
