import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach, vi } from 'vitest';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  // The workspace tab lives in the URL; don't let one test's tab leak into the next.
  window.history.replaceState(null, '', '/');
});
