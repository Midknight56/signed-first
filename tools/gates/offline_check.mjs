// Offline reload check: serves the built app, loads it once with signal, then with no signal loads each path again.
// Each load must come from the service worker and draw the app with its own fonts; with no signal only a failed call
// to another origin (an SDK server) or one cut off by a page load is allowed. Headless, muted, one browser; it
// starts its own server on a free port and stops only that server. From Chalk Ticket's offline-check (spec 16.A15).
// Run after the build, from the repo root:
//   node tools/gates/offline_check.mjs --serve "npm --prefix web run preview -- --port {port} --strictPort" \
//     --paths "/,/#/settings" --ready "main h1" [--title "Highwater"] [--web web]
// Exit 0 pass, 1 fail, 2 setup error, 3 held (a game is up).
import { resolve } from 'node:path';
import { holdIfGameUp } from './_common.mjs';
import { loadChromium, startServer, stopServer } from './_browser.mjs';

const flags = {};
const argv = process.argv.slice(2);
for (let i = 0; i < argv.length; i++) if (argv[i].startsWith('--')) { flags[argv[i].slice(2)] = argv[i + 1]; i++; }
const root = resolve(flags.root ?? '.');
const setup = (m) => { console.log(`offline_check: SETUP ERROR: ${m}`); process.exit(2); };
if (!flags.serve) setup('--serve "<command with {port}>" is needed (the built app\'s preview command)');
const paths = (flags.paths ?? '/').split(',').map((p) => p.trim()).filter(Boolean);
const ready = flags.ready ?? 'main';
const title = flags.title ? new RegExp(flags.title, 'i') : null;
const fontsNeeded = Number(flags.fonts ?? 1);

holdIfGameUp('offline_check');
const { chromium, error } = loadChromium(resolve(root, flags.web ?? 'web'));
if (error) setup(error);

let server;
let browser;
let code = 0;
try {
  server = await startServer(flags.serve, flags.url ?? 'http://127.0.0.1:{port}', root);
  const base = server.url.replace(/\/$/, '');
  browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
  const ctx = await browser.newContext({ viewport: { width: 375, height: 667 } });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  // With no signal, a call to another origin (an SDK's servers, such as firebaseinstallations.googleapis.com) must
  // fail: not a fault. A same origin request cancelled by the next page load (net::ERR_ABORTED) is asked again by
  // that page, and that try counts. Every other failed request is a fault: before the signal goes, any at all.
  let offline = false;
  page.on('requestfailed', (r) => {
    const why = r.failure()?.errorText ?? '';
    if (offline && (new URL(r.url()).origin !== new URL(base).origin || why.includes('ERR_ABORTED'))) return;
    errors.push(`request failed: ${r.url()} ${why}`);
  });
  const fail = (m) => { throw new Error(m); };

  await page.goto(base + '/');
  await page.waitForSelector(ready, { timeout: 30_000 });
  if (title && !title.test(await page.title())) fail(`the page title "${await page.title()}" is not ${title}`);
  const took = await page.evaluate(async () => {
    if (!navigator.serviceWorker) return false;
    await Promise.race([navigator.serviceWorker.ready, new Promise((r) => setTimeout(r, 10_000))]);
    for (let i = 0; i < 40 && !navigator.serviceWorker.controller; i++) await new Promise((r) => setTimeout(r, 250));
    return !!navigator.serviceWorker.controller;
  });
  if (!took) fail('the service worker never took control (is sw.js built and registered?)');
  const saved = await page.evaluate(async () => {
    let n = 0;
    for (const k of await caches.keys()) n += (await (await caches.open(k)).keys()).length;
    return n;
  });

  offline = true;
  await ctx.setOffline(true);
  for (const path of paths) {
    let resp = await page.goto(base + path);
    if (resp === null) resp = await page.reload(); // a # change keeps the page: reload it
    if (!resp?.fromServiceWorker()) fail(`${path}: not answered by the service worker`);
    await page.waitForSelector(ready, { timeout: 10_000 });
    const fonts = await page.evaluate(async () => { await document.fonts.ready; return [...document.fonts].filter((f) => f.status === 'loaded').length; });
    if (fonts < fontsNeeded) fail(`${path}: ${fonts} fonts loaded offline, ${fontsNeeded} needed`);
    console.log(`offline ${path}: drawn, ${fonts} fonts`);
  }
  if (errors.length) fail(errors.join('; '));
  console.log(`offline_check: PASS (${saved} files saved, ${paths.length} loads with no signal)`);
} catch (e) {
  console.log(`offline_check: FAIL ${e.message}`);
  code = 1;
} finally {
  await browser?.close().catch(() => {});
  if (server) stopServer(server);
}
process.exit(code);
