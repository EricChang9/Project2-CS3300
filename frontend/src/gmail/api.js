const callbackMessages = new Map([
  ['connected', ''],
  ['denied', 'Gmail authorization was canceled.'],
  ['invalid-state', 'Gmail authorization expired or could not be verified. Connect Gmail again.'],
  ['reauthorization-required', 'Gmail authorization needs to be renewed. Connect Gmail again.'],
  ['provider-unavailable', 'Google could not complete Gmail authorization. Try connecting again.'],
]);

export function consentOutcomeMessage() {
  const outcome = new URLSearchParams(window.location.search).get('gmail');
  return callbackMessages.get(outcome) || '';
}

export function removeConsentOutcome() {
  const url = new URL(window.location.href);
  if (!callbackMessages.has(url.searchParams.get('gmail'))) return;
  url.searchParams.delete('gmail');
  window.history.replaceState(window.history.state, '', url);
}

export function googleConsentUrl(value) {
  if (typeof value !== 'string') return null;
  try {
    const url = new URL(value);
    return url.origin === 'https://accounts.google.com' && url.pathname === '/o/oauth2/v2/auth'
      && !url.username && !url.password && !url.hash ? url : null;
  } catch {
    return null;
  }
}

export function navigateToConsent(url) {
  window.location.assign(url.href);
}
