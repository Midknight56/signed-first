// Signing and the PDF with no signal. The dev server runs no offline helper, so anything fetched at the press fails,
// as on a first visit before the helper is ready.
import { expect, test } from '@playwright/test';
import { draft, drawSignature, readyWorkspace } from './helpers';

test('no signal: the extra is signed and the PDF is made', async ({ page, context }) => {
  await readyWorkspace(page);
  await context.setOffline(true);
  await draft(page, 'add two pot lights in the hall, client supplies fixtures, adds one day');
  await page.getByRole('button', { name: 'Check the details' }).click();
  await page.getByRole('button', { name: 'These details are right' }).click();
  await page.getByRole('button', { name: 'Get it signed' }).click();
  await page.getByRole('checkbox', { name: 'The work has not started.' }).check();
  await drawSignature(page);
  await page.getByRole('button', { name: 'Sign', exact: true }).click();
  await expect(page.getByText(/^Signed by /).first()).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Share the PDF' }).click();
  expect((await download).suggestedFilename()).toMatch(/\.pdf$/);
  await context.setOffline(false);
});
