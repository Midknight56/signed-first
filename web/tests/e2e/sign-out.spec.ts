import { test, expect } from '@playwright/test';
import { open, draft } from './helpers';

// SF-PARITY W4 (spec 3.19 Sign out): no signed record waits, but a cloud job waits for signal. Sign out asks
// "1 change has not synced. Sign out anyway?"; Stay keeps the account; Sign out signs out.
test('a waiting cloud job asks "Sign out anyway?"; Stay keeps the account, Sign out signs out', async ({ page, context }) => {
  // A linked account (test mode auth=google) whose ready workspace's signed order is already up.
  await open(page, 'device=unavailable&auth=google&seed=ready');
  await expect(page.getByText('Whitfield basement').first()).toBeVisible();
  await context.setOffline(true);
  await draft(page, 'move the outlet by the door');
  await page.getByRole('button', { name: 'Draft when signal is back' }).click();
  await page.getByRole('button', { name: 'Yes', exact: true }).click();
  await page.getByRole('button', { name: 'Send these words' }).click();
  await expect(page.getByText('Waiting for signal', { exact: true })).toBeVisible();
  await page.evaluate(() => { location.hash = '#/account'; });
  await expect(page.getByText('owner@example.com')).toBeVisible();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByText('1 change has not synced. Sign out anyway?')).toBeVisible();
  await page.getByRole('button', { name: 'Stay' }).click();
  await expect(page.getByText('1 change has not synced. Sign out anyway?')).toHaveCount(0);
  expect(await page.evaluate(() => sessionStorage.getItem('fake.signedOut'))).toBeNull();
  await page.getByRole('button', { name: 'Sign out' }).click();
  await expect(page.getByText('1 change has not synced. Sign out anyway?')).toBeVisible();
  // Signal back before the tap: Sign out reloads the page, and the dev server has no offline copy.
  await context.setOffline(false);
  await page.getByRole('dialog').getByRole('button', { name: 'Sign out' }).click();
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem('fake.signedOut')).catch(() => null)).toBe('1');
});
