import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';

const maple = {
  id: 'maple', name: 'Maple House', members: [
    { uid: 'alice', username: 'Alice' }, { uid: 'bob', username: 'Bob' },
  ],
};
const dinner = {
  id: 'dinner-1', householdId: 'maple', description: 'Dinner', amountCents: 1000,
  currency: 'USD', payerId: 'alice', participantIds: ['alice', 'bob'],
  sharesCents: { alice: 500, bob: 500 }, expenseDate: '2026-11-25',
  category: 'GROCERIES', splitType: 'EQUAL',
};
const lunch = { ...dinner, id: 'lunch-1', description: 'Lunch' };
const payment = {
  id: 'request-1', householdId: 'maple', expenseId: 'dinner-1',
  creditorId: 'alice', debtorId: 'bob', expenseDescription: 'Dinner',
  amountCents: 500, currency: 'USD', dueDate: null, status: 'OUTSTANDING',
};
const expenseMessages = '/api/households/maple/expenses/dinner-1/messages';
const requestMessages = '/api/households/maple/payment-requests/request-1/messages';
const message = (id, text, senderName = 'Bob') => ({
  id, text, senderId: senderName === 'Bob' ? 'bob' : 'alice', senderName,
  createdAt: '2026-11-25T12:00:00Z',
});

function setup(handler = () => undefined, expenses = [dinner]) {
  return mockApi((path, options) => {
    if (path === '/api/households') return response([maple]);
    if (path === '/api/households/maple/expenses?limit=20') return response({ items: expenses, nextCursor: null });
    if (path === '/api/households/maple/expenses/dinner-1') return response(dinner);
    if (path === '/api/households/maple/expenses/lunch-1') return response(lunch);
    if (path === '/api/households/maple/payment-requests' && (!options?.method || options.method === 'GET')) {
      return response({ items: [payment] });
    }
    if (path === '/api/households/maple/payment-requests/request-1') return response(payment);
    return handler(path, options);
  });
}

async function expenseDiscussion(name = 'Dinner') {
  fireEvent.click(await screen.findByRole('button', { name: `View ${name}` }));
  const thread = await screen.findByRole('region', { name: 'Discussion' });
  await within(thread).findByRole('button', { name: 'Send message' });
  return thread;
}

async function requestDiscussion() {
  const requests = await screen.findByRole('region', { name: 'Payment requests' });
  fireEvent.click(await within(requests).findByRole('button', { name: 'View request request-1' }));
  return within(requests).findByRole('region', { name: 'Discussion' });
}

describe('discussion threads', () => {
  it('shows sender, sent time, and HTML-like text literally in expense details', async () => {
    const htmlText = '<img src=x onerror=alert(1)> & <b>hello</b>';
    setup(path => path === `${expenseMessages}?limit=20`
      ? response({ items: [message('m1', htmlText)], nextCursor: null }) : undefined);
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await expenseDiscussion();
    expect(await within(thread).findByText(htmlText)).toBeInTheDocument();
    expect(within(thread).getByText('Bob')).toBeInTheDocument();
    expect(within(thread).getByText('Bob').closest('li').querySelector('time')).toHaveAttribute('dateTime', '2026-11-25T12:00:00Z');
    expect(within(thread).getByText(htmlText).querySelector('img')).toBeNull();
    expect(within(thread).getByText(htmlText).querySelector('b')).toBeNull();
  });

  it('shows the discussion on payment request details and sends a new message', async () => {
    const fetchMock = setup((path, options) => {
      if (path === `${requestMessages}?limit=20`) return response({ items: [message('m1', 'Please pay soon')], nextCursor: null });
      if (path === requestMessages && options.method === 'POST') return response(message('m2', 'Thanks', 'Alice'), 201);
    });
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await requestDiscussion();
    expect(await within(thread).findByText('Please pay soon')).toBeInTheDocument();
    fireEvent.change(within(thread).getByLabelText('New message'), { target: { value: '  Thanks  ' } });
    fireEvent.click(within(thread).getByRole('button', { name: 'Send message' }));
    expect(await within(thread).findByText('Thanks')).toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([path, options]) => path === requestMessages
      && options.method === 'POST' && JSON.parse(options.body).text === 'Thanks')).toBe(true);
  });

  it('prepends older messages using the cursor', async () => {
    const fetchMock = setup(path => {
      if (path === `${expenseMessages}?limit=20`) return response({ items: [message('m3', 'Newest')], nextCursor: 'older-one' });
      if (path === `${expenseMessages}?limit=20&cursor=older-one`) {
        return response({ items: [message('m1', 'Oldest'), message('m2', 'Middle')], nextCursor: null });
      }
    });
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await expenseDiscussion();
    expect(await within(thread).findByText('Newest')).toBeInTheDocument();
    fireEvent.click(within(thread).getByRole('button', { name: 'Load older messages' }));
    expect(await within(thread).findByText('Oldest')).toBeInTheDocument();
    expect([...thread.querySelectorAll('.discussion-messages li p')].map(item => item.textContent))
      .toEqual(['Oldest', 'Middle', 'Newest']);
    expect(within(thread).queryByRole('button', { name: 'Load older messages' })).not.toBeInTheDocument();
    expect(fetchMock.mock.calls.some(([path]) => path.includes('cursor=older-one'))).toBe(true);
  });

  it('rejects blank and overly long messages without posting', async () => {
    const fetchMock = setup();
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await expenseDiscussion();
    const input = within(thread).getByLabelText('New message');
    const button = within(thread).getByRole('button', { name: 'Send message' });
    fireEvent.change(input, { target: { value: '   ' } });
    expect(button).toBeDisabled();
    fireEvent.change(input, { target: { value: 'x'.repeat(2001) } });
    expect(button).toBeDisabled();
    expect(within(thread).getByRole('alert')).toHaveTextContent('2000 characters or fewer');
    expect(fetchMock.mock.calls.some(([path, options]) => path === expenseMessages && options.method === 'POST')).toBe(false);
  });

  it('preserves the draft after a failed send and allows retry without duplicate submitting', async () => {
    let settle;
    let attempts = 0;
    const fetchMock = setup((path, options) => {
      if (path === expenseMessages && options.method === 'POST') {
        attempts += 1;
        if (attempts === 1) return new Promise(resolve => { settle = resolve; });
        return response(message('m1', 'Could you check this?', 'Alice'), 201);
      }
    });
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await expenseDiscussion();
    const input = within(thread).getByLabelText('New message');
    fireEvent.change(input, { target: { value: 'Could you check this?' } });
    fireEvent.click(within(thread).getByRole('button', { name: 'Send message' }));
    await waitFor(() => expect(within(thread).getByRole('button', { name: 'Sending…' })).toBeDisabled());
    await waitFor(() => expect(attempts).toBe(1));
    settle(response({}, 503));
    expect(await within(thread).findByRole('alert')).toHaveTextContent('Could not send your message');
    expect(input).toHaveValue('Could you check this?');
    fireEvent.click(within(thread).getByRole('button', { name: 'Send message' }));
    expect(await within(thread).findByText('Could you check this?')).toBeInTheDocument();
    expect(input).toHaveValue('');
    expect(fetchMock.mock.calls.filter(([path, options]) => path === expenseMessages && options.method === 'POST')).toHaveLength(2);
  });

  it('clears messages and unsent text when changing the expense', async () => {
    setup(path => {
      if (path === `${expenseMessages}?limit=20`) return response({ items: [message('m1', 'Dinner message')], nextCursor: null });
      if (path === '/api/households/maple/expenses/lunch-1/messages?limit=20') {
        return response({ items: [message('m2', 'Lunch message')], nextCursor: null });
      }
    }, [dinner, lunch]);
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await expenseDiscussion();
    expect(await within(thread).findByText('Dinner message')).toBeInTheDocument();
    fireEvent.change(within(thread).getByLabelText('New message'), { target: { value: 'Unsent text' } });
    fireEvent.click(screen.getByRole('button', { name: '← Back to expenses' }));
    const other = await expenseDiscussion('Lunch');
    expect(await within(other).findByText('Lunch message')).toBeInTheDocument();
    expect(within(other).queryByText('Dinner message')).not.toBeInTheDocument();
    expect(within(other).getByLabelText('New message')).toHaveValue('');
  });

  it('handles a failed load and retries', async () => {
    let failed = true;
    setup(path => {
      if (path === `${expenseMessages}?limit=20`) return failed ? response({}, 503) : response({ items: [message('m1', 'Recovered')], nextCursor: null });
    });
    render(<App authClient={fakeAuth(sdkUser())} />);
    const thread = await expenseDiscussion();
    expect(await within(thread).findByRole('alert')).toHaveTextContent('Could not load this discussion');
    failed = false;
    fireEvent.click(within(thread).getByRole('button', { name: 'Try again' }));
    expect(await within(thread).findByText('Recovered')).toBeInTheDocument();
  });
});
