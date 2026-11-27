// An old Setup link never runs Setup again (20 Nov: the Highwater preview did, and made a
// second list). Link Google that the person closes says so instead of showing nothing.
import { expect, test } from '@playwright/test';
import { leaveTour, open, readyWorkspace } from './helpers';

// Back is not a path here: every first run step replaces its history entry, so Back leaves the page. A link is.
test('a Setup or Tour link after the ready workspace goes home and keeps one job', async ({ page }) => {
  await readyWorkspace(page);
  for (const link of ['#/setup', '#/tour']) {
    await page.evaluate((h) => { location.hash = h; }, link);
    await expect(page).toHaveURL(/#\/home$/);
    await expect(page.getByRole('button', { name: 'Use a ready workspace' })).toHaveCount(0);
    await expect(page.getByRole('button', { name: /^(Skip|Set up)$/ })).toHaveCount(0);
    await expect(page.getByText('Whitfield basement').first()).toBeVisible();
  }
});

test('a closed Google window says the sign in did not finish', async ({ page }) => {
  await readyWorkspace(page);
  await page.evaluate(() => { location.hash = '#/account'; });
  await page.getByRole('button', { name: 'Link Google' }).click();
  await expect(page.getByText('Google sign in did not finish. Try again.')).toBeVisible();
});

// 20 Nov, his Chrome: a pop-up blocker shut the Google window about 2 s after the click (kit reason blocked).
test('a Google window the browser blocked says to allow popups', async ({ page }) => {
  await readyWorkspace(page, 'device=available&link=blocked');
  await page.evaluate(() => { location.hash = '#/account'; });
  await page.getByRole('button', { name: 'Link Google' }).click();
  await expect(page.getByText('Your browser closed the Google window. Allow popups for this site, then try again.')).toBeVisible();
  await expect(page.getByText('Google sign in did not finish. Try again.')).toHaveCount(0);
});

test('the ready workspace can retry after the first guest sign in fails', async ({ page }) => {
  await open(page, 'device=available&auth=retry');
  await leaveTour(page);
  await page.getByRole('button', { name: 'Use a ready workspace' }).click();
  await expect(page.getByRole('button', { name: 'Try again' })).toBeVisible({ timeout: 3000 });
  await page.getByRole('button', { name: 'Try again' }).click();
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByText('Whitfield basement').first()).toBeVisible();
});
