// Spec line 3803: each standing yes shows in Settings, Models with an off switch; turning it off takes the yes back.
import { expect, test } from '@playwright/test';
import { open } from './helpers';

test('Models shows each standing yes with an off switch, and off takes it back', async ({ page }) => {
  await open(page, 'device=available&seed=ready&consent=scope_draft,clause_cards');
  await page.goto('/?fake=1&device=available&seed=ready&consent=scope_draft,clause_cards#/models');
  await expect(page.getByText('Sent without asking', { exact: true })).toBeVisible();
  const draft = page.getByRole('switch', { name: 'Draft', exact: true });
  await expect(draft).toBeChecked();
  await expect(page.getByRole('switch', { name: 'Contract clause', exact: true })).toBeChecked();
  await draft.click();
  await expect(draft).toHaveCount(0);
  await expect(page.getByRole('switch', { name: 'Contract clause', exact: true })).toBeChecked();
});

test('Models shows no such list when there is no standing yes', async ({ page }) => {
  await page.goto('/?fake=1&device=available&seed=ready#/models');
  await expect(page.getByText('Use the cloud', { exact: true })).toBeVisible();
  await expect(page.getByText('Sent without asking', { exact: true })).toHaveCount(0);
});
