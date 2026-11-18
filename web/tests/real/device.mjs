// The web device proof (not part of the test runs). Real Chrome, its own profile, on the side display, muted.
// It downloads Chrome's built-in model through the app's model gate, turns the network off for the page, drafts an extra,
// and captures the card. The chip must read "On this device".
// Build and serve first: npm run build && npx vite preview --host 127.0.0.1 --port 4182 --strictPort
// Run from web/: node tests/real/device.mjs <profile dir> <picture folder>
import { chromium } from '@playwright/test';
import { spawn } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { holdIfGameUp } from './game-guard.mjs';

holdIfGameUp();

const [profile, outDir] = process.argv.slice(2);
if (!profile || !outDir) throw new Error('usage: device.mjs <profile dir> <picture folder>');
mkdirSync(outDir, { recursive: true });
const log = (...a) => console.log(new Date().toLocaleTimeString('en-US'), ...a);
const PORT = 4185; // lane B uses 4180 to 4189
const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  `--user-data-dir=${profile}`, `--remote-debugging-port=${PORT}`, '--window-position=-2048,0', '--window-size=480,1000',
  '--mute-audio', '--no-first-run', '--no-default-browser-check', 'about:blank',
], { stdio: 'ignore' });
let browser;
try {
  for (let i = 0; i < 40 && !browser; i++) {
    try { browser = await chromium.connectOverCDP(`http://127.0.0.1:${PORT}`); } catch { await new Promise((r) => setTimeout(r, 500)); }
  }
  const ctx = browser.contexts()[0];
  const page = ctx.pages()[0] ?? (await ctx.newPage());
  const errs = [];
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') errs.push(`${m.type()}: ${m.text().slice(0, 200)}`); });
  page.on('pageerror', (e) => errs.push(`pageerror: ${String(e).slice(0, 200)}`));
  const avail = () => page.evaluate(() => globalThis.LanguageModel?.availability() ?? 'missing');
  await page.goto('http://127.0.0.1:4182/');
  log('window x', await page.evaluate(() => window.screenX), 'model', await avail());
  if (await page.getByRole('button', { name: /^(Skip|Set up)$/ }).count()) {
    await page.getByRole('button', { name: /^(Skip|Set up)$/ }).first().click();
    await page.getByRole('button', { name: 'Use a ready workspace' }).click();
    await page.getByRole('button', { name: 'Continue' }).click();
  }
  await page.getByText('Whitfield basement').first().waitFor();
  // The ready workspace skips the first run model gate, so open it from the address.
  await page.evaluate(() => { location.hash = '#/gate'; });
  await page.waitForTimeout(2000);
  await page.screenshot({ path: path.join(outDir, '1-gate.png'), fullPage: true });
  const dl = page.getByRole('button', { name: 'Download the model' });
  if (await dl.count()) { await dl.first().click(); log('download started'); }
  for (let i = 0; i < 360; i++) {
    const a = await avail();
    if (a === 'available') break;
    if (i % 6 === 0) log('model', a, await page.locator('.progress > div').getAttribute('style').catch(() => ''));
    await page.waitForTimeout(10000);
  }
  log('model', await avail());
  await page.evaluate(() => { location.hash = '#/home'; });
  await page.getByText('Whitfield basement').first().waitFor();
  await ctx.setOffline(true);
  log('network off for the page, navigator.onLine =', await page.evaluate(() => navigator.onLine));
  await page.waitForTimeout(1000);
  await page.screenshot({ path: path.join(outDir, '2-home-offline.png'), fullPage: true });
  await page.getByRole('button', { name: 'New extra' }).first().click();
  await page.getByPlaceholder('What did the client ask for?').fill('add two pot lights in the hall, client supplies fixtures, adds one day');
  await page.getByRole('button', { name: 'Draft the extra' }).click();
  // Receipt: the raw model answers of this run, so a failure has its exact fixture. Local only (.receipts is in .gitignore).
  const saveAnswers = async (tag) => {
    const answers = await page.evaluate(() => globalThis.__modelAnswers ?? []).catch(() => []);
    const dir = path.join(path.dirname(fileURLToPath(import.meta.url)), '.receipts');
    mkdirSync(dir, { recursive: true });
    const file = path.join(dir, `device-${new Date().toISOString().replace(/[:.]/g, '-')}-${tag}.json`);
    writeFileSync(file, JSON.stringify({ ask: 'add two pot lights in the hall, client supplies fixtures, adds one day', answers }, null, 2));
    log('raw answers:', answers.length, file);
  };
  try {
    await page.getByTestId('total').filter({ hasText: /Total \+\$/ }).waitFor({ timeout: 180000 });
    await saveAnswers('pass');
  } catch (e) {
    await saveAnswers('fail');
    await page.screenshot({ path: path.join(outDir, 'fail.png'), fullPage: true });
    log('console:', JSON.stringify(errs.slice(-12)));
    throw e;
  }
  const chip = (await page.locator('.page .chip').first().innerText()).replace(/\s+/g, ' ').trim();
  log('chip:', chip, '| total:', await page.getByTestId('total').innerText());
  await page.screenshot({ path: path.join(outDir, '3-card-on-device.png') });
  await page.screenshot({ path: path.join(outDir, '3-card-on-device-full.png'), fullPage: true });
  log(chip.includes('On this device') ? 'PASS' : 'FAIL');
  await ctx.setOffline(false);
} finally {
  await browser?.close().catch(() => undefined);
  try { process.kill(chrome.pid); } catch { /* gone */ }
}
