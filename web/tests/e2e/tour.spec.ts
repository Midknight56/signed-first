// The tour as docs/JUDGES.md step 1 says it (spec 3.1): on a phone three cards, Next, Next, then Set up (Skip on the
// first two); at 900 px and wider the three lines side by side with one Set up and no Next.
import { expect, test } from '@playwright/test';
import { open } from './helpers';

const lines = ['Price the extra.', 'Get it signed.', 'Works with no signal.'];

test('a phone shows one card at a time: Next, Next, then Set up', async ({ page }) => {
  test.skip((page.viewportSize()?.width ?? 0) >= 900, 'phone width only');
  await open(page);
  for (const [i, line] of lines.entries()) {
    await expect(page.getByText(line, { exact: true })).toBeVisible();
    for (const other of lines.filter((l) => l !== line)) await expect(page.getByText(other, { exact: true })).toHaveCount(0);
    if (i < 2) {
      await expect(page.getByRole('button', { name: 'Skip', exact: true })).toBeVisible();
      await expect(page.getByRole('button', { name: 'Set up', exact: true })).toHaveCount(0);
      await page.getByRole('button', { name: 'Next', exact: true }).click();
    }
  }
  await expect(page.getByRole('button', { name: 'Next', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Set up', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Use a ready workspace' })).toBeVisible();
});

test('a computer shows the three lines side by side with one Set up and no Next', async ({ page }) => {
  test.skip((page.viewportSize()?.width ?? 0) < 900, 'computer width only');
  await open(page);
  for (const line of lines) await expect(page.getByText(line, { exact: true })).toBeVisible();
  const tops = await Promise.all(lines.map(async (l) => (await page.getByText(l, { exact: true }).boundingBox())!.y));
  expect(Math.max(...tops) - Math.min(...tops), 'side by side, one row').toBeLessThan(40);
  await expect(page.getByRole('button', { name: 'Next', exact: true })).toHaveCount(0);
  await expect(page.getByRole('button', { name: 'Skip', exact: true })).toHaveCount(0);
  await page.getByRole('button', { name: 'Set up', exact: true }).click();
  await expect(page.getByRole('button', { name: 'Use a ready workspace' })).toBeVisible();
});
