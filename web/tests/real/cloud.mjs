// Manual check against the real Firebase project (not part of the test runs): one cloud draft, with App Check by the
// reCAPTCHA Enterprise site key (a release build has no debug token) and the anonymous sign in.
// Build and serve first: npm run build && npx vite preview --host 127.0.0.1 --port 4182 --strictPort (needs .env.local at the repo root).
// Run from web/: node tests/real/cloud.mjs
import { chromium } from '@playwright/test';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';

holdIfGameUp('cloud'); // opens a browser: not while a game is up (exit 3)

const base = process.argv[2] ?? 'http://127.0.0.1:4182/';
const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
const errors = [];
const calls = [];
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text().slice(0, 200)); });
page.on('response', (r) => {
  const u = r.url();
  if (/firebaseappcheck|firebasevertexai|firebaseml|generativelanguage|aiplatform|identitytoolkit|securetoken|recaptcha.*\/(reload|clr)/.test(u)) {
    calls.push(`${r.status()} ${r.request().method()} ${u.replace(/\?.*$/, '').replace(/key=[^&]+/, 'key=…').slice(0, 110)}`);
    if (r.status() >= 400) void r.text().then((t) => calls.push(`  body: ${t.replace(/\s+/g, ' ').slice(0, 600)}`)).catch(() => undefined);
  }
});
await page.goto(base);
await page.getByRole('button', { name: /^(Skip|Set up)$/ }).first().click();
await page.getByRole('button', { name: 'Use a ready workspace' }).click();
await page.getByRole('button', { name: 'Continue' }).click();
await page.getByText('Whitfield basement').first().waitFor();
await page.waitForTimeout(3000);
await page.getByRole('button', { name: 'New extra' }).first().click();
await page.getByPlaceholder('What did the client ask for?').fill('add two pot lights in the hall, client supplies fixtures, adds one day');
await page.getByRole('button', { name: 'Draft the extra' }).click();
const send = page.getByRole('button', { name: 'Send these words' });
await send.waitFor({ timeout: 20000 });
await send.click();
const done = await Promise.race([
  page.getByTestId('total').filter({ hasText: /Total \+\$/ }).waitFor({ timeout: 60000 }).then(() => 'card has a total'),
  page.getByText(/could not|did not answer|try again/i).first().waitFor({ timeout: 60000 }).then(async () => `error shown: ${(await page.getByText(/could not|did not answer|try again/i).first().innerText()).slice(0, 120)}`),
]).catch((e) => `no result: ${String(e.message).split('\n')[0]}`);
const chip = await page.locator('.page .chip').first().innerText().catch(() => '');
console.log('result:', done);
console.log('source chip:', chip);
console.log('total:', await page.getByTestId('total').innerText().catch(() => 'none'));
console.log('calls:\n  ' + (calls.join('\n  ') || 'none'));
console.log('console errors:', errors.length ? errors : 'none');
await page.screenshot({ path: process.argv[3] ?? 'cloud-check.png', fullPage: true });
await browser.close();
