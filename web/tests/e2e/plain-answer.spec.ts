// A phone model answered "1. **Circle**" and the screen showed the marks (Pixel, 25 Nov 2026). A drafted line shows the
// model's words as plain text on the order and on the price card.
import { expect, test } from '@playwright/test';

const ANSWER = JSON.stringify({ lines: [{ work: '**Move** the outlet by the *door*', source: 'move the outlet by the door', trade: 'electrical', qty: 1, unit: 'each', credit: false, materials: [{ name: '`Outlet` box', qty: 1, unit: 'each', clientSupplies: false }] }] });

test('a drafted line shows the model words without markdown marks', async ({ page }, info) => {
  await page.goto(`/?fake=1&seed=ready&device=available&answer=${encodeURIComponent(ANSWER)}#/home`);
  await page.getByRole('button', { name: 'New extra' }).first().click();
  await page.locator('textarea').first().fill('move the outlet by the door');
  await page.getByRole('button', { name: 'Draft the extra' }).first().click();
  const main = page.locator('main');
  await expect(main.getByText('Move the outlet by the door', { exact: true }).first()).toBeVisible();
  await expect(main).toContainText('Outlet box');
  expect(await main.textContent()).not.toMatch(/\*\*|\*|`/);
  await page.screenshot({ path: `test-results/plain-answer/${info.project.name}.png`, fullPage: true });
});
