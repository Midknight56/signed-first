import { test, expect } from '@playwright/test';
import { readyWorkspace, draft } from './helpers';

// His Pixel 6, 19 Nov 2026: E1's line showed "client supplies" for the fixtures and, under it, "Materials for this work
// $30.00". The $30 is the usual job's bundled materials (price book t-potlight, 15.00 a unit x 2), not the fixtures,
// and E1's total is $372.60 (spec 9.5). Spec 6.2 step 3 labels it "Other materials supplied by contractor" on screen
// and in the PDF, apart from the named materials, so nothing is charged twice unseen. The row shows only that amount.
test('the bundled amount reads as the contractor supplies, apart from the client supplied fixtures', async ({ page }) => {
  await readyWorkspace(page);
  await draft(page, 'add two pot lights in the hall, client supplies fixtures, adds one day');
  await expect(page.getByTestId('total')).toHaveText(/\+\$372\.60/);
  await expect(page.getByText('Pot light fixture, client supplies')).toBeVisible();
  await expect(page.getByText('Other materials supplied by contractor $30.00')).toBeVisible();
  await expect(page.getByText('Materials for this work')).toHaveCount(0);

  // The contractor supplies the fixtures after all: they get their own priced row; the bundled row stays $30.00.
  await page.getByText('Install pot lights in the hall').click();
  await page.getByLabel('Client supplies').uncheck();
  await page.getByLabel('How many').last().fill('2');
  await page.getByLabel('Price for one').fill('34');
  await page.getByRole('button', { name: 'Done', exact: true }).click();
  await expect(page.getByText('Pot light fixture x 2, $34.00')).toBeVisible();
  await expect(page.getByText('Other materials supplied by contractor $30.00')).toBeVisible();
  await expect(page.getByText('Other materials supplied by contractor $98.00')).toHaveCount(0);
  await expect(page.getByTestId('total')).toHaveText(/\+\$466\.44/);
});
