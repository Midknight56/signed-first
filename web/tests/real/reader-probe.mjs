// Manual check against the real Firebase project (not part of the test runs): one cloud draft, then the second
// reader, with every model call timed and its raw answer saved to tests/real/.receipts (local only, in .gitignore).
// Build and serve first: npm run build && npx vite preview --host 127.0.0.1 --port 4182 --strictPort (needs .env.local at the repo root).
// Run from web/: node tests/real/reader-probe.mjs [base url]
import { chromium } from '@playwright/test';
import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';

holdIfGameUp('reader probe'); // a browser: not while a game is up, unless GAME_GUARD_ALLOW=1
const base = process.argv[2] ?? 'http://127.0.0.1:4182/';
const t0 = Date.now();
const log = (...a) => console.log(`${((Date.now() - t0) / 1000).toFixed(1)}s`, ...a);
const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
const calls = [];
const started = new Map();
const isModel = (u) => /firebasevertexai|generativelanguage|aiplatform/.test(u) && /:(generateContent|streamGenerateContent)/.test(u);
page.on('request', (r) => { if (isModel(r.url())) started.set(r, Date.now()); });
page.on('response', async (r) => {
  const req = r.request();
  if (!started.has(req)) return;
  const model = (req.url().match(/models\/([^:/?]+):/) ?? [])[1] ?? '?';
  const ms = Date.now() - started.get(req);
  const body = await r.text().catch(() => '');
  calls.push({ model, status: r.status(), ms, body: body.slice(0, 6000) });
  log(`model call ${model}: HTTP ${r.status()} after ${ms} ms`);
});
page.on('requestfailed', (req) => {
  if (!started.has(req)) return;
  const model = (req.url().match(/models\/([^:/?]+):/) ?? [])[1] ?? '?';
  calls.push({ model, status: 'failed', ms: Date.now() - started.get(req), error: req.failure()?.errorText ?? '' });
  log(`model call ${model}: FAILED after ${Date.now() - started.get(req)} ms, ${req.failure()?.errorText}`);
});

// READER_MODELS="a,b" swaps second_reader_model in this browser's copy of the Remote Config answer only (the live
// template is not touched), to time a candidate reader model.
if (process.env.READER_MODELS) {
  const models = process.env.READER_MODELS.split(',');
  await page.route(/firebaseremoteconfig\.googleapis\.com/, async (route) => {
    const res = await route.fetch();
    const body = await res.json().catch(() => null);
    if (body?.entries) body.entries.second_reader_model = JSON.stringify(models);
    log('remote config reader list set to', JSON.stringify(models), body?.entries ? '' : '(no entries in the answer)');
    await route.fulfill({ response: res, json: body ?? {} });
  });
}

let result = 'not reached';
try {
  await page.goto(base);
  await page.getByRole('button', { name: /^(Skip|Set up)$/ }).first().click();
  await page.getByRole('button', { name: 'Use a ready workspace' }).click();
  await page.getByRole('button', { name: 'Continue' }).click();
  await page.getByText('Whitfield basement').first().waitFor();
  await page.waitForTimeout(3000);
  await page.getByRole('button', { name: 'New extra' }).first().click();
  await page.getByPlaceholder('What did the client ask for?').fill('add two pot lights in the hall, client supplies fixtures, adds one day');
  await page.getByRole('button', { name: 'Draft the extra' }).click();
  const reader = page.getByText(/No missing work found|Also asked:|Some checks could not be verified|Second reader unavailable/).first();
  const end = Date.now() + 150000;
  const off = page.locator('button.chip', { hasText: 'Second reader is off' });
  let asked = false;
  // Say yes to each "Send these words" sheet (the draft, then the second reader); start the reader once the card shows.
  while (Date.now() < end) {
    const send = page.getByRole('button', { name: 'Send these words' });
    if (await send.isVisible().catch(() => false)) { log('send these words'); await send.click(); }
    if (!asked && await off.isVisible().catch(() => false)) { asked = true; log('start the second reader'); await off.click(); }
    if (await reader.isVisible().catch(() => false)) { result = (await reader.innerText()).trim(); break; }
    await page.waitForTimeout(500);
  }
  if (result === 'not reached') log('buttons:', (await page.locator('button').allInnerTexts()).join(' | '), '| order status:', await page.evaluate(() => document.querySelector('.stamp, [data-testid=status]')?.textContent ?? '?'));
  if (result === 'not reached') result = `no reader result after 150 s; chips: ${(await page.locator('.chip').allInnerTexts()).join(' | ')}`;
  log('total:', await page.getByTestId('total').innerText().catch(() => 'none'));
  log('second reader:', result);
} finally {
  const dir = path.join(path.dirname(fileURLToPath(import.meta.url)), '.receipts');
  mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `reader-${new Date().toISOString().replace(/[:.]/g, '-')}.json`);
  writeFileSync(file, JSON.stringify({ result, calls }, null, 2));
  log('receipt:', file);
  await browser.close();
}
