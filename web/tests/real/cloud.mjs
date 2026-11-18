// Manual check against the real Firebase project (not part of the test runs): one cloud draft, with App Check by the
// reCAPTCHA Enterprise site key (a release build has no debug token) and the anonymous sign in. Real Chrome with no
// window (tools/gates/chrome_side.mjs: headless, muted, never in front), its own profile, wiped first.
// It passes when the App Check exchange answers 200, a model call answers 200 carrying the sign in, and the card has a total.
// Local build: npm run build && npx vite preview --host 127.0.0.1 --port 4182 --strictPort (needs .env.local at the repo root).
// Run from web/: node tests/real/cloud.mjs [--url https://<site>--<channel>.web.app] [--profile <dir>] [--port N]
// The receipt (every Google call's host, path and status, the start of a refused call's body, which credentials each
// model call carried, the console, a picture) goes to tests/real/.receipts/ (git ignored).
import { chromium } from '@playwright/test';
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { startSideChrome } from '../../../tools/gates/chrome_side.mjs';
import { holdIfGameUp } from './game-guard.mjs';

holdIfGameUp();

const here = path.dirname(fileURLToPath(import.meta.url));
const flag = (n, d) => { const i = process.argv.indexOf(`--${n}`); return i > 0 ? process.argv[i + 1] : d; };
const BASE = String(flag('url', 'http://127.0.0.1:4182')).replace(/\/$/, '');
const RECEIPTS = path.join(here, '.receipts');
mkdirSync(RECEIPTS, { recursive: true });
const PROFILE = path.resolve(flag('profile', path.join(RECEIPTS, 'cloud-profile')));
const tag = `cloud-${new Date().toISOString().replace(/[:.]/g, '-')}`;
const log = (...a) => { const l = `${new Date().toLocaleTimeString('en-US')} ${a.join(' ')}`; console.log(l); receipt.steps.push(l); };
const receipt = { url: BASE, pass: false, steps: [], calls: [], modelHeaders: [], console: [], result: null, error: null };

const chrome = await startSideChrome({ profile: PROFILE, port: Number(flag('port', 4196)), method: 'headless', name: 'cloud proof' });
let browser; let page;
try {
  browser = await chromium.connectOverCDP(chrome.cdp);
  const ctx = browser.contexts()[0];
  page = ctx.pages()[0] ?? (await ctx.newPage());
  await page.setViewportSize({ width: 390, height: 844 });
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') receipt.console.push(`${m.type()}: ${m.text().slice(0, 300)}`); });
  page.on('pageerror', (e) => receipt.console.push(`pageerror: ${String(e).slice(0, 300)}`));
  page.on('request', (q) => {
    if (!/generateContent/.test(q.url())) return;
    // Header names only, never their values.
    const h = q.headers();
    receipt.modelHeaders.push(['authorization', 'x-firebase-appcheck', 'x-goog-api-key'].filter((n) => h[n]).join(' + ') || 'none');
  });
  page.on('response', (r) => {
    const u = new URL(r.url());
    if (!/googleapis\.com$|google\.com$|gstatic\.com$/.test(u.hostname)) return;
    const call = { host: u.hostname, path: u.pathname.slice(0, 120), status: r.status() };
    receipt.calls.push(call);
    if (r.status() >= 400) r.text().then((t) => { call.body = t.replace(/\s+/g, ' ').slice(0, 300); }).catch(() => {});
  });
  log('chrome', browser.version());
  // Wiped from a blank page before the app runs (an open app can write its sign in back), browser cache too.
  await page.goto('about:blank');
  const cdp = await ctx.newCDPSession(page);
  await cdp.send('Storage.clearDataForOrigin', { origin: new URL(BASE).origin, storageTypes: 'all' });
  await cdp.send('Network.clearBrowserCache');
  log('site data and cache wiped');
  await page.goto(`${BASE}/`, { waitUntil: 'domcontentloaded' });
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
  const t0 = Date.now();
  receipt.result = await Promise.race([
    page.getByTestId('total').filter({ hasText: /Total \+\$/ }).waitFor({ timeout: 60000 }).then(() => 'card has a total'),
    page.getByText(/could not|did not answer|try again/i).first().waitFor({ timeout: 60000 }).then(async () => `error shown: ${(await page.getByText(/could not|did not answer|try again/i).first().innerText()).slice(0, 120)}`),
  ]).catch((e) => `no result: ${String(e.message).split('\n')[0]}`);
  log('result', receipt.result, 'after', String(Math.round((Date.now() - t0) / 1000)), 's');
  receipt.chip = (await page.locator('.page .chip').first().innerText().catch(() => '')).replace(/\s+/g, ' ').trim();
  receipt.total = await page.getByTestId('total').innerText().catch(() => null);
  log('chip', JSON.stringify(receipt.chip), 'total', JSON.stringify(receipt.total));
  const appCheck = receipt.calls.filter((c) => /exchangeRecaptchaEnterpriseToken/.test(c.path));
  const model = receipt.calls.filter((c) => /generateContent/.test(c.path));
  log('app check calls', JSON.stringify(appCheck.map((c) => c.status)), 'model calls', JSON.stringify(model.map((c) => c.status)), 'carrying', JSON.stringify(receipt.modelHeaders));
  receipt.pass = receipt.result === 'card has a total' && appCheck.some((c) => c.status === 200) && model.some((c) => c.status === 200)
    && receipt.modelHeaders.length > 0 && receipt.modelHeaders.every((h) => h.includes('authorization'));
  log(receipt.pass ? 'PASS' : 'FAIL');
} catch (e) {
  receipt.error = String(e?.message ?? e).split('\n')[0];
  log('FAIL', receipt.error);
} finally {
  if (page) await page.screenshot({ path: path.join(RECEIPTS, `${tag}.png`), fullPage: true }).catch(() => {});
  await browser?.close().catch(() => {});
  receipt.chromeStopped = await chrome.stop();
  writeFileSync(path.join(RECEIPTS, `${tag}.json`), JSON.stringify(receipt, null, 2));
  log('receipt', path.join(RECEIPTS, `${tag}.json`));
}
process.exitCode = receipt.pass ? 0 : 1;
