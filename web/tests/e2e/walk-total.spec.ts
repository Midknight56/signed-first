import { test, expect } from '@playwright/test';
import { readyWorkspace, draft } from './helpers';
import { priceTotal } from './walk-locators.mjs';

// The judge walk waited 90 s for the price card on the live site and called it missing, though the card was there at
// about 9 s: it looked for "Total +$" with a space, and the card draws the two words with none.
test('the judge walk finds the price card Total as the card draws it', async ({ page }) => {
  await readyWorkspace(page);
  await draft(page, 'add two pot lights in the hall, client supplies fixtures, adds one day');
  await expect(page.getByTestId('total')).toHaveText(/\+\$372\.60/);
  await expect(priceTotal(page).first()).toBeVisible({ timeout: 2000 });
});
