// a11y_gate: opens every route of a web app (the same layout.routes.json the layout gate uses) in headless Chromium at
// a phone size and a desktop size, and checks:
//   - axe-core (pinned in the app's web folder) with the WCAG 2.0, 2.1 and 2.2 A and AA rules
//   - keyboard: every control on the page is reached by Tab, in page order (no positive tabindex), and each one shows
//     a visible focus ring; a thing that takes a click but cannot take focus is named
//   - an open sheet or dialog: focus is inside it, Tab stays inside it, Escape closes it (unless the route says it
//     cannot be cancelled) and focus goes back to the control that opened it
// Rules listed under "a11yReportOnly" are counted and printed but do not fail the gate. None by default: colour
// contrast fails unless the routes file names it there (lead, 18 Nov).
// Usage: node tools/gates/a11y_gate.mjs [--root <app>] [--routes <file>] [--only <route name>] [--json <file>]
//        [--min-free-gb 8] [--wait-mem <minutes, default 10>]
// Exit: 0 pass, 1 fail, 2 setup error, 3 not run (a game is up, or free memory under the floor).
// Route fields it reads beyond the layout gate's: "escape": false (the sheet has no cancel), "a11yIgnore": [rule ids,
// or "rule@target" for one node only], with the reason in "a11yWhy".
import { readFileSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join, resolve, dirname } from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import { holdIfGameUp } from './_common.mjs';
import { waitForMemory, packagesDir, loadChromium, runStep, startServer, stopServer, withDeadline } from './_browser.mjs';

export const SIZES = [
  { name: 'phone', width: 375, height: 667, mobile: true },
  { name: 'desktop', width: 1280, height: 800, mobile: false },
];
export const AXE_TAGS = ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22a', 'wcag22aa'];

/**
 * Turns the raw findings of one screen into fault rows: { rule, kind, target, note }. Pure, so a test can feed it a
 * fake screen. axe: one row per rule and node. Keyboard: one row per control or sheet.
 */
export function faultsOf(screen, ignore = []) {
  const rows = [];
  for (const v of screen.axe ?? []) {
    if (ignore.includes(v.id)) continue;
    for (const n of v.nodes) if (!ignore.includes(`${v.id}@${String(n.target)}`)) rows.push({ rule: v.id, kind: 'axe', target: n.target, note: n.summary ?? v.help });
  }
  const k = screen.keys ?? {};
  for (const c of k.unreached ?? []) rows.push({ rule: 'tab-unreached', kind: 'keyboard', target: c, note: 'not reached by Tab' });
  for (const c of k.noRing ?? []) rows.push({ rule: 'focus-ring', kind: 'keyboard', target: c, note: 'no visible focus ring' });
  for (const c of k.positiveTabindex ?? []) rows.push({ rule: 'tab-order', kind: 'keyboard', target: c, note: 'positive tabindex changes the Tab order' });
  for (const c of k.clickOnly ?? []) rows.push({ rule: 'click-only', kind: 'keyboard', target: c, note: 'looks clickable (pointer) but cannot take focus' });
  const d = screen.dialog;
  if (d) {
    if (!d.focusInside) rows.push({ rule: 'sheet-focus-in', kind: 'keyboard', target: d.name, note: `focus is on ${d.focusAt}, not in the open sheet` });
    if (d.escaped.length) rows.push({ rule: 'sheet-tab-trap', kind: 'keyboard', target: d.name, note: `Tab left the sheet to ${d.escaped.join(', ')}` });
    if (d.escape === 'stays') rows.push({ rule: 'sheet-escape', kind: 'keyboard', target: d.name, note: 'Escape does not close the sheet' });
    // Focus return is judged only when a press opened the sheet; a sheet opened by its address has no opener.
    if (d.escape === 'closed' && d.opener && d.returnedTo !== 'opener') rows.push({ rule: 'sheet-focus-return', kind: 'keyboard', target: d.name, note: `after Escape focus is on ${d.returnedTo}, not on ${d.opener ?? 'the opener'}` });
  }
  return rows;
}

/** Counts by rule: { rule: { screens, nodes } }. reportOnly rules are split out. */
/** The rules the routes file asks to report only. A missing key means none: every rule fails, contrast too. */
export function reportOnlyRules(cfg) {
  return Array.isArray(cfg.a11yReportOnly) ? cfg.a11yReportOnly : [];
}

export function summarize(results, reportOnly = []) {
  const fail = {};
  const report = {};
  for (const r of results) {
    const seen = new Set();
    for (const f of r.faults) {
      const into = reportOnly.includes(f.rule) ? report : fail;
      into[f.rule] ??= { screens: 0, nodes: 0 };
      into[f.rule].nodes++;
      if (!seen.has(f.rule)) { into[f.rule].screens++; seen.add(f.rule); }
    }
  }
  return { fail, report };
}

const argv = process.argv.slice(2);
const flags = {};
for (let i = 0; i < argv.length; i++) if (argv[i].startsWith('--')) { flags[argv[i].slice(2)] = argv[i + 1]; i++; }

function setupError(msg) { console.log(`a11y_gate: SETUP ERROR: ${msg}`); process.exitCode = 2; }

async function main() {
  const root = resolve(flags.root ?? process.cwd());
  const routesFile = resolve(root, flags.routes ?? 'layout.routes.json');
  holdIfGameUp('a11y_gate'); // no browser while he games
  if (!existsSync(routesFile)) return setupError(`no routes file at ${routesFile}`);
  const cfg = JSON.parse(readFileSync(routesFile, 'utf8'));
  const routes = (cfg.routes ?? []).filter((r) => !flags.only || r.name === flags.only);
  if (routes.length === 0) return setupError('the routes file lists no routes');
  const reportOnly = reportOnlyRules(cfg);

  const notRun = await waitForMemory('a11y_gate', Number(flags['min-free-gb'] ?? cfg.minFreeGb ?? 8), Number(flags['wait-mem'] ?? 10));
  if (notRun) { console.log(notRun); process.exitCode = 3; return; }
  const from = packagesDir(root, cfg);
  const { chromium, error } = loadChromium(from);
  if (error) return setupError(error);
  let axePath;
  try {
    axePath = process.env.A11Y_AXE_PATH ?? join(dirname(createRequire(join(from, 'package.json')).resolve('axe-core/package.json')), 'axe.min.js');
  } catch {
    return setupError(`axe-core not found from ${from} (add "axe-core": "4.14.0" to its devDependencies and run npm install)`);
  }
  let baseUrl = (cfg.serve?.url ?? cfg.baseUrl ?? '').replace(/\/$/, '');
  if (!baseUrl) return setupError('the routes file needs "baseUrl" or "serve": {"command", "url"}');

  let server = null;
  const results = [];
  let gaveUp = null;
  try {
    if (cfg.serve?.command) server = await startServer(cfg.serve.command, baseUrl, resolve(root, cfg.serve.cwd ?? '.'), Number(cfg.notFoundMs ?? 15_000));
    if (server) baseUrl = server.url.replace(/\/$/, '');
    const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
    // Same as layout_gate: a screen gets screenTimeoutMs in all (page.evaluate has no limit of its own), a "still on"
    // line prints every stallMs while one is slow, and when the first giveUpAfter screens all fail the gate stops.
    const screenMs = Number(cfg.screenTimeoutMs ?? 90_000);
    const stallMs = Number(cfg.stallMs ?? 20_000);
    const giveUpAfter = Number(cfg.giveUpAfter ?? 5);
    let failedInARow = 0;
    try {
      for (const size of SIZES) {
        if (gaveUp) break;
        const context = await browser.newContext({
          viewport: { width: size.width, height: size.height },
          isMobile: !!size.mobile, hasTouch: !!size.mobile, deviceScaleFactor: 1, reducedMotion: 'reduce',
        });
        await context.addInitScript(trackOpener);
        for (const route of routes) {
          if (gaveUp) break;
          const page = await context.newPage();
          const where = `${route.name} @ ${size.name}`;
          const started = Date.now();
          let step = 'open';
          const stall = setInterval(() => console.log(`a11y_gate: still on ${where} (${Math.round((Date.now() - started) / 1000)} s, at ${step})`), stallMs);
          let checked = false;
          try {
            await withDeadline((async () => {
            await page.goto(baseUrl + route.path, { waitUntil: 'load', timeout: 30_000 });
            step = 'waitFor';
            if (route.waitFor ?? cfg.waitFor) await page.waitForSelector(route.waitFor ?? cfg.waitFor, { timeout: 15_000 });
            step = 'steps';
            for (const one of route.steps ?? []) await runStep(page, one);
            step = 'fonts';
            await page.evaluate(() => document.fonts?.ready);
            await page.waitForTimeout(route.settleMs ?? cfg.settleMs ?? 300);
            step = 'check';
            const screen = await checkScreen(page, axePath, route);
            results.push({ where, faults: faultsOf(screen, route.a11yIgnore ?? []) });
            checked = true;
            })(), screenMs);
          } catch (e) {
            const at = step === 'check' ? '' : `, at ${step}`;
            results.push({ where, faults: [{ rule: 'not-checked', kind: 'setup', target: where, note: `${String(e.message).split('\n')[0]}${at}` }] });
          } finally {
            clearInterval(stall);
            await withDeadline(page.close(), 5_000).catch(() => {});
          }
          failedInARow = checked ? -Infinity : failedInARow + 1;
          if (failedInARow >= giveUpAfter) gaveUp = `the first ${giveUpAfter} screens could not be checked, so the setup is wrong (no build at the URL? a waitFor that never shows?); stopped after ${results.length} of ${routes.length * SIZES.length}`;
        }
        await context.close();
      }
    } finally {
      await browser.close();
    }
  } finally {
    if (server) stopServer(server);
  }

  if (gaveUp) console.log(`a11y_gate: ${gaveUp}`);
  const { fail, report } = summarize(results, reportOnly);
  if (flags.json) {
    mkdirSync(dirname(resolve(flags.json)), { recursive: true });
    writeFileSync(resolve(flags.json), JSON.stringify({ screens: results.length, fail, report, results }, null, 1));
  }
  const failing = results.flatMap((r) => r.faults.filter((f) => !reportOnly.includes(f.rule)).map((f) => `${r.where}: ${f.rule}: ${Array.isArray(f.target) ? f.target.join(' ') : f.target}: ${String(f.note).split('\n')[0].slice(0, 160)}`));
  const table = (o) => Object.entries(o).sort((a, b) => b[1].nodes - a[1].nodes).map(([k, v]) => `  ${k}: ${v.screens} screens, ${v.nodes} nodes`);
  console.log(`a11y_gate: ${failing.length ? 'FAIL' : 'PASS'} (${routes.length} routes x ${SIZES.length} sizes = ${results.length} screens; ${failing.length} faults)`);
  for (const l of table(fail)) console.log(l);
  if (Object.keys(report).length) { console.log('  report only:'); for (const l of table(report)) console.log(`  ${l}`); }
  if (flags.list !== undefined) for (const l of failing) console.log(`  ${l}`);
  process.exitCode = failing.length || gaveUp ? 1 : 0;
}

// In the page from the first script: remembers the last control a click or a key pressed, so the focus return of a
// sheet can be checked against the control that opened it.
function trackOpener() {
  const note = (e) => {
    const t = e.target instanceof Element ? e.target.closest('button, a[href], [role=button], [role=menuitem], [role=tab], summary, input, select') : null;
    if (t && !t.closest('[role=dialog], dialog, [aria-modal=true]')) window.__a11yOpener = t;
  };
  document.addEventListener('click', note, true);
  document.addEventListener('keydown', (e) => { if (e.key === 'Enter' || e.key === ' ') note(e); }, true);
}

async function checkScreen(page, axePath, route) {
  await page.addScriptTag({ path: axePath });
  const axe = await page.evaluate(async (tags) => {
    const r = await window.axe.run(document, { runOnly: { type: 'tag', values: tags }, resultTypes: ['violations'] });
    return r.violations.map((v) => ({ id: v.id, help: v.help, nodes: v.nodes.map((n) => ({ target: n.target.join(' '), summary: n.failureSummary })) }));
  }, AXE_TAGS);

  // Number every visible control in page order, and keep how each one looks at rest.
  const inventory = await page.evaluate(() => {
    const SEL = 'button, a[href], input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], [role=tab], [role=checkbox], [role=radio], [role=switch], [role=menuitem], [role=option], [tabindex]';
    const dialogs = [...document.querySelectorAll('[role=dialog], [role=alertdialog], dialog[open], [aria-modal=true]')].filter((d) => d.getClientRects().length && getComputedStyle(d).visibility !== 'hidden');
    const dialog = dialogs.at(-1) ?? null;
    const scope = dialog ?? document;
    const visible = (el) => el.getClientRects().length > 0 && (!el.checkVisibility || el.checkVisibility({ visibilityProperty: true, opacityProperty: true })) && !el.closest('[inert]');
    const label = (el) => {
      const t = (el.getAttribute('aria-label') || el.innerText || el.value || el.getAttribute('placeholder') || el.title || '').trim().replace(/\s+/g, ' ').slice(0, 40);
      return `${el.tagName.toLowerCase()}${el.id ? '#' + el.id : ''}${t ? ` "${t}"` : ''}`;
    };
    const ring = (el) => { const s = getComputedStyle(el); return [s.outlineStyle, s.outlineWidth, s.outlineColor, s.boxShadow, s.borderColor, s.backgroundColor, s.textDecorationLine].join('|'); };
    const all = [...scope.querySelectorAll(SEL)].filter((el) => visible(el) && !el.disabled && el.getAttribute('aria-disabled') !== 'true' && el.tabIndex >= 0);
    all.forEach((el, i) => el.setAttribute('data-a11y-n', String(i)));
    const positiveTabindex = all.filter((el) => el.tabIndex > 0).map(label);
    // Pointer targets that cannot take focus: a cursor of pointer, no focusable self, parent or child, not a label.
    const clickOnly = [...scope.querySelectorAll('div, span, li, img, svg, p, section, article, td, tr')]
      .filter((el) => visible(el) && getComputedStyle(el).cursor === 'pointer' && el.tabIndex < 0
        && !el.closest(`${SEL}, label`) && !el.querySelector(SEL)
        && !(el.parentElement && getComputedStyle(el.parentElement).cursor === 'pointer'))
      .map(label);
    return {
      count: all.length, labels: all.map(label), rest: all.map(ring), positiveTabindex, clickOnly,
      // A control that already has focus (a sheet focuses its first field) has no look at rest yet.
      focusedN: all.indexOf(document.activeElement),
      dialog: dialog ? { name: (dialog.getAttribute('aria-label') || dialog.querySelector('h1,h2,h3')?.textContent || 'sheet').trim().slice(0, 40), focusInside: dialog.contains(document.activeElement), focusAt: document.activeElement ? label(document.activeElement) : 'nothing' } : null,
    };
  });

  // Tab through: from the top of the page, or from where focus is when a sheet is open.
  // A page walk starts at the top. A blur alone is not enough: the browser starts the next Tab from the last control
  // clicked, so a marker at the top of the page takes focus first and goes after the first Tab.
  if (!inventory.dialog) {
    await page.evaluate(() => {
      document.activeElement?.blur?.();
      const start = document.createElement('span');
      start.tabIndex = -1;
      start.setAttribute('data-a11y-start', '');
      document.body.prepend(start);
      start.focus();
      window.scrollTo(0, 0);
    });
  }
  const reached = new Set();
  // A control fails the ring check only if no stop on it shows a ring: a date field has inner stops (day, month,
  // year, calendar button), and Chrome draws the calendar button's ring inside the field where it cannot be read.
  const ringed = new Set();
  const unringed = new Set();
  const escaped = new Set();
  const order = [];
  const presses = Math.min(inventory.count + 3, 160);
  for (let i = 0; i < presses; i++) {
    await page.keyboard.press('Tab');
    if (i === 0) await page.evaluate(() => document.querySelector('[data-a11y-start]')?.remove());
    if (i === 0 && inventory.focusedN >= 0) {
      // Focus has just left the control that had it at the start: now its look at rest can be read.
      inventory.rest[inventory.focusedN] = await page.evaluate((n) => {
        const el = document.querySelector(`[data-a11y-n="${n}"]`);
        if (!el || el === document.activeElement) return null;
        const s = getComputedStyle(el);
        return [s.outlineStyle, s.outlineWidth, s.outlineColor, s.boxShadow, s.borderColor, s.backgroundColor, s.textDecorationLine].join('|');
      }, inventory.focusedN);
    }
    const at = await page.evaluate(({ rest, inDialog }) => {
      const el = document.activeElement;
      if (!el || el === document.body) return null;
      const n = el.getAttribute('data-a11y-n');
      const s = getComputedStyle(el);
      const now = [s.outlineStyle, s.outlineWidth, s.outlineColor, s.boxShadow, s.borderColor, s.backgroundColor, s.textDecorationLine].join('|');
      const dialog = [...document.querySelectorAll('[role=dialog], [role=alertdialog], dialog[open], [aria-modal=true]')].filter((d) => d.getClientRects().length).at(-1);
      const t = (el.getAttribute('aria-label') || el.innerText || el.value || '').trim().replace(/\s+/g, ' ').slice(0, 40);
      return {
        n: n === null ? null : Number(n),
        label: `${el.tagName.toLowerCase()}${t ? ` "${t}"` : ''}`,
        ring: n === null ? true : now !== rest[Number(n)] && !(s.outlineStyle === 'none' && s.boxShadow === 'none' && now === rest[Number(n)]),
        outside: inDialog && dialog ? !dialog.contains(el) : false,
      };
    }, { rest: inventory.rest, inDialog: !!inventory.dialog });
    if (!at) continue;
    if (at.outside) escaped.add(at.label);
    if (at.n === null) continue;
    if (reached.has(at.n) && order.length >= inventory.count) break;
    reached.add(at.n);
    order.push(at.n);
    (at.ring ? ringed : unringed).add(at.n);
  }
  const unreached = inventory.labels.filter((_, i) => !reached.has(i));

  let dialog = null;
  if (inventory.dialog) {
    dialog = { ...inventory.dialog, escaped: [...escaped], escape: 'not tried', returnedTo: null, opener: null };
    if (route.escape !== false) {
      await page.keyboard.press('Escape');
      await page.waitForTimeout(400);
      const after = await page.evaluate((name) => {
        const open = [...document.querySelectorAll('[role=dialog], [role=alertdialog], dialog[open], [aria-modal=true]')].filter((d) => d.getClientRects().length);
        const still = open.some((d) => (d.getAttribute('aria-label') || d.querySelector('h1,h2,h3')?.textContent || 'sheet').trim().slice(0, 40) === name);
        const op = window.__a11yOpener;
        const el = document.activeElement;
        const t = (x) => `${x.tagName.toLowerCase()} "${(x.getAttribute('aria-label') || x.innerText || '').trim().replace(/\s+/g, ' ').slice(0, 40)}"`;
        return {
          escape: still ? 'stays' : 'closed',
          opener: op ? (op.isConnected ? t(op) : 'a control that is gone') : null,
          // When the opener is gone (its press moved to a new screen), the screen's heading is the right place.
          returnedTo: !el || el === document.body ? 'the page body' : op && op.isConnected && (el === op || op.contains(el)) ? 'opener'
            : op && !op.isConnected && /^H[1-3]$/.test(el.tagName) ? 'opener' : t(el),
          // A sheet opened by the route itself (no click) has no opener, and its focus return is not judged.
          noOpener: !op,
        };
      }, inventory.dialog.name);
      dialog.escape = after.escape;
      dialog.opener = after.opener;
      dialog.returnedTo = after.returnedTo;
    }
  }
  return { axe, keys: { unreached: inventory.dialog ? [] : unreached, noRing: [...unringed].filter((n) => !ringed.has(n)).map((n) => inventory.labels[n]), positiveTabindex: inventory.positiveTabindex, clickOnly: inventory.clickOnly }, dialog };
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main().catch((e) => setupError(e.message));
