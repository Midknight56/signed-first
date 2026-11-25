// R-44 (spec 4173): on a 320 px wide phone, with the largest text and the keyboard open, every control can be reached.
// Every screen of layout.routes.json opens in headless Chromium at 320 x 568. The text is then made twice as big
// (Chrome on Android goes up to 200% text; the app sets its sizes in px, so each element's own size is doubled, as
// that setting does). A screen with a text field gets the keyboard: the field is focused and the screen is 308 px
// high (568 less a 260 px keyboard). Each control that shows is scrolled to, and must then sit inside the screen with
// nothing on top of it. The page must not scroll sideways, and no word may break inside itself.
//
// Usage: node web/tests/e2e/reach-320.mjs [--only <route name>] [--no-build]   (or npm --prefix web run reach320)
// tools/dev/fit.mjs keeps its own sizes (320 and 360 with text 1.3, the Android FitTest scale); this one is the 200%
// text and keyboard reach check.
// Exit: 0 pass, 1 fail, 2 setup error, 3 not run (a game is up, or free memory under 8 GB).
// Headless and muted. Builds the test build, starts its own preview server on a free port (never the layout gate's
// 4180), and stops it.
import { execSync } from 'node:child_process';
import { mkdirSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';
import { loadChromium, runStep, startServer, stopServer, waitForMemory, slug } from '../../../tools/gates/_browser.mjs';

const root = resolve(import.meta.dirname, '..', '..', '..');
const argv = process.argv.slice(2);
const only = argv.includes('--only') ? argv[argv.indexOf('--only') + 1] : null;
const W = 320, H = 568, KEYBOARD = 260, TEXT = 2;

/** Doubles each element's own text size, as Android's largest text does to px sizes. */
function bigText(scale) {
  const els = [...document.querySelectorAll('body *')];
  const sizes = els.map((el) => parseFloat(getComputedStyle(el).fontSize));
  els.forEach((el, i) => { if (sizes[i]) el.style.setProperty('font-size', `${sizes[i] * scale}px`, 'important'); });
}

/** Scrolls to each control that shows and returns a line for each one that cannot be reached. */
async function reach(page) {
  return page.evaluate(() => {
    const out = [];
    const doc = document.documentElement;
    if (doc.scrollWidth > doc.clientWidth + 1) {
      // Names the deepest element that reaches past the screen, so the fix knows where to look.
      let widest = null;
      for (const el of document.querySelectorAll('body *')) {
        const r = el.getBoundingClientRect();
        if (r.right > doc.clientWidth + 1 && ![...el.children].some((c) => c.getBoundingClientRect().right > doc.clientWidth + 1)) { widest = el; break; }
      }
      const what = widest ? `${widest.tagName.toLowerCase()}${widest.className ? `.${String(widest.className).trim().split(/\s+/).join('.')}` : ''} "${(widest.textContent || '').trim().slice(0, 40)}"` : 'unknown';
      out.push(`page scrolls sideways: ${doc.scrollWidth} px wide on a ${doc.clientWidth} px screen, from ${what}`);
    }
    // No word breaks inside itself: every word that shows sits on one line. Long codes (a record hash, an address of 25 or
    // more letters) may wrap; words are also split at hyphens and slashes, where a break is right.
    {
      const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
      const seen = new Set();
      for (let n = walker.nextNode(); n; n = walker.nextNode()) {
        const host = n.parentElement;
        if (!host || host.closest('[inert], [aria-hidden=true], .print-only, script, style, option, select, textarea, .sr-only')) continue;
        const cs = getComputedStyle(host);
        if (cs.display === 'none' || cs.visibility === 'hidden' || !host.getClientRects().length) continue;
        for (const m of n.textContent.matchAll(/[^\s\-\/]+/g)) {
          // A heading keeps every word whole, however long.
          if (m[0].length < 2 || (m[0].length > 24 && !host.closest('h1, h2, h3'))) continue;
          // In the words to be sent, a link or another run too long for any line may wrap anywhere.
          const run = (n.textContent.slice(0, m.index).match(/\S*$/)[0] + n.textContent.slice(m.index).match(/^\S*/)[0]).length;
          if (run > 24 && host.closest('pre')) continue;
          const range = document.createRange();
          range.setStart(n, m.index);
          range.setEnd(n, m.index + m[0].length);
          const tops = new Set([...range.getClientRects()].filter((r) => r.width > 0).map((r) => Math.round(r.top)));
          if (tops.size > 1 && !seen.has(m[0])) { seen.add(m[0]); out.push(`word breaks inside itself: "${m[0]}"`); }
        }
      }
    }
    // A chip wraps as a whole item: its words break across lines only when the chip is wider than a whole line of its card (board).
    for (const chip of document.querySelectorAll('.chip, .pill')) {
      if (chip.closest('[inert], [aria-hidden=true], .print-only')) continue;
      const cs = getComputedStyle(chip);
      if (cs.display === 'none' || cs.visibility === 'hidden' || !chip.getClientRects().length) continue;
      const lines = new Set();
      const walker = document.createTreeWalker(chip, NodeFilter.SHOW_TEXT);
      for (let n = walker.nextNode(); n; n = walker.nextNode()) {
        if (!n.textContent.trim()) continue;
        const range = document.createRange();
        range.selectNodeContents(n);
        for (const rect of range.getClientRects()) if (rect.width > 0) lines.add(Math.round(rect.top));
      }
      if (lines.size < 2) continue;
      const before = chip.getAttribute('style');
      chip.style.setProperty('white-space', 'nowrap', 'important');
      chip.style.setProperty('width', 'max-content', 'important');
      chip.style.setProperty('max-width', 'none', 'important');
      chip.style.setProperty('flex', 'none', 'important');
      const natural = chip.getBoundingClientRect().width;
      if (before === null) chip.removeAttribute('style'); else chip.setAttribute('style', before);
      // The room a whole line of its card has, not the part a neighbour (the ... button) left: the neighbour drops below.
      const parent = chip.closest('.page, .card, .subcard, .listcard, .banner, main') ?? chip.parentElement;
      const pcs = getComputedStyle(parent);
      const room = parent.clientWidth - parseFloat(pcs.paddingLeft) - parseFloat(pcs.paddingRight);
      if (natural <= room + 0.5) out.push(`chip breaks inside its words though it fits on one line (${Math.round(natural)} of ${Math.round(room)} px): "${(chip.textContent || '').trim().replace(/\s+/g, ' ').slice(0, 40)}"`);
    }
    // A sheet never scrolls to the side: a long word in a title or a line stays inside it.
    for (const box of document.querySelectorAll('[role=dialog], [role=dialog] .sbody')) {
      if (!box.closest('[inert]') && box.scrollWidth > box.clientWidth + 1) out.push(`the sheet scrolls ${box.scrollWidth - box.clientWidth} px to the side`);
    }
    // The text a sheet shows (the words to be sent) hides nothing: not to the side, and not in a small box of its own.
    for (const box of document.querySelectorAll('[role=dialog] pre')) {
      if (box.closest('[inert], details:not([open])') || !box.getClientRects().length) continue;
      if (box.scrollWidth > box.clientWidth + 1) out.push(`the text to be sent hides ${box.scrollWidth - box.clientWidth} px to the side`);
      if (box.scrollHeight > box.clientHeight + 1) out.push(`the text to be sent shows ${box.clientHeight} of its ${box.scrollHeight} px`);
    }
    // In a row of choices the chosen one looks different from the others.
    for (const row of document.querySelectorAll('.seg')) {
      if (row.closest('[inert], [hidden]') || !row.getClientRects().length) continue;
      const buttons = [...row.querySelectorAll('button')];
      const chosen = buttons.filter((b) => b.getAttribute('aria-pressed') === 'true' || b.getAttribute('aria-selected') === 'true');
      const rest = buttons.filter((b) => !chosen.includes(b));
      for (const b of chosen) if (rest.some((o) => getComputedStyle(o).backgroundColor === getComputedStyle(b).backgroundColor)) out.push(`the chosen "${b.textContent.trim()}" looks like the other choices`);
    }
    // A button's words keep 8 px from its sides (a button with a border or a fill, where the sides show).
    for (const b of document.querySelectorAll('button, a.btn')) {
      if (b.closest('[inert], [hidden]') || !b.getClientRects().length) continue;
      const cs = getComputedStyle(b);
      if (cs.borderTopWidth === '0px' && ['rgba(0, 0, 0, 0)', 'transparent'].includes(cs.backgroundColor)) continue;
      const box = b.getBoundingClientRect();
      const walker = document.createTreeWalker(b, NodeFilter.SHOW_TEXT);
      let gap = Infinity;
      for (let n = walker.nextNode(); n; n = walker.nextNode()) {
        if (!n.textContent.trim() || n.parentElement.closest('.sr-only, [aria-hidden=true]')) continue;
        const range = document.createRange();
        range.selectNodeContents(n);
        for (const q of range.getClientRects()) if (q.width > 0) gap = Math.min(gap, q.left - box.left, box.right - q.right);
      }
      if (gap < 7.5) out.push(`words ${Math.round(gap)} px from the side of their button: "${b.textContent.trim().slice(0, 40)}"`);
    }
    const sel = 'button, a[href], input:not([type=hidden]), textarea, select, [role=button], [role=switch], [role=tab], summary';
    // With a sheet open, only the sheet is in use: the page behind it is not.
    const dialogs = [...document.querySelectorAll('[role=dialog], [role=alertdialog]')];
    const scope = dialogs.at(-1) ?? document;
    const name = (el) => (el.getAttribute('aria-label') || el.textContent || el.getAttribute('placeholder') || el.tagName).trim().replace(/\s+/g, ' ').slice(0, 50);
    for (const el of scope.querySelectorAll(sel)) {
      if (el.disabled || el.closest('[inert], [aria-hidden=true], .print-only')) continue;
      const cs = getComputedStyle(el);
      if (cs.display === 'none' || cs.visibility === 'hidden' || !el.getClientRects().length) continue;
      if (el.closest('details:not([open])') && el.tagName !== 'SUMMARY') continue;
      el.scrollIntoView({ block: 'center', inline: 'center' });
      const r = el.getBoundingClientRect();
      const vw = window.visualViewport?.width ?? innerWidth, vh = window.visualViewport?.height ?? innerHeight;
      if (r.width < 1 || r.height < 1) continue;
      if (r.left < -0.5 || r.right > vw + 0.5) { out.push(`past the side: "${name(el)}" ${Math.round(r.left)} to ${Math.round(r.right)} of ${Math.round(vw)}`); continue; }
      if (r.top < -0.5 || r.bottom > vh + 0.5) {
        // Taller than the screen: reachable when some of it shows and can be pressed.
        if (r.height <= vh) { out.push(`out of reach: "${name(el)}" ${Math.round(r.top)} to ${Math.round(r.bottom)} of ${Math.round(vh)}`); continue; }
      }
      const x = Math.min(Math.max(r.left + r.width / 2, 1), vw - 1);
      // The middle of the part that shows (for a control inside the screen, its own middle). A control taller than the
      // screen is centred, so its top is above the screen: r.top + vh / 2 put the probe under the top bar of any
      // control over about 816 px, though its middle on screen is free (card E1's line at 200% text, 884 px).
      const y = Math.min(Math.max((Math.max(r.top, 0) + Math.min(r.bottom, vh)) / 2, 1), vh - 1);
      const hit = document.elementFromPoint(x, y);
      if (!hit || !(el === hit || el.contains(hit) || hit.contains(el) || (el.labels && [...el.labels].some((l) => l.contains(hit))))) {
        out.push(`covered: "${name(el)}" under ${hit ? `${hit.tagName.toLowerCase()}${hit.className ? `.${String(hit.className).split(' ')[0]}` : ''} "${name(hit)}"` : 'nothing'}`);
      }
    }
    return out;
  });
}

/** Sheets with long words, which the screen list does not hold. */
const LONG_LINK = 'add two pot lights, see https://example.test/price-lists/renovation-and-repairs-2026-winter-edition/a1b2c3d4e5f6a1b2c3d4e5f6';
const click = (name) => ({ click: `role=button[name="${name}"] >> nth=0` });
const longAsk = [click('New extra'), { fill: ['textarea', LONG_LINK] }, click('Draft the extra'), { waitFor: '.sheet' }, { click: '.sheet >> role=button[name="Yes"]' }, { waitFor: '.sheet >> role=button[name="Edit words"]' }];
const EXTRA_SHEETS = [
  { name: 'preview sheet, long link', path: '/?fake=1&device=unavailable&seed=ready#/home', steps: longAsk },
  { name: 'preview sheet, instructions', path: '/?fake=1&device=unavailable&seed=ready#/home', steps: [...longAsk, { click: '.sheet summary' }, { wait: 200 }] },
  { name: 'job page, long name', path: '/?fake=1&device=available&seed=ready#/home', steps: [click('New job'), { fill: ['input >> nth=0', 'Counterrevolutionaries kitchen'] }, click('Save'), { wait: 600 }] },
  { name: 'job sheet, long name', path: '/?fake=1&device=available&seed=ready#/home', steps: [click('New job'), { fill: ['input >> nth=0', 'Counterrevolutionaries kitchen'] }, click('Save'), { wait: 600 }, click('Edit job'), { waitFor: '.sheet' }] },
];

async function main() {
  holdIfGameUp('reach_320');
  if (process.exitCode) return;
  const notRun = await waitForMemory('reach_320', 8, 10);
  if (notRun) { console.log(notRun); process.exitCode = 3; return; }
  const cfg = JSON.parse(readFileSync(join(root, 'layout.routes.json'), 'utf8'));
  const routes = [...cfg.routes, ...EXTRA_SHEETS].filter((r) => !only || r.name === only);
  const { chromium, error } = loadChromium(join(root, 'web'));
  if (error) { console.log(`reach_320: SETUP ERROR: ${error}`); process.exitCode = 2; return; }
  if (!argv.includes('--no-build')) execSync('npm --prefix web run build:test', { cwd: root, stdio: 'ignore', windowsHide: true });
  const outDir = join(root, 'web', 'test-results', 'reach-320');
  mkdirSync(outDir, { recursive: true });
  const server = await startServer('npm --prefix web run preview:test -- --host 127.0.0.1 --port {port} --strictPort', 'http://127.0.0.1:{port}', root);
  const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
  const fails = [];
  try {
    for (const route of routes) {
      const ctx = await browser.newContext({ viewport: { width: W, height: H }, deviceScaleFactor: 2, isMobile: true, hasTouch: true });
      const page = await ctx.newPage();
      try {
        await page.goto(server.url + route.path);
        await page.waitForSelector(route.waitFor ?? cfg.waitFor ?? 'main', { timeout: 15_000 });
        for (const step of route.steps ?? []) await runStep(page, step);
        await page.waitForTimeout(route.settleMs ?? cfg.settleMs ?? 300);
        // A sheet opens at its title, at normal size: a focus on a control far down would scroll the words away unread.
        const past = await page.evaluate(() => {
          const sheet = [...document.querySelectorAll('[role=dialog]')].at(-1);
          let box = sheet?.querySelector('h2');
          let scrolled = 0;
          while (box && box !== sheet) { box = box.parentElement; scrolled += box?.scrollTop ?? 0; }
          return Math.round(scrolled);
        });
        // (A route whose last step presses something inside the sheet has moved it itself.)
        if (past > 1 && !route.steps?.at(-1)?.click) fails.push(`${route.name}: the sheet opens ${past} px past its title`);
        await page.evaluate(bigText, TEXT);
        const inSheet = (await page.$('[role=dialog], [role=alertdialog]')) ? '[role=dialog] ' : '';
        const field = await page.$(inSheet ? `${inSheet}textarea, ${inSheet}input:not([type=checkbox]):not([type=radio]):not([type=hidden]):not([type=file])` : 'textarea:not([disabled]), input[type=text]:not([disabled]), input[type=search], input[type=tel], input[type=email], input[type=number]:not([disabled]), input:not([type]):not([disabled])');
        let keyboard = false;
        if (field && await field.isVisible()) {
          await field.focus();
          await page.setViewportSize({ width: W, height: H - KEYBOARD });
          keyboard = true;
        }
        await page.waitForTimeout(150);
        const lines = await reach(page);
        if (lines.length) {
          await page.screenshot({ path: join(outDir, `${slug(route.name)}.png`) });
          for (const l of lines) fails.push(`${route.name}${keyboard ? ' (keyboard open)' : ''}: ${l}`);
        }
      } catch (e) {
        fails.push(`${route.name}: could not open: ${String(e.message).split('\n')[0]}`);
      } finally {
        await ctx.close();
      }
    }
  } finally {
    await browser.close();
    stopServer(server);
  }
  if (fails.length) {
    console.log(`reach_320: FAIL (${fails.length})`);
    for (const f of fails) console.log(`  ${f}`);
    console.log(`  pictures: ${outDir}`);
    process.exitCode = 1;
  } else console.log(`reach_320: PASS (${routes.length} screens at 320 px, text 200%, keyboard open where there is a field)`);
}

main().catch((e) => { console.log(`reach_320: SETUP ERROR: ${e.message}`); process.exitCode = 2; });
