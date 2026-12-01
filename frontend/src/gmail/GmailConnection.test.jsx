import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';
import { navigateToConsent } from './api.js';

vi.mock('./api.js', async importOriginal => ({
  ...await importOriginal(),
  navigateToConsent: vi.fn(),
}));

const CONNECTION = '/api/gmail/connection';
const CONNECT = '/api/gmail/connect';
const GOOGLE_URL = 'https://accounts.google.com/o/oauth2/v2/auth?client_id=fake-client&state=fake-state';

function renderWithGmail(handler) {
  const api = mockApi(handler);
  render(<App authClient={fakeAuth(sdkUser())} />);
  return api;
}

async function card() {
  // Gmail lives on the Settings tab; selecting an already-selected tab is a no-op.
  fireEvent.click(await screen.findByRole('tab', { name: 'Settings' }));
  return within(await screen.findByRole('region', { name: 'Gmail connection' }));
}

afterEach(() => {
  window.history.replaceState(null, '', '/');
});

describe('Gmail connection', () => {
  it.each([
    ['DISCONNECTED', 'Gmail is disconnected.', ['Connect Gmail']],
    ['CONNECTED', 'Gmail is connected.', ['Disconnect Gmail']],
    ['REAUTHORIZATION_REQUIRED', 'Reconnect Gmail to send reminders.', ['Reconnect Gmail', 'Disconnect Gmail']],
  ])('shows %s from the authenticated connection API', async (status, message, actions) => {
    const api = renderWithGmail(path => path === CONNECTION ? response({ status }) : undefined);
    const view = await card();

    expect(await view.findByText(message)).toBeInTheDocument();
    for (const action of actions) expect(view.getByRole('button', { name: action })).toBeEnabled();
    expect(view.getAllByRole('button', { name: /^(Connect|Reconnect|Disconnect) Gmail$/ })).toHaveLength(actions.length);
    const [[, request]] = api.mock.calls.filter(([path]) => path === CONNECTION);
    expect(request.method || 'GET').toBe('GET');
    expect(request.credentials).toBe('omit');
    expect(request.headers.get('Authorization')).toBe('Bearer test-token');
  });

  it.each([
    ['denied', 'Gmail authorization was canceled.'],
    ['invalid-state', 'Gmail authorization expired or could not be verified. Connect Gmail again.'],
  ])('explains the %s callback result and clears it from the URL', async (outcome, message) => {
    window.history.replaceState(null, '', `/?gmail=${outcome}&tab=requests#details`);
    renderWithGmail(path => path === CONNECTION ? response({ status: 'DISCONNECTED' }) : undefined);
    const view = await card();

    expect(await view.findByText(message)).toBeInTheDocument();
    expect(await view.findByRole('button', { name: 'Connect Gmail' })).toBeEnabled();
    expect(window.location.search).toBe('?tab=requests');
    expect(window.location.hash).toBe('#details');
  });

  it('uses the current connection status even when the URL contains a connected callback result', async () => {
    window.history.replaceState(null, '', '/?gmail=connected');
    renderWithGmail(path => path === CONNECTION ? response({ status: 'DISCONNECTED' }) : undefined);
    const view = await card();

    expect(await view.findByText('Gmail is disconnected.')).toBeInTheDocument();
    expect(view.getByRole('button', { name: 'Connect Gmail' })).toBeEnabled();
    expect(view.queryByRole('button', { name: 'Disconnect Gmail' })).not.toBeInTheDocument();
    expect(window.location.search).toBe('');
  });

  it('includes browser credentials only on connect and navigates to the returned Google consent URL', async () => {
    const pending = Promise.withResolvers();
    const api = renderWithGmail(path => {
      if (path === CONNECTION) return response({ status: 'DISCONNECTED' });
      if (path === CONNECT) return pending.promise;
    });
    const view = await card();

    const button = await view.findByRole('button', { name: 'Connect Gmail' });
    fireEvent.click(button);
    expect(button).toBeDisabled();
    fireEvent.click(button);
    await waitFor(() => expect(api.mock.calls.filter(([path]) => path === CONNECT)).toHaveLength(1));
    pending.resolve(response({ authorizationUrl: GOOGLE_URL }));

    await waitFor(() => expect(navigateToConsent).toHaveBeenCalledTimes(1));
    expect(String(navigateToConsent.mock.calls[0][0])).toBe(GOOGLE_URL);
    const [[, request]] = api.mock.calls.filter(([path]) => path === CONNECT);
    expect(request.method).toBe('POST');
    expect(request.credentials).toBe('same-origin');
    expect(request.headers.get('Authorization')).toBe('Bearer test-token');
    for (const [, options] of api.mock.calls.filter(([path]) => path === '/api/me' || path === CONNECTION)) {
      expect(options.credentials).toBe('omit');
    }
    expect(api.mock.calls.filter(([path]) => path === CONNECT)).toHaveLength(1);
  });

  it('reloads Gmail status and restores Connect when browser Back restores the page', async () => {
    const api = renderWithGmail(path => {
      if (path === CONNECTION) return response({ status: 'DISCONNECTED' });
      if (path === CONNECT) return response({ authorizationUrl: GOOGLE_URL });
    });
    const view = await card();

    fireEvent.click(await view.findByRole('button', { name: 'Connect Gmail' }));
    await waitFor(() => expect(navigateToConsent).toHaveBeenCalledTimes(1));
    expect(view.getByRole('button', { name: 'Opening Google…' })).toBeDisabled();

    fireEvent(window, new PageTransitionEvent('pageshow', { persisted: false }));
    expect(view.getByRole('button', { name: 'Opening Google…' })).toBeDisabled();

    fireEvent(window, new PageTransitionEvent('pageshow', { persisted: true }));
    const restored = await view.findByRole('button', { name: 'Connect Gmail' });
    expect(restored).toBeEnabled();
    expect(api.mock.calls.filter(([path]) => path === CONNECTION)).toHaveLength(2);
    const [[, connect]] = api.mock.calls.filter(([path]) => path === CONNECT);
    expect(connect.signal.aborted).toBe(true);

    fireEvent.click(restored);
    await waitFor(() => expect(navigateToConsent).toHaveBeenCalledTimes(2));
  });

  it('does not navigate to a non-Google URL returned by connect', async () => {
    renderWithGmail(path => {
      if (path === CONNECTION) return response({ status: 'DISCONNECTED' });
      if (path === CONNECT) {
        return response({ authorizationUrl: 'https://accounts.google.com.example.test/o/oauth2/v2/auth' });
      }
    });
    const view = await card();

    fireEvent.click(await view.findByRole('button', { name: 'Connect Gmail' }));
    expect(await view.findByRole('alert')).toBeInTheDocument();
    expect(view.getByRole('button', { name: 'Connect Gmail' })).toBeEnabled();
    expect(navigateToConsent).not.toHaveBeenCalled();
  });

  it.each([
    ['CONFIRMED', 'Gmail disconnected.'],
    ['UNCONFIRMED', 'Gmail disconnected here. Google revocation could not be confirmed.'],
  ])('disconnects Gmail and displays %s revocation feedback', async (revocation, message) => {
    let status = 'CONNECTED';
    const api = renderWithGmail((path, options) => {
      if (path !== CONNECTION) return undefined;
      if (options.method === 'DELETE') {
        status = 'DISCONNECTED';
        return response({ status, revocation });
      }
      return response({ status });
    });
    const view = await card();

    fireEvent.click(await view.findByRole('button', { name: 'Disconnect Gmail' }));
    expect(await view.findByText(message)).toBeInTheDocument();
    expect(view.getByRole('button', { name: 'Connect Gmail' })).toBeEnabled();
    const [[, request]] = api.mock.calls.filter(([path, options]) => path === CONNECTION && options.method === 'DELETE');
    expect(request.credentials).toBe('omit');
    expect(request.headers.get('Authorization')).toBe('Bearer test-token');
  });

  it('offers to check again after a temporary connection-status failure', async () => {
    let available = false;
    renderWithGmail(path => path === CONNECTION
      ? available ? response({ status: 'CONNECTED' }) : response({}, 503)
      : undefined);
    const view = await card();

    const refresh = await view.findByRole('button', { name: 'Refresh Gmail connection' });
    expect(view.queryByRole('button', { name: 'Connect Gmail' })).not.toBeInTheDocument();
    available = true;
    fireEvent.click(refresh);
    expect(await view.findByText('Gmail is connected.')).toBeInTheDocument();
    expect(view.getByRole('button', { name: 'Disconnect Gmail' })).toBeEnabled();
  });
});
