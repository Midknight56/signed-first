// V53 (spec 9.8, line 3311): a cold restart with no signal after setup. The shell, the fonts, the job and the journal
// load, and no font comes from anywhere but the app itself. Run after `npm --prefix web run build:test`, from the repo
// root: node tools/dev/offline_v53.mjs. Headless and muted, one browser, its own preview port (OFFLINE_PORT, default
// 4186), the server stopped by its own process. Exit 0 pass, 1 fail.
// The test world keeps its data in IndexedDB with store=idb, as the real app does.
import { resolve, dirname } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { createRequire } from 'node:module';
import { spawn } from 'node:child_process';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const req = createRequire(resolve(root, 'web', 'package.json'));
const pw = await import(pathToFileURL(req.resolve('playwright')).href);
const chromium = pw.chromium ?? pw.default.chromium;
const port = Number(process.env.OFFLINE_PORT ?? 4186);
const base = `http://127.0.0.1:${port}`;
const JOB = 'Whitfield basement'; // shared/fixtures/workspace.w1.json job.name

const server = spawn(process.execPath, [resolve(root, 'web/node_modules/vite/bin/vite.js'), 'preview', '--outDir', 'dist-test', '--host', '127.0.0.1', '--port', String(port), '--strictPort'], { cwd: resolve(root, 'web'), stdio: 'ignore' });
let up = false;
for (let i = 0; i < 60 && !up; i++) { try { up = (await fetch(base)).ok; } catch { await new Promise((r) => setTimeout(r, 500)); } }

const faults = [];
const fontsFrom = [];
const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
/** The saved journal entries ("kind:state"), read from the app's own IndexedDB key "journal" (web db.ts). */
const journalIn = (page) => page.evaluate(() => new Promise((done) => {
  const open = indexedDB.open('signed-first-test');
  open.onerror = () => done(['(no database)']);
  open.onsuccess = () => {
    try {
      const db = open.result;
      const get = db.transaction('kv', 'readonly').objectStore('kv').get('journal');
      get.onsuccess = () => done(Object.values(get.result ?? {}).map((e) => `${e.kind}:${e.state}`).sort());
      get.onerror = () => done(['(read failed)']);
    } catch (e) { done([`(error ${e.message})`]); }
  };
}));
try {
  if (!up) throw new Error(`no preview server on ${base} (build first: npm --prefix web run build:test)`);
  const ctx = await browser.newContext({ viewport: { width: 390, height: 844 } });
  // Every font or stylesheet request (a remote font comes through an outside stylesheet first).
  ctx.on('request', (r) => { if (['font', 'stylesheet'].includes(r.resourceType()) || /\.(ttf|woff2?|otf)(\?|$)/.test(r.url()) || /fonts\.(googleapis|gstatic)\.com/.test(r.url())) fontsFrom.push(r.url()); });
  // 1. Setup with signal: the ready workspace, saved to IndexedDB; the service worker takes control.
  const first = await ctx.newPage();
  first.on('pageerror', (e) => faults.push(`first load: ${e.message}`));
  await first.goto(`${base}/?fake=1&seed=ready&store=idb`);
  await first.getByText(JOB).first().waitFor({ timeout: 30_000 });
  const took = await first.evaluate(async () => {
    await Promise.race([navigator.serviceWorker.ready, new Promise((r) => setTimeout(r, 10_000))]);
    for (let i = 0; i < 40 && !navigator.serviceWorker.controller; i++) await new Promise((r) => setTimeout(r, 250));
    return !!navigator.serviceWorker.controller;
  });
  if (!took) faults.push('the service worker never took control');
  const before = await journalIn(first);
  if (!before.length) faults.push('setup saved no journal entry');
  await first.close();

  // 2. Cold restart with no signal: a new page, no seed, nothing from the network.
  await ctx.setOffline(true);
  const page = await ctx.newPage();
  page.on('pageerror', (e) => faults.push(`offline load: ${e.message}`));
  const resp = await page.goto(`${base}/?fake=1&store=idb`);
  if (!resp?.fromServiceWorker()) faults.push('the shell was not answered by the service worker');
  try { await page.getByText(JOB).first().waitFor({ timeout: 10_000 }); } catch { faults.push(`the job "${JOB}" did not load offline`); }
  const fonts = await page.evaluate(async () => { await document.fonts.ready; return [...document.fonts].filter((f) => f.status === 'loaded').map((f) => f.family.replace(/"/g, '')); });
  if (!fonts.includes('Barlow')) faults.push(`Barlow did not load offline (loaded: ${fonts.join(', ') || 'none'})`);
  const after = await journalIn(page);
  if (after.join() !== before.join()) faults.push(`the journal changed: before ${before.join()} after ${after.join()}`);
  console.log(`offline V53: shell from the service worker, job "${JOB}", fonts ${[...new Set(fonts)].join(', ')}, journal ${after.join(', ')}`);
  await ctx.close();
} catch (e) {
  faults.push(e.message);
} finally {
  await browser.close().catch(() => {});
  server.kill();
}
const remote = fontsFrom.filter((u) => !u.startsWith(base));
if (remote.length) faults.push(`fonts or font styles from outside the app: ${[...new Set(remote)].join(', ')}`);
if (faults.length) { console.log(`offline_v53: FAIL\n- ${faults.join('\n- ')}`); process.exit(1); }
console.log(`offline_v53: PASS (${fontsFrom.length} font and style requests, all from the app)`);
