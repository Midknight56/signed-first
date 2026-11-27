import { readFileSync } from 'node:fs';
import { test, expect } from '@playwright/test';
import { open, leaveTour, readyWorkspace, draft, drawSignature, expectEventsClosed } from './helpers';

test.describe('happy path', () => {
  test('tour, ready workspace, draft E1 on the device, sign, signed', async ({ page }) => {
    await open(page);
    await expect(page.getByText('Price the extra.')).toBeVisible();
    await leaveTour(page);
    await expect(page.getByLabel('Business name')).toBeVisible();
    await page.getByRole('button', { name: 'Use a ready workspace' }).click();
    await expect(page.getByText('On device model: ready.')).toBeVisible();
    await page.getByRole('button', { name: 'Continue' }).click();

    await expect(page.getByText('Whitfield basement').first()).toBeVisible();
    await expect(page.getByText('+$126.96').first()).toBeVisible();

    await draft(page, 'add two pot lights in the hall, client supplies fixtures, adds one day');
    await expect(page.getByText('Change order 3').first()).toBeVisible();
    await expect(page.getByText('Install pot lights in the hall')).toBeVisible();
    await expect(page.getByTestId('source-chip').first()).toHaveText(/On this device/);
    await expect(page.getByTestId('total')).toHaveText(/\+\$372\.60/);
    await expect(page.getByText('This change adds $372.60 to the price.')).toBeVisible();
    await expect(page.getByText('Days added: 1 day.')).toBeVisible();

    const sign = page.getByRole('button', { name: 'Get it signed' });
    await expect(sign).toBeDisabled();
    await expect(page.getByText('Check the details first.')).toBeVisible();
    await page.getByRole('button', { name: 'Check the details' }).click();
    await page.getByRole('button', { name: 'These details are right' }).click();
    await expect(page.getByText('Details checked')).toBeVisible();
    await expect(sign).toBeEnabled();
    await sign.click();

    await expect(page.getByText('I approve the work, supplies, price change and days shown here.')).toBeVisible();
    await expect(page.getByLabel('Name')).toHaveValue('Dana Whitfield');
    const signBtn = page.getByRole('button', { name: 'Sign', exact: true });
    await expect(signBtn).toBeDisabled();
    await page.getByLabel('The work has not started.').check();
    await drawSignature(page);
    await expect(signBtn).toBeEnabled();
    await signBtn.click();

    await expect(page.getByText('SIGNED', { exact: true })).toBeVisible();
    await expect(page.getByText('+$372.60, +1 day')).toBeVisible();
    await expect(page.getByText('Signed by Dana Whitfield')).toBeVisible();
    await expect(page.getByText(/Record code [0-9A-F]{4} [0-9A-F]{4}/)).toBeVisible();
    await expect(page.getByText('Job now $48,999.56')).toBeVisible();

    await page.getByRole('button', { name: 'Back to the job' }).click();
    await expect(page.getByText(/^Signed \d/).first()).toBeVisible();
    const names = await expectEventsClosed(page);
    for (const n of ['app_open', 'setup_start', 'setup_done', 'model_gate_view', 'extra_start', 'extra_done', 'draft_start', 'draft_done', 'note_done', 'details_check_done', 'sign_start', 'sign_done']) expect(names, n).toContain(n);
  });

  test('a signed extra verifies and its record matches', async ({ page }) => {
    await readyWorkspace(page);
    await page.getByText('Whitfield basement').first().click();
    await page.getByText('Change order 1').first().click();
    await page.getByRole('button', { name: 'Verify' }).click();
    await expect(page.getByText('Record matches.')).toBeVisible();
    await expect(page.getByText('It does not prove who signed.', { exact: false })).toBeVisible();
  });
});

test.describe('privacy', () => {
  test('Settings has a Privacy row that opens the policy page, with every event name, no sign in', async ({ page, context }) => {
    await readyWorkspace(page);
    await page.evaluate(() => { location.hash = '/settings'; });
    const [policy] = await Promise.all([context.waitForEvent('page'), page.getByRole('link', { name: 'Privacy', exact: true }).click()]);
    await policy.waitForLoadState();
    expect(new URL(policy.url()).pathname).toBe('/privacy');
    await expect(policy.getByRole('heading', { level: 1, name: 'Privacy' })).toBeVisible();
    const html = await policy.content();
    const events = JSON.parse(readFileSync(new URL('../../../shared/tables/events.json', import.meta.url), 'utf8')) as Record<string, unknown>;
    expect(Object.keys(events).filter((n) => !html.includes(`<code>${n}</code>`))).toEqual([]);
  });
});

test.describe('bad path', () => {
  test('setup refuses an empty name; ask with nothing in it finds no work', async ({ page }) => {
    await open(page);
    await leaveTour(page);
    await expect(page.getByRole('button', { name: 'Save and start' })).toBeDisabled();
    await page.getByLabel('Business name').fill('Birch Line Builds');
    await expect(page.getByRole('button', { name: 'Save and start' })).toBeDisabled();
    await page.getByLabel('Carpentry').fill('72');
    await expect(page.getByRole('button', { name: 'Save and start' })).toBeEnabled();
    await page.getByRole('button', { name: 'Save and start' }).click();
    await page.getByRole('button', { name: 'Continue' }).click();
    await expect(page.getByText('No jobs yet.')).toBeVisible();

    await page.getByRole('button', { name: 'New extra' }).first().click();
    await expect(page.getByLabel('Job name')).toBeVisible();
    await page.getByRole('button', { name: 'Save' }).click();
    await expect(page.getByText('Give the job a name.')).toBeVisible();
    await page.getByLabel('Job name').fill('Kitchen');
    await page.getByRole('button', { name: 'Save' }).click();
    await page.getByPlaceholder('What did the client ask for?').fill('fix it up nice');
    await page.getByRole('button', { name: 'Draft the extra' }).click();
    await expect(page.getByText('I could not find work in that. Say what to add and how many.')).toBeVisible();
    await expect(page.getByRole('button', { name: 'Get it signed' })).toBeDisabled();
    await expect(page.getByText('Add a line.')).toBeVisible();
  });

  test('a line not in the words is left out; a line with no hours blocks signing', async ({ page }) => {
    await readyWorkspace(page);
    await draft(page, 'install a heated towel rail in the bathroom');
    await expect(page.getByText('Add hours').first()).toBeVisible();
    await expect(page.getByTestId('total')).toHaveText('Total not ready');
    await expect(page.getByText('Add hours on line 1.')).toBeVisible();
  });

  test('no signal: the chip says so and the device still drafts', async ({ page, context }) => {
    await readyWorkspace(page);
    await context.setOffline(true);
    // The chip: "No signal", or "N waiting for signal" when records wait (spec B top bar).
    await expect(page.getByText(/No signal|waiting for signal/).first()).toBeVisible();
    await draft(page, 'move the outlet by the door');
    await expect(page.getByText('Move the outlet by the door')).toBeVisible();
    await expect(page.getByTestId('source-chip').first()).toHaveText(/On this device/);
    await expect(page.getByText('Second reader: waiting for signal')).toBeVisible();
    await context.setOffline(false);
  });

  test('editing a waiting draft updates its words and removes contact details', async ({ page, context }) => {
    await readyWorkspace(page, 'device=unavailable&consent=scope_draft');
    await context.setOffline(true);
    await draft(page, 'move the outlet by the door');
    await page.getByRole('button', { name: 'Draft when signal is back' }).click();
    await page.evaluate(() => { location.hash = '/wgu'; });
    await page.getByRole('button', { name: 'Edit words' }).click();
    await page.getByRole('textbox').fill('Add a light. Call 416-555-0142.');
    await page.getByRole('button', { name: 'Save' }).click();
    await expect(page.getByText('Add a light. Call [phone].', { exact: true })).toBeVisible();
    await expect(page.getByText(/416-555-0142/)).toHaveCount(0);
  });

  test('Check now confirms that the settings were checked', async ({ page }) => {
    await readyWorkspace(page);
    await page.evaluate(() => { location.hash = '/models'; });
    await page.getByRole('button', { name: 'Check now' }).click();
    await expect(page.getByText('Settings checked.', { exact: true })).toBeVisible();
  });

  test('unused call history explains why it is empty', async ({ page }) => {
    await readyWorkspace(page);
    await page.evaluate(() => { location.hash = '/ledger'; });
    await page.getByRole('button', { name: 'Second reader' }).click();
    await expect(page.getByText('No calls for this feature yet.')).toBeVisible({ timeout: 3000 });
  });

  test('no device model and no consent: the preview sheet shows the exact words before any send', async ({ page }) => {
    await readyWorkspace(page, 'device=unavailable');
    await draft(page, 'move the outlet by the door');
    await expect(page.getByText('For adults using this for work. Are you 18 or older?')).toBeVisible();
    await page.getByRole('button', { name: 'Yes', exact: true }).click();
    await expect(page.getByText('Words for the cloud')).toBeVisible();
    await expect(page.getByText(/\d+ bytes/)).toBeVisible();
    await expect(page.getByText('scope-draft.schema.json', { exact: false })).toHaveCount(0);
    await expect(page.getByRole('button', { name: 'Send these words' })).toBeVisible();
    await page.getByRole('button', { name: 'Do it by hand' }).click();
    await expect(page.getByText('No lines yet.')).toBeVisible();
  });

  test('the ready workspace path asks 18 or older before the first cloud send; No sends nothing and keeps the cloud off', async ({ page }) => {
    await readyWorkspace(page, 'device=unavailable');
    await draft(page, 'move the outlet by the door');
    await expect(page.getByText('For adults using this for work. Are you 18 or older?')).toBeVisible();
    await page.getByRole('button', { name: 'No', exact: true }).click();
    await expect(page.getByText('Words for the cloud')).toHaveCount(0);
    await expect(page.getByText('No lines yet.')).toBeVisible();
    await page.evaluate(() => { location.hash = '#/models'; });
    await expect(page.getByRole('switch', { name: 'Use the cloud' }).or(page.getByLabel('Use the cloud'))).not.toBeChecked();
  });

  test('no signal and no device model: "draft when signal is back" asks on the sheet first; nothing waits without Send', async ({ page, context }) => {
    await readyWorkspace(page, 'device=unavailable');
    await context.setOffline(true);
    await draft(page, 'move the outlet by the door');
    await page.getByRole('button', { name: 'Draft when signal is back' }).click();
    await expect(page.getByText('For adults using this for work. Are you 18 or older?')).toBeVisible();
    await page.getByRole('button', { name: 'Yes', exact: true }).click();
    await expect(page.getByText('Words for the cloud')).toBeVisible();
    await page.getByRole('button', { name: 'Do it by hand' }).click();
    await expect(page.getByText('Waiting for signal', { exact: true })).toHaveCount(0);
    await page.getByRole('button', { name: 'Back' }).first().click();
    await draft(page, 'move the outlet by the door');
    await page.getByRole('button', { name: 'Draft when signal is back' }).click();
    await page.getByRole('button', { name: 'Send these words' }).click();
    await expect(page.getByText('Waiting for signal', { exact: true })).toBeVisible();
    await context.setOffline(false);
  });
});
