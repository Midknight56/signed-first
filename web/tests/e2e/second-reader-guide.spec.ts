import { expect, test } from '@playwright/test';
import { draft, readyWorkspace } from './helpers';

test('the guide second reader steps show a result on a fresh draft', async ({ page }) => {
  await readyWorkspace(page, 'device=unavailable');
  await draft(page, 'add two pot lights in the hall, client supplies fixtures, adds one day');

  const age = page.getByText('For adults using this for work. Are you 18 or older?');
  if (await age.isVisible().catch(() => false)) {
    await page.getByRole('button', { name: 'Yes', exact: true }).click();
  }
  const send = page.getByRole('button', { name: 'Send these words' });
  if (await send.isVisible().catch(() => false)) await send.click();

  const main = page.locator('main');
  const off = page.getByRole('button', { name: 'Second reader is off' });
  await expect(off).toBeVisible();
  await off.click();

  if (await age.isVisible().catch(() => false)) {
    await page.getByRole('button', { name: 'Yes', exact: true }).click();
  }
  await expect(send).toBeVisible();
  await send.click();

  const agreed = main.getByText('No missing work found', { exact: true });
  const asked = main.getByText(/^Also asked:/);
  await expect(agreed.or(asked).first()).toBeVisible({ timeout: 15_000 });
  if (await asked.count()) await expect(main.getByRole('button', { name: 'Add it' }).first()).toBeVisible();
});
