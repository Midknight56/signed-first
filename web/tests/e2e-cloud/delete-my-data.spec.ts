// Delete my data (spec 4.8) on the emulators with the real rules: records this browser never wrote (a price, a cloud
// job and an AI run from a phone of the same account) go too, only the marker stays, the sign in is deleted, and the
// app starts over. A sign in delete that fails says "Deletion paused", the retry waits for signal, and it finishes.
import { expect, test, type Page } from '@playwright/test';
import { leaveTour } from '../e2e/helpers';

const P = 'demo-signed-first';
const FS = `http://127.0.0.1:8082/v1/projects/${P}/databases/(default)/documents`;
const AUTH = `http://127.0.0.1:9102/identitytoolkit.googleapis.com/v1/projects/${P}`;
const owner = { Authorization: 'Bearer owner', 'Content-Type': 'application/json' };
const status = async (path: string) => (await fetch(`${FS}/${path}`, { headers: owner })).status;
const ids = async (path: string) => (((await (await fetch(`${FS}/${path}`, { headers: owner })).json()) as { documents?: { name: string }[] }).documents ?? []).map((d) => d.name.split('/').pop()!);
const users = async () => ((await (await fetch(`${AUTH}/accounts:query`, { method: 'POST', headers: owner, body: '{}' })).json()) as { userInfo?: { localId: string }[] }).userInfo ?? [];

test.beforeEach(async () => {
  await fetch(`http://127.0.0.1:9102/emulator/v1/projects/${P}/accounts`, { method: 'DELETE' });
  await fetch(`http://127.0.0.1:8082/emulator/v1/projects/${P}/databases/(default)/documents`, { method: 'DELETE' });
});

async function syncedWorkspaceWithPhoneRecords(page: Page): Promise<string> {
  await page.goto('/');
  await leaveTour(page);
  await page.getByRole('button', { name: 'Use a ready workspace' }).click();
  await page.getByRole('button', { name: 'Continue' }).click();
  await expect(page.getByText('Whitfield basement').first()).toBeVisible();
  await expect.poll(async () => (await users()).length, { timeout: 30_000 }).toBe(1);
  const uid = (await users())[0]!.localId;
  await expect.poll(async () => (await ids(`users/${uid}/jobs`)).length, { timeout: 30_000 }).toBeGreaterThan(0);
  for (const p of ['priceBook/phone-price', 'cloudJobs/phone-job', 'aiRuns/phone-run']) {
    const r = await fetch(`${FS}/users/${uid}/${p}`, { method: 'PATCH', headers: owner, body: JSON.stringify({ fields: { from: { stringValue: 'phone' } } }) });
    expect(r.status).toBe(200);
  }
  return uid;
}

async function askDelete(page: Page) {
  await page.evaluate(() => { location.hash = '#/delete'; });
  await page.getByRole('button', { name: 'Delete everything' }).click();
  await page.getByRole('button', { name: 'Delete everything' }).last().click();
}

test('every record goes, phone records too, only the marker stays, then the sign in, then this device', async ({ page }) => {
  const uid = await syncedWorkspaceWithPhoneRecords(page);
  await askDelete(page);
  await expect.poll(async () => (await users()).length, { timeout: 30_000 }).toBe(0);
  for (const c of ['jobs', 'priceBook', 'cloudJobs', 'aiRuns']) expect(await ids(`users/${uid}/${c}`), c).toEqual([]);
  expect(await ids(`users/${uid}/config`)).toEqual(['erase']);
  await expect(page.getByText('Whitfield basement')).toHaveCount(0, { timeout: 30_000 });
});

test('a sign in delete that fails is paused, the retry waits for signal, and then it finishes', async ({ page, context }) => {
  const uid = await syncedWorkspaceWithPhoneRecords(page);
  await page.route('**/accounts:delete*', (route) => route.abort());
  await askDelete(page);
  await expect(page.getByText('Deletion paused. Keep this app open to retry.')).toBeVisible({ timeout: 30_000 });
  expect((await users()).map((u) => u.localId)).toContain(uid);
  await context.setOffline(true);
  await expect(page.getByRole('button', { name: 'Retry deletion' })).toBeDisabled();
  await context.setOffline(false);
  await page.unroute('**/accounts:delete*');
  await page.getByRole('button', { name: 'Retry deletion' }).click();
  await page.getByRole('button', { name: 'Delete everything' }).last().click();
  await expect.poll(async () => (await users()).length, { timeout: 30_000 }).toBe(0);
  expect(await ids(`users/${uid}/config`)).toEqual(['erase']);
});
