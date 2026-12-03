import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import App from './App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from './test/auth.js';

describe('development health check', () => {
  it('keeps the header clear when the backend is healthy', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({ ok: true, json: async () => ({ status: 'UP' }) }));
    await act(async () => { render(<App />); });
    const header = within(screen.getByRole('banner'));
    expect(header.queryByRole('status')).not.toBeInTheDocument();
    expect(header.queryByRole('alert')).not.toBeInTheDocument();
    expect(fetch).toHaveBeenCalledWith('/api/health', expect.objectContaining({ signal: expect.any(AbortSignal) }));
  });

  it('explains when the backend cannot be reached', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')));
    render(<App />);
    expect(await within(screen.getByRole('banner')).findByRole('alert')).toHaveTextContent('We’re having trouble connecting.');
  });

  it.each([
    ['an HTTP error', { ok: false }],
    ['a DOWN health response', { ok: true, json: async () => ({ status: 'DOWN' }) }],
  ])('shows the warning for %s', async (_description, healthResponse) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(healthResponse));
    render(<App />);
    expect(await within(screen.getByRole('banner')).findByRole('alert')).toHaveTextContent('We’re having trouble connecting.');
  });

  it('clears the warning when a retry finds the backend healthy', async () => {
    vi.useFakeTimers();
    try {
      const fetchMock = vi.fn().mockResolvedValueOnce(response({}, 503)).mockResolvedValue(response({ status: 'UP' }));
      vi.stubGlobal('fetch', fetchMock);
      await act(async () => { render(<App />); });
      const header = within(screen.getByRole('banner'));
      expect(header.getByRole('alert')).toBeInTheDocument();

      await act(() => vi.advanceTimersByTimeAsync(5_000));
      expect(header.queryByRole('alert')).not.toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });

  it('stops after four timed retries and checks again after user interaction', async () => {
    vi.useFakeTimers();
    try {
      const fetchMock = vi.fn().mockResolvedValue(response({}, 503));
      vi.stubGlobal('fetch', fetchMock);
      await act(async () => { render(<App />); });
      expect(fetchMock).toHaveBeenCalledTimes(1);

      for (const [index, wait] of [5_000, 10_000, 15_000, 60_000].entries()) {
        await act(() => vi.advanceTimersByTimeAsync(wait - 1));
        expect(fetchMock).toHaveBeenCalledTimes(index + 1);
        await act(() => vi.advanceTimersByTimeAsync(1));
        expect(fetchMock).toHaveBeenCalledTimes(index + 2);
      }

      await act(() => vi.advanceTimersByTimeAsync(300_000));
      expect(fetchMock).toHaveBeenCalledTimes(5);

      fetchMock.mockResolvedValue(response({ status: 'UP' }));
      await act(async () => { fireEvent.click(screen.getByRole('heading', { name: 'Roommate Expenses' })); });
      expect(fetchMock).toHaveBeenCalledTimes(6);
      expect(within(screen.getByRole('banner')).queryByRole('alert')).not.toBeInTheDocument();
    } finally {
      vi.useRealTimers();
    }
  });

  it('checks the connection again as soon as sign-in succeeds', async () => {
    let backendHealthy = false;
    mockApi(path => path === '/api/health' && !backendHealthy ? response({}, 503) : undefined);
    const client = fakeAuth();
    render(<App authClient={client} />);
    const header = within(screen.getByRole('banner'));
    expect(await header.findByRole('alert')).toBeInTheDocument();

    backendHealthy = true;
    await act(() => client.emit(sdkUser()));
    expect(screen.getByRole('heading', { name: 'Welcome, Alice.' })).toBeInTheDocument();
    expect(header.queryByRole('alert')).not.toBeInTheDocument();
  });
});
