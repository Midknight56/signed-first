// Spec 3.4 and 3.13 Error: the local cache could not be read. Home says "Your jobs could not load." with "Try again",
// Price book says "Your price book could not load.", and neither one is sent to the Tour as if this were a first run.
import { expect, test } from '@playwright/test';
import { open } from './helpers';

test('a cache that cannot be read shows the error on Home and Price book, and Try again loads', async ({ page }) => {
  await open(page, 'device=available&seed=ready&fail=load');
  await expect(page.getByText('Your jobs could not load.', { exact: true })).toBeVisible();
  await expect(page.getByText('Price the extra.', { exact: true })).toHaveCount(0);
  await page.goto('/?fake=1&device=available&seed=ready&fail=load#/book');
  await expect(page.getByText('Your price book could not load.', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: 'Try again', exact: true }).click();
  await expect(page.getByText('Your price book could not load.', { exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Add', exact: true })).toBeVisible();
});
