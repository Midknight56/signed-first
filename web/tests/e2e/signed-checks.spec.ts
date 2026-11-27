import { readFileSync } from 'node:fs';
import { test, expect } from '@playwright/test';
import { readyWorkspace } from './helpers';

// Spec 3.12: the signed extra shows the checks strip (second reader, contract). The contract chip opens the same sheet
// as on the draft, each card's result for the signed order (9.5 H15).
const c1 = JSON.parse(readFileSync(new URL('../../../shared/fixtures/clause.c1.json', import.meta.url), 'utf8')) as { text: string };

test('the signed extra shows the reader chip and the contract chip, and the chip opens the card sheet', async ({ page }) => {
  await readyWorkspace(page);
  await page.evaluate(() => { location.hash = '/settings'; });
  await page.getByRole('link', { name: 'Contract clause' }).or(page.getByRole('button', { name: 'Contract clause' })).first().click();
  await page.locator('textarea').first().fill(c1.text);
  await page.getByRole('button', { name: 'Read my clause' }).click();
  await page.getByRole('button', { name: 'Yes', exact: true }).click();
  await page.getByRole('button', { name: 'Send these words' }).click();
  await page.getByText('These cards match my clause').click();
  await page.evaluate(() => { location.hash = '/'; });
  await page.getByText('Whitfield basement').first().click();
  await page.getByText('Change order 1').first().click();
  await expect(page.getByRole('button', { name: 'Verify' })).toBeVisible();
  await expect(page.getByText('Second reader is off', { exact: true })).toBeVisible();
  await expect(page.getByText('No missing work found', { exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Requirements found: 5' }).click();
  await expect(page.getByRole('heading', { name: 'Requirements found: 5' })).toBeVisible();
  await expect(page.locator('.sheet .card, [role="dialog"] .card').first()).toBeVisible();
});
