import { test, expect } from '@playwright/test';

test('the browser reaches Spring Boot through the Vite proxy', async ({ page }) => {
  const healthResponse = page.waitForResponse(response => new URL(response.url()).pathname === '/api/health');
  await page.goto('/');
  await expect(page.getByRole('heading', { name: 'Roommate Expenses', exact: true })).toBeVisible();
  const response = await healthResponse;
  expect(response.ok()).toBe(true);
  expect(await response.json()).toMatchObject({ status: 'UP' });
  const header = page.getByRole('banner');
  await expect(header.getByRole('status')).toHaveCount(0);
  await expect(header.getByRole('alert')).toHaveCount(0);
});
