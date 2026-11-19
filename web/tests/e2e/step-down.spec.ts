import { test, expect } from '@playwright/test';
import { readyWorkspace, draft } from './helpers';

// SF-PARITY W3 (spec 3.8, Error, quota): the first cloud model answers 429, so the router steps down the model list.
// While the next model drafts, the card says "Trying another cloud model."; then its lines arrive.
test('a 429 on the first cloud model shows "Trying another cloud model." and the next model drafts', async ({ page }) => {
  await readyWorkspace(page, 'device=unavailable&scopeQuota=1&slow=1500');
  await draft(page, 'move the outlet by the door');
  await page.getByRole('button', { name: 'Yes', exact: true }).click();
  await page.getByRole('button', { name: 'Send these words' }).click();
  await expect(page.getByText('Trying another cloud model.')).toBeVisible();
  await expect(page.getByText('Move the outlet by the door')).toBeVisible();
  await expect(page.getByTestId('source-chip').first()).toHaveText(/In the cloud/);
});
