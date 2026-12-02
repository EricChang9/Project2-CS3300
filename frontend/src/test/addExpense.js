import { fireEvent, screen, waitFor } from '@testing-library/react';
import { expect } from 'vitest';

/** Opens the Add expense screen from the household page and waits for the form. */
export async function openAddExpense() {
  fireEvent.click(await screen.findByRole('button', { name: 'Add expense' }));
  await screen.findByRole('heading', { name: 'Add an expense' });
}

/** Leaves the Add expense screen and waits for the household page to be visible again. */
export async function backToHousehold() {
  fireEvent.click(screen.getByRole('button', { name: /^Back to / }));
  await waitFor(() => expect(screen.queryByRole('heading', { name: 'Add an expense' })).not.toBeInTheDocument());
}
