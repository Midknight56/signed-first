// tap_keyboard_gate: on a phone the tab bar hides while a text field has focus (shell tokens.css). A tap on a button
// in the bottom strip blurs the field first, so the tab bar comes back under the finger and takes the tap: the button
// never gets it. The shell's web/src/ui/tapGuard.ts stops that; this gate proves it on every screen.
//
// Every route of `layout.routes.json` that shows a text field opens at 390 x 844 in headless Chromium. For each button
// that shows (the open sheet's, or the page's, never the tab bar's or top bar's), the field is focused, the page is
// scrolled so the button sits in the tab bar's strip, and a real mouse tap goes to its centre. A click listener on the
// window records where the click landed and stops it, so the app does nothing. The button must get the click.
// Found in Exhibit Relay on 24 Nov 2026: 29 of 30 taps went to the tab bar.
//
// Usage: node tools/gates/tap_keyboard_gate.mjs [--root <app>] [--routes <file>] [--only <route name>] [--verbose]
// Exit: 0 pass, 1 fail, 2 setup error, 3 not run (a game is up, or free memory under 8 GB).
// Headless only. Audio muted. Starts and stops its own preview server when the routes file names one.
import { existsSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { holdIfGameUp } from './_common.mjs';
import { waitForMemory, packagesDir, loadChromium, runStep, startServer, stopServer } from './_browser.mjs';

const argv = process.argv.slice(2);
const flags = {};
for (let i = 0; i < argv.length; i++) if (argv[i].startsWith('--')) { flags[argv[i].slice(2)] = argv[i + 1]; i++; }
const root = resolve(flags.root ?? process.cwd());
const routesFile = resolve(root, flags.routes ?? 'layout.routes.json');
const W = 390, H = 844;
const FIELD = 'textarea, input:not([type=checkbox]):not([type=radio]):not([type=range]):not([type=file]):not([type=hidden]):not([type=button]):not([type=submit])';

function setupError(msg) { console.log(`tap_keyboard_gate: SETUP ERROR: ${msg}`); process.exitCode = 2; }

/** Marks each button that shows in the open sheet, or else the page, and returns their names. */
function markButtons() {
  const dialogs = [...document.querySelectorAll('[role=dialog], [role=alertdialog]')];
  const scope = dialogs.at(-1) ?? document.body;
  const out = [];
  for (const el of scope.querySelectorAll('button, [role=button]')) {
    if (el.disabled || el.closest('[inert], [aria-hidden=true], .print-only, .tabbar, .topbar')) continue;
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || cs.visibility === 'hidden' || !el.getClientRects().length) continue;
    el.dataset.tapCheck = String(out.length);
    out.push((el.getAttribute('aria-label') || el.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40));
  }
  return out;
}

/** Puts button n in the tab bar's strip with the field focused; returns the tap point, or null if it cannot get there. */
function place({ n, field }) {
  const button = document.querySelector(`[data-tap-check="${n}"]`);
  const input = document.querySelectorAll(field)[0];
  if (!button || !input) return null;
  // Room above and below the page, so any button can be scrolled into the strip.
  if (!document.getElementById('tap-check-room')) {
    const room = document.createElement('div');
    room.id = 'tap-check-room';
    room.style.height = `${innerHeight}px`;
    document.body.append(room);
    const above = room.cloneNode();
    above.id = 'tap-check-above';
    document.body.prepend(above);
    document.documentElement.style.scrollBehavior = 'auto';
  }
  input.focus({ preventScroll: true });
  const strip = innerHeight - 40;
  button.scrollIntoView({ block: 'end' });
  window.scrollBy(0, button.getBoundingClientRect().top + button.getBoundingClientRect().height / 2 - strip);
  const r = button.getBoundingClientRect();
  const y = r.top + r.height / 2;
  if (y < innerHeight - 110 || y > innerHeight - 2) return { skip: Math.round(y) };
  input.focus({ preventScroll: true });
  // The point must hit the button before the tap (field focused, tab bar hidden); else the placement failed, which
  // is not a lost tap.
  const hit = document.elementFromPoint(r.left + r.width / 2, y);
  if (!hit || !(hit === button || button.contains(hit))) return { skip: Math.round(y), under: hit?.tagName ?? 'nothing' };
  window.__tap = null;
  return { x: r.left + r.width / 2, y };
}

async function main() {
  holdIfGameUp('tap_keyboard_gate'); // no browser while he games
  if (process.exitCode) return;
  if (!existsSync(routesFile)) return setupError(`no routes file at ${routesFile} (each app fills layout.routes.json)`);
  const cfg = JSON.parse(readFileSync(routesFile, 'utf8'));
  // Every app has the shell's setup screen and its text field; the routes file may leave it out.
  const all = cfg.routes ?? [];
  if (!all.some((r) => /#\/setup/.test(r.path ?? ''))) all.push({ name: 'Setup', path: '/?fake=1#/setup' });
  const routes = all.filter((r) => !flags.only || r.name === flags.only);
  if (routes.length === 0) return setupError('the routes file lists no routes');
  const notRun = await waitForMemory('tap_keyboard_gate', Number(flags['min-free-gb'] ?? cfg.minFreeGb ?? 8), Number(flags['wait-mem'] ?? 10));
  if (notRun) { console.log(notRun); process.exitCode = 3; return; }
  const { chromium, error } = loadChromium(packagesDir(root, cfg));
  if (error) return setupError(error);
  let baseUrl = (cfg.serve?.url ?? cfg.baseUrl ?? '').replace(/\/$/, '');
  if (!baseUrl) return setupError('the routes file needs "baseUrl" or "serve": {"command", "url"}');
  let server = null;
  const fails = [];
  let screens = 0, taps = 0, covered = 0;
  const skipped = [];
  try {
    if (cfg.serve?.command) server = await startServer(cfg.serve.command, baseUrl, resolve(root, cfg.serve.cwd ?? '.'), Number(cfg.notFoundMs ?? 15_000));
    if (server) baseUrl = server.url.replace(/\/$/, '');
    const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
    try {
      for (const route of routes) {
        const ctx = await browser.newContext({ viewport: { width: W, height: H }, deviceScaleFactor: 2 });
        const page = await ctx.newPage();
        try {
          await page.goto(baseUrl + route.path);
          await page.waitForSelector(route.waitFor ?? cfg.waitFor ?? 'main', { timeout: 15_000 });
          for (const step of route.steps ?? []) await runStep(page, step);
          await page.waitForTimeout(route.settleMs ?? cfg.settleMs ?? 300);
          const inSheet = (await page.$('[role=dialog], [role=alertdialog]')) ? '[role=dialog] ' : 'main ';
          const field = FIELD.split(', ').map((s) => inSheet + s).join(', ');
          const first = await page.$(field);
          if (!first || !(await first.isVisible())) continue;
          screens++;
          if (inSheet.startsWith('[role=dialog]')) {
            // An open sheet sits above the tab bar, so the tab bar cannot take its taps: proved with the field blurred
            // (the tab bar showing), at the middle of the bottom strip.
            const top = await page.evaluate(() => {
              document.activeElement?.blur?.();
              const hit = document.elementFromPoint(innerWidth / 2, innerHeight - 30);
              return hit?.closest('.tabbar') ? 'tabbar' : 'sheet';
            });
            if (top === 'tabbar') fails.push(`${route.name}: the tab bar shows over the open sheet, so its buttons can lose taps`);
            else covered++;
            continue;
          }
          // Every click is caught on the window before the app sees it.
          await page.evaluate(() => window.addEventListener('click', (e) => {
            window.__tap = e.target instanceof Element ? (e.target.closest('[data-tap-check]')?.dataset.tapCheck ?? e.target.tagName) : '?';
            e.preventDefault(); e.stopImmediatePropagation();
          }, true));
          const names = await page.evaluate(markButtons);
          for (let n = 0; n < names.length; n++) {
            const at = await page.evaluate(place, { n, field });
            if (!at) continue;
            if (at.skip !== undefined) { skipped.push(`${route.name}: "${names[n]}" ${at.under ? `under ${at.under}` : 'stayed'} at y ${at.skip}`); continue; }
            await page.waitForTimeout(50);
            await page.mouse.click(at.x, at.y);
            await page.waitForTimeout(50);
            taps++;
            const landed = await page.evaluate(() => window.__tap);
            if (landed !== String(n)) fails.push(`${route.name}: "${names[n]}" lost the tap (it went to ${landed ?? 'nothing'})`);
          }
        } catch (e) {
          fails.push(`${route.name}: could not open: ${String(e.message).split('\n')[0]}`);
        } finally {
          await ctx.close();
        }
      }
    } finally {
      await browser.close();
    }
  } finally {
    if (server) stopServer(server);
  }
  const notMoved = (covered ? `; ${covered} sheets cover the tab bar` : '') + (skipped.length ? `; ${skipped.length} buttons could not be moved into the strip` : '');
  if ('verbose' in flags || argv.includes('--verbose')) for (const line of skipped) console.log(`  not tapped: ${line}`);
  if (fails.length) {
    console.log(`tap_keyboard_gate: FAIL (${fails.length} of ${taps} taps${notMoved})`);
    for (const f of fails) console.log(`  ${f}`);
    process.exitCode = 1;
  } else if (screens === 0) {
    console.log(`tap_keyboard_gate: PASS (no route of ${routes.length} shows a text field; nothing to tap)`);
  } else console.log(`tap_keyboard_gate: PASS (${taps} taps on ${screens} screens with a text field, each button in the tab bar's strip${notMoved})`);
}

main().catch((e) => setupError(e.message));
