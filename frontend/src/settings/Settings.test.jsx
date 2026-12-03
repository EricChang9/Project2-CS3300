import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import App from '../App.jsx';
import { fakeAuth, mockApi, response, sdkUser } from '../test/auth.js';

function renderWorkspace(handler) {
  const api = mockApi(handler);
  render(<App authClient={fakeAuth(sdkUser())} />);
  return api;
}

const gmailConnected = path => path === '/api/gmail/connection' ? response({ status: 'CONNECTED' }) : undefined;

describe('workspace settings tab', () => {
  it('opens on the Household tab with account items only under Settings', async () => {
    renderWorkspace(gmailConnected);
    const household = await screen.findByRole('tab', { name: 'Household' });
    expect(household).toHaveAttribute('aria-selected', 'true');
    expect(await screen.findByText('No households yet. Create your first shared space to get started.')).toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Gmail connection' })).not.toBeInTheDocument();
    expect(screen.queryByRole('region', { name: 'Account' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Sign out' })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('tab', { name: 'Settings' }));

    expect(screen.getByRole('tab', { name: 'Settings' })).toHaveAttribute('aria-selected', 'true');
    expect(window.location.hash).toBe('#settings');
    const account = within(screen.getByRole('region', { name: 'Account' }));
    expect(account.getByText('Alice')).toBeInTheDocument();
    expect(account.getByText('alice@example.com')).toBeInTheDocument();
    expect(account.getByRole('button', { name: 'Sign out' })).toBeInTheDocument();
    expect(await within(screen.getByRole('region', { name: 'Gmail connection' }))
      .findByText('Gmail is connected.')).toBeInTheDocument();
    // The Household panel stays mounted (to keep drafts) but is hidden.
    expect(screen.getByText('No households yet. Create your first shared space to get started.')).not.toBeVisible();
    expect(screen.queryByRole('button', { name: 'Refresh households' })).not.toBeInTheDocument();
  });

  it('opens Settings directly from the URL and returns with the Back button', async () => {
    window.history.replaceState(null, '', '/');
    window.history.pushState(null, '', '/#settings');
    renderWorkspace();
    expect(await screen.findByRole('tab', { name: 'Settings' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByRole('region', { name: 'Account' })).toBeInTheDocument();

    await act(async () => {
      window.history.back();
      await new Promise(resolve => window.addEventListener('popstate', resolve, { once: true }));
    });

    expect(screen.getByRole('tab', { name: 'Household' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByRole('region', { name: 'Account' })).not.toBeInTheDocument();
  });

  it('defaults to light and restores the theme saved in this browser', async () => {
    const storageKey = 'fair-share-theme';
    window.localStorage.removeItem(storageKey);
    window.history.replaceState(null, '', '/#settings');
    mockApi();

    try {
      const { unmount } = render(<App authClient={fakeAuth(sdkUser())} />);
      const toggle = await screen.findByRole('switch', { name: 'Dark mode' });
      expect(toggle).not.toBeChecked();
      expect(document.documentElement).toHaveAttribute('data-theme', 'light');

      fireEvent.click(toggle);
      expect(toggle).toBeChecked();
      expect(document.documentElement).toHaveAttribute('data-theme', 'dark');
      expect(window.localStorage.getItem(storageKey)).toBe('dark');

      unmount();
      render(<App authClient={fakeAuth(sdkUser())} />);
      const restoredToggle = await screen.findByRole('switch', { name: 'Dark mode' });
      expect(restoredToggle).toBeChecked();
      expect(document.documentElement).toHaveAttribute('data-theme', 'dark');

      fireEvent.click(restoredToggle);
      expect(restoredToggle).not.toBeChecked();
      expect(document.documentElement).toHaveAttribute('data-theme', 'light');
      expect(window.localStorage.getItem(storageKey)).toBe('light');
    } finally {
      window.localStorage.removeItem(storageKey);
    }
  });

  it('lands on Settings after returning from Gmail consent', async () => {
    window.history.replaceState(null, '', '/?gmail=denied');
    renderWorkspace();
    expect(await screen.findByRole('tab', { name: 'Settings' })).toHaveAttribute('aria-selected', 'true');
    expect(within(screen.getByRole('region', { name: 'Gmail connection' }))
      .getByText('Gmail authorization was canceled.')).toBeInTheDocument();
    expect(window.location.search).toBe('');
    expect(window.location.hash).toBe('#settings');
  });

  it('supports arrow-key navigation between tabs', async () => {
    renderWorkspace();
    const household = await screen.findByRole('tab', { name: 'Household' });
    expect(household).toHaveAttribute('tabindex', '0');
    expect(screen.getByRole('tab', { name: 'Settings' })).toHaveAttribute('tabindex', '-1');

    fireEvent.keyDown(household, { key: 'ArrowRight' });
    const settings = screen.getByRole('tab', { name: 'Settings' });
    expect(settings).toHaveAttribute('aria-selected', 'true');
    expect(settings).toHaveFocus();

    fireEvent.keyDown(settings, { key: 'Home' });
    expect(screen.getByRole('tab', { name: 'Household' })).toHaveFocus();
    expect(screen.getByRole('tab', { name: 'Household' })).toHaveAttribute('aria-selected', 'true');
  });

  it('shows the tabs in the header only while signed in and resets them on sign-out', async () => {
    mockApi();
    const client = fakeAuth(sdkUser());
    render(<App authClient={client} />);
    const header = screen.getByRole('banner');
    fireEvent.click(await within(header).findByRole('tab', { name: 'Settings' }));
    fireEvent.click(within(screen.getByRole('region', { name: 'Account' })).getByRole('button', { name: 'Sign out' }));

    expect(await screen.findByRole('button', { name: 'Sign in', exact: true })).toBeInTheDocument();
    expect(screen.queryByRole('tablist')).not.toBeInTheDocument();

    await act(() => client.emit(sdkUser()));
    expect(await within(header).findByRole('tab', { name: 'Household' })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByRole('region', { name: 'Account' })).not.toBeInTheDocument();
  });

  it('keeps unsaved household drafts while visiting Settings', async () => {
    renderWorkspace();
    fireEvent.change(await screen.findByLabelText('Household name'), { target: { value: 'Maple House' } });

    fireEvent.click(screen.getByRole('tab', { name: 'Settings' }));
    fireEvent.click(screen.getByRole('tab', { name: 'Household' }));

    expect(screen.getByLabelText('Household name')).toHaveValue('Maple House');
    expect(window.location.hash).toBe('');
  });
});
