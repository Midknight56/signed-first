// layout_gate: opens every route of a web app in headless Chromium at phone sizes from five years back and at a
// desktop size, and measures every button and control:
//   - text and icon inside the control with 8 px padding, and no text cut off
//   - 16 px from the screen edge (left and right; top and bottom too for fixed bars)
//   - 12 px or more between neighbouring controls, and no two controls overlapping
//   - nothing past the screen edge, no sideways page scroll, no control covered by another element
//   - no words split across lines in visible text (one case allowed: a model name in a .model-list breaks right after
//     a hyphen inside it)
//   - no list row seen through a gap between two bars pinned to the bottom, at any scroll position, and the last row
//     ends above those bars at the end of the scroll
// It fails naming the route, the size and the control, and saves a picture of each failing screen.
//
// Routes: `layout.routes.json` at the app root (each app fills it). See tools/gates/README.md.
// Usage: node tools/gates/layout_gate.mjs [--root <app>] [--routes <file>] [--only <route name>]
//        [--min-free-gb 8] [--wait-mem <minutes, default 10>]
// Exit: 0 pass, 1 fail, 2 setup error, 3 not run (a game is up, or free memory under the floor).
// Headless only. Audio muted. Starts and stops its own preview server when the routes file names one.
import { readFileSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { holdIfGameUp } from './_common.mjs';
import { fixedPorts } from './free_ports.mjs';
import { waitForMemory, packagesDir, loadChromium, runStep, startServer, stopServer, slug, withDeadline } from './_browser.mjs';

const argv = process.argv.slice(2);
const flags = {};
for (let i = 0; i < argv.length; i++) if (argv[i].startsWith('--')) { flags[argv[i].slice(2)] = argv[i + 1]; i++; }
const root = resolve(flags.root ?? process.cwd());
const routesFile = resolve(root, flags.routes ?? 'layout.routes.json');

function setupError(msg) { console.log(`layout_gate: SETUP ERROR: ${msg}`); process.exitCode = 2; }

// Phones from five years back (CSS pixels) and one desktop. Names are what the failure lines print.
const DEFAULT_SIZES = [
  { name: 'iPhone SE 2nd gen', width: 375, height: 667, mobile: true },
  { name: 'iPhone 11', width: 414, height: 896, mobile: true },
  { name: 'Pixel 4a', width: 393, height: 851, mobile: true },
  { name: 'Galaxy A51', width: 412, height: 914, mobile: true },
  { name: 'small Android', width: 360, height: 640, mobile: true },
  { name: 'desktop', width: 1280, height: 800, mobile: false },
];
const RULES = { padding: 8, edge: 16, gap: 12 };

async function main() {
  holdIfGameUp('layout_gate'); // no browser while he games
  if (!existsSync(routesFile)) return setupError(`no routes file at ${routesFile} (each app fills layout.routes.json)`);
  const cfg = JSON.parse(readFileSync(routesFile, 'utf8'));
  // A fixed test server port lets two apps' gates meet each other's server; each one takes a free port.
  const portFaults = fixedPorts(root);
  if (portFaults.length) {
    console.log(`layout_gate: FAIL (${portFaults.length} fixed test server ports)`);
    for (const f of portFaults) console.log('  ' + f);
    process.exitCode = 1;
    return;
  }
  const routes = (cfg.routes ?? []).filter((r) => !flags.only || r.name === flags.only);
  if (routes.length === 0) return setupError('the routes file lists no routes');
  const sizes = cfg.sizes ?? DEFAULT_SIZES;
  const outDir = resolve(root, cfg.outDir ?? 'test-results/layout');

  // Memory floor: a browser test starts only with this much free memory (8 GB by default).
  const notRun = await waitForMemory('layout_gate', Number(flags['min-free-gb'] ?? cfg.minFreeGb ?? 8), Number(flags['wait-mem'] ?? 10));
  if (notRun) { console.log(notRun); process.exitCode = 3; return; }

  // Playwright comes from the app's web folder (pinned there), or the folder the routes file names.
  const { chromium, error } = loadChromium(packagesDir(root, cfg));
  if (error) return setupError(error);

  let server = null;
  let baseUrl = (cfg.serve?.url ?? cfg.baseUrl ?? '').replace(/\/$/, '');
  if (!baseUrl) return setupError('the routes file needs "baseUrl" or "serve": {"command", "url"}');
  try {
    if (cfg.serve?.command) server = await startServer(cfg.serve.command, baseUrl, resolve(root, cfg.serve.cwd ?? '.'), Number(cfg.notFoundMs ?? 15_000));
    if (server) baseUrl = server.url.replace(/\/$/, '');
    const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
    const problems = [];
    let screens = 0;
    // A screen gets screenTimeoutMs in all (a page.evaluate has no time limit of its own). While one is slow, a
    // "still on" line prints every stallMs, so a slow run is never silent. When the first giveUpAfter screens all
    // fail, the setup is wrong (no build, wrong URL): the gate stops instead of failing every screen one by one.
    const screenMs = Number(cfg.screenTimeoutMs ?? 60_000);
    const stallMs = Number(cfg.stallMs ?? 20_000);
    const giveUpAfter = Number(cfg.giveUpAfter ?? 5);
    let failedInARow = 0;
    let gaveUp = null;
    try {
      for (const size of sizes) {
        if (gaveUp) break;
        const context = await browser.newContext({
          viewport: { width: size.width, height: size.height },
          isMobile: !!size.mobile, hasTouch: !!size.mobile, deviceScaleFactor: 1, reducedMotion: 'reduce',
        });
        for (const route of routes) {
          if (gaveUp) break;
          const page = await context.newPage();
          screens++;
          const where = `${route.name} @ ${size.name} ${size.width}x${size.height}`;
          const started = Date.now();
          let step = 'open';
          const stall = setInterval(() => console.log(`layout_gate: still on ${where} (${Math.round((Date.now() - started) / 1000)} s, at ${step})`), stallMs);
          let measured = false;
          try {
            await withDeadline((async () => {
            step = 'open';
            await page.goto(baseUrl + route.path, { waitUntil: 'load', timeout: 30_000 });
            step = 'waitFor';
            if (route.waitFor ?? cfg.waitFor) await page.waitForSelector(route.waitFor ?? cfg.waitFor, { timeout: 15_000 });
            step = 'steps';
            for (const one of route.steps ?? []) await runStep(page, one);
            step = 'fonts';
            await page.evaluate(() => document.fonts?.ready);
            step = 'measure';
            await page.waitForTimeout(route.settleMs ?? cfg.settleMs ?? 300);
            const found = await page.evaluate(measure, { rules: RULES, ignore: [...(cfg.ignore ?? []), ...(route.ignore ?? [])] });
            if (found.length) {
              problems.push(...found.map((f) => `${where}: ${f.control}: ${f.problem}`));
              mkdirSync(outDir, { recursive: true });
              await page.evaluate((ids) => {
                for (const id of ids) {
                  const el = document.querySelector(`[data-layout-id="${id}"]`);
                  if (el) el.style.outline = '3px solid #ff0040';
                }
                window.scrollTo(0, 0);
              }, [...new Set(found.map((f) => f.id).filter((x) => x !== null))]);
              const shot = join(outDir, `${slug(route.name)}-${size.width}x${size.height}.png`);
              await page.screenshot({ path: shot, fullPage: true });
              problems.push(`${where}: picture ${shot}`);
            }
            measured = true;
            })(), screenMs);
          } catch (e) {
            problems.push(`${where}: could not measure (${String(e.message).split('\n')[0]}${step === 'measure' ? '' : `, at ${step}`})`);
          } finally {
            clearInterval(stall);
            await withDeadline(page.close(), 5_000).catch(() => {});
          }
          failedInARow = measured ? -Infinity : failedInARow + 1;
          if (failedInARow >= giveUpAfter) gaveUp = `the first ${giveUpAfter} screens could not be measured, so the setup is wrong (no build at the URL? a waitFor that never shows?); stopped after ${screens} of ${routes.length * sizes.length}`;
        }
        await context.close();
      }
    } finally {
      await browser.close();
    }
    if (gaveUp) problems.push(gaveUp);
    if (problems.length) {
      const n = problems.filter((p) => !p.includes(': picture ')).length;
      console.log(`layout_gate: FAIL (${n})`);
      for (const p of problems) console.log(`  ${p}`);
      process.exitCode = 1;
    } else {
      console.log(`layout_gate: PASS (${routes.length} routes x ${sizes.length} sizes = ${screens} screens)`);
      process.exitCode = 0;
    }
  } finally {
    if (server) stopServer(server);
  }
}

// Runs inside the page. Returns [{ id, control, problem }].
function measure({ rules, ignore }) {
  const SEL = 'button, a[href], input:not([type=hidden]), select, textarea, summary, [role=button], [role=link], [role=tab], [role=checkbox], [role=radio], [role=switch], [role=menuitem], [role=option], [tabindex]:not([tabindex="-1"])';
  const vw = document.documentElement.clientWidth;
  const vh = window.innerHeight;
  const out = [];
  const ignored = (el) => el.closest('[data-layout-ignore]') || ignore.some((s) => { try { return el.matches(s) || el.closest(s); } catch { return false; } });

  const all = [...document.querySelectorAll(SEL)];
  // A control nested inside another control is measured as part of its parent.
  const controls = all.filter((el) => !all.some((p) => p !== el && p.contains(el)))
    .filter((el) => !ignored(el))
    .filter((el) => {
      const r = el.getBoundingClientRect();
      if (r.width < 1 || r.height < 1) return false;
      // Behind an open sheet or dialog the page is inert: it cannot be clicked, so it is not measured.
      if (el.closest('[inert]')) return false;
      if (el.checkVisibility && !el.checkVisibility({ opacityProperty: true, visibilityProperty: true })) return false;
      // A link inside a sentence is text, not a control.
      if (el.tagName === 'A' && getComputedStyle(el).display === 'inline') {
        const parent = el.parentElement;
        const prose = parent && [...parent.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim());
        if (prose) return false;
      }
      return true;
    });

  const name = (el) => {
    const label = (el.getAttribute('aria-label') || el.innerText || el.value || el.getAttribute('placeholder') || el.title || el.name || '').trim().replace(/\s+/g, ' ');
    const tag = el.tagName.toLowerCase();
    const id = el.id ? `#${el.id}` : '';
    return `${tag}${id}${label ? ` "${label.slice(0, 40)}"` : ''}`;
  };
  const fixedAncestor = (el) => { for (let e = el; e; e = e.parentElement) { const p = getComputedStyle(e).position; if (p === 'fixed' || p === 'sticky') return e; } return null; };
  const sideScroller = (el) => { for (let e = el.parentElement; e && e !== document.body; e = e.parentElement) { const s = getComputedStyle(e); if (/(auto|scroll)/.test(s.overflowX) && e.scrollWidth > e.clientWidth + 1) return e; } return null; };

  // A box that scrolls up and down and cuts the control off: the control is reached by scrolling that box.
  const clippedByScroller = (el, r) => {
    for (let e = el.parentElement; e && e !== document.body; e = e.parentElement) {
      const s = getComputedStyle(e);
      if (/(auto|scroll)/.test(s.overflowY) && e.scrollHeight > e.clientHeight + 1) {
        const b = e.getBoundingClientRect();
        return r.top < b.top - 0.5 || r.bottom > b.bottom + 0.5;
      }
    }
    return false;
  };

  const sx = window.scrollX, sy = window.scrollY;
  const info = controls.map((el, i) => {
    el.setAttribute('data-layout-id', String(i));
    const r = el.getBoundingClientRect();
    return { el, i, name: name(el), fixed: fixedAncestor(el), scroller: sideScroller(el),
      r: { left: r.left + sx, right: r.right + sx, top: r.top + sy, bottom: r.bottom + sy }, vr: r };
  });
  const add = (c, problem) => out.push({ id: c ? c.i : null, control: c ? c.name : 'page', problem });

  // Page level: sideways scroll.
  const docW = document.documentElement.scrollWidth;
  if (docW > vw + 1) add(null, `the page scrolls sideways (${docW} px wide on a ${vw} px screen)`);

  const range = document.createRange();
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  for (let node = walker.nextNode(); node; node = walker.nextNode()) {
    const el = node.parentElement;
    if (!node.data.trim() || el.closest('script, style, noscript, svg title, svg desc')) continue;
    const style = getComputedStyle(el);
    if (style.visibility !== 'visible') continue;
    // A display: contents parent can have visible text despite having no box of its own.
    let box = el;
    while (box && getComputedStyle(box).display === 'contents') box = box.parentElement;
    if (!box?.checkVisibility({ opacityProperty: true })) continue;
    range.selectNodeContents(node);
    const textRects = [...range.getClientRects()].filter((rect) => rect.width > 0 && rect.height > 0);
    if (textRects.length < 2) continue;
    for (const word of node.data.matchAll(/\S+/gu)) {
      range.setStart(node, word.index);
      range.setEnd(node, word.index + word[0].length);
      const rects = [...range.getClientRects()].filter((rect) => rect.width > 0 && rect.height > 0);
      if (rects.some((rect) => Math.abs(rect.top - rects[0].top) > 1)) {
        // One case only: a cloud model name in a model list (each name on its own line) may break right after a
        // hyphen inside it, so its letters keep the size of the text around it.
        if (el.closest('.model-list')) {
          const tops = [...word[0]].map((_, i) => {
            range.setStart(node, word.index + i);
            range.setEnd(node, word.index + i + 1);
            const r = [...range.getClientRects()].find((rect) => rect.width > 0);
            return r ? r.top : null;
          });
          let onlyAfterHyphens = true;
          for (let i = 1, last = tops[0]; i < tops.length; i++) {
            if (tops[i] === null) continue;
            if (last !== null && Math.abs(tops[i] - last) > 1 && word[0][i - 1] !== '-') onlyAfterHyphens = false;
            last = tops[i];
          }
          if (onlyAfterHyphens) continue;
        }
        const control = el.closest('[data-layout-id]');
        add({ i: control?.getAttribute('data-layout-id') ?? null, name: name(control ?? el) }, `wraps inside word ${JSON.stringify(word[0])}`);
      }
    }
  }

  for (const c of info) {
    const { el, vr } = c;
    // Padding: text and icons inside the control with 8 px on each side.
    const buttonLike = /^(BUTTON|SUMMARY|A)$/.test(el.tagName) || /^(button|link|tab|menuitem|option)$/.test(el.getAttribute('role') || '') || (el.tagName === 'INPUT' && /^(button|submit|reset)$/.test(el.type));
    if (buttonLike) {
      if (el.scrollWidth > el.clientWidth + 1 && getComputedStyle(el).overflowX !== 'visible') add(c, `text is cut off (needs ${el.scrollWidth} px, has ${el.clientWidth} px)`);
      const parts = [];
      const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
      for (let n = walker.nextNode(); n; n = walker.nextNode()) {
        if (!n.textContent.trim()) continue;
        const range = document.createRange();
        range.selectNodeContents(n);
        for (const rr of range.getClientRects()) if (rr.width > 0) parts.push(rr);
      }
      for (const m of el.querySelectorAll('img, svg, canvas, video, picture')) { const rr = m.getBoundingClientRect(); if (rr.width > 0) parts.push(rr); }
      if (parts.length) {
        const box = { left: Math.min(...parts.map((p) => p.left)), right: Math.max(...parts.map((p) => p.right)), top: Math.min(...parts.map((p) => p.top)), bottom: Math.max(...parts.map((p) => p.bottom)) };
        const gaps = { left: box.left - vr.left, right: vr.right - box.right, top: box.top - vr.top, bottom: vr.bottom - box.bottom };
        const tight = Object.entries(gaps).filter(([, g]) => g < rules.padding - 0.5);
        if (tight.length) add(c, `content is closer than ${rules.padding} px to the edge of the control (${tight.map(([k, g]) => `${k} ${Math.round(g)} px`).join(', ')})`);
      }
    }
    // Edges.
    if (!c.scroller) {
      if (vr.left < -0.5 || vr.right > vw + 0.5) add(c, `goes past the screen edge (left ${Math.round(vr.left)}, right ${Math.round(vr.right)} on a ${vw} px screen)`);
      else {
        if (vr.left < rules.edge - 0.5) add(c, `is ${Math.round(vr.left)} px from the left edge (needs ${rules.edge})`);
        if (vw - vr.right < rules.edge - 0.5) add(c, `is ${Math.round(vw - vr.right)} px from the right edge (needs ${rules.edge})`);
      }
    }
    if (c.fixed && !clippedByScroller(el, vr)) {
      if (vr.top < rules.edge - 0.5) add(c, `is ${Math.round(vr.top)} px from the top edge (needs ${rules.edge})`);
      if (vh - vr.bottom < rules.edge - 0.5) add(c, `is ${Math.round(vh - vr.bottom)} px from the bottom edge (needs ${rules.edge})`);
    }
  }

  // Neighbours: overlap and the 12 px gap, between controls in the same layer. Controls in different layers (the
  // page and a fixed bar, a sheet's rows and its own sticky pinned step) are compared only by the covering check
  // below, because one scrolls under the other by design.
  for (let a = 0; a < info.length; a++) {
    for (let b = a + 1; b < info.length; b++) {
      const A = info[a], B = info[b];
      if (A.fixed !== B.fixed) continue;
      if (A.el.labels && [...A.el.labels].some((l) => l.contains(B.el))) continue;
      if (B.el.labels && [...B.el.labels].some((l) => l.contains(A.el))) continue;
      const ra = A.fixed ? A.vr : A.r, rb = B.fixed ? B.vr : B.r;
      const ox = Math.min(ra.right, rb.right) - Math.max(ra.left, rb.left);
      const oy = Math.min(ra.bottom, rb.bottom) - Math.max(ra.top, rb.top);
      if (ox > 0.5 && oy > 0.5) { add(A, `overlaps ${B.name}`); continue; }
      if (oy > 0.5) { const g = Math.max(rb.left - ra.right, ra.left - rb.right); if (g < rules.gap - 0.5) add(A, `is ${Math.round(g)} px from ${B.name} (needs ${rules.gap})`); }
      else if (ox > 0.5) { const g = Math.max(rb.top - ra.bottom, ra.top - rb.bottom); if (g < rules.gap - 0.5) add(A, `is ${Math.round(g)} px from ${B.name} (needs ${rules.gap})`); }
    }
  }

  // Covering: scroll each control into view and check that it is the top element at its centre.
  for (const c of info) {
    c.el.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'instant' });
    const r = c.el.getBoundingClientRect();
    const x = Math.min(Math.max(r.left + r.width / 2, 0), vw - 1), y = Math.min(Math.max(r.top + r.height / 2, 0), vh - 1);
    const hit = document.elementFromPoint(x, y);
    if (hit && hit !== c.el && !c.el.contains(hit) && !hit.contains(c.el)) {
      const label = hit.closest('label');
      if (!(label && label.contains(c.el))) add(c, `is covered by ${name(hit)}`);
    }
  }
  // Unfilled string slots: "{language}" left in the text on screen, or in a label a screen reader reads.
  const SLOT = /\{[a-zA-Z_]+\}/g;
  const seenSlot = new Set();
  for (const m of (document.body.innerText || '').matchAll(SLOT)) {
    if (!seenSlot.has(m[0])) { seenSlot.add(m[0]); add(null, `shows the unfilled slot "${m[0]}"`); }
  }
  for (const el of document.querySelectorAll('[aria-label], [placeholder], [title], img[alt], input[value]')) {
    if (ignored(el)) continue;
    const r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1) continue;
    const c = info.find((x) => x.el === el) ?? null;
    for (const attr of ['aria-label', 'placeholder', 'title', 'alt', 'value']) {
      for (const m of (el.getAttribute(attr) || '').matchAll(SLOT)) add(c ?? { i: null, name: name(el) }, `shows the unfilled slot "${m[0]}"`);
    }
  }
  // Bottom bars: a list row must never show in a gap between two bars pinned to the bottom (a sticky add bar over a
  // fixed tab bar), at any scroll position, and at the end of the scroll the last row ends above the bars.
  const ROW = 'li, [role=listitem], [role=row]';
  const rows = [...document.querySelectorAll(ROW)].filter((r) => !ignored(r) && !r.closest('[inert]'));
  if (rows.length) {
    // Bars are wide fixed elements, or sticky ones held by a bottom offset; found once, measured at each step.
    const candidates = [];
    for (const el of document.body.querySelectorAll('*')) {
      const st = getComputedStyle(el);
      if (st.position !== 'fixed' && !(st.position === 'sticky' && st.bottom !== 'auto')) continue;
      if (ignored(el) || el.closest('[inert]') || el.closest(ROW) || candidates.some((c) => c.contains(el))) continue;
      candidates.push(el);
    }
    const bottomBars = () => candidates
      .map((el) => ({ el, r: el.getBoundingClientRect() }))
      .filter(({ el, r }) => r.width >= vw * 0.5 && r.height >= 1 && r.top >= vh * 0.5 && r.top < vh
        && (!el.checkVisibility || el.checkVisibility({ opacityProperty: true, visibilityProperty: true })))
      .sort((a, b) => a.r.top - b.r.top);
    const scrollParent = (el) => {
      for (let e = el.parentElement; e && e !== document.body && e !== document.documentElement; e = e.parentElement) {
        const st = getComputedStyle(e);
        if (/(auto|scroll)/.test(st.overflowY) && e.scrollHeight > e.clientHeight + 1) return e;
      }
      return null;
    };
    const groups = new Map();
    for (const r of rows) { const k = scrollParent(r); if (!groups.has(k)) groups.set(k, []); groups.get(k).push(r); }
    for (const [box, group] of groups) {
      const max = box ? box.scrollHeight - box.clientHeight : Math.max(0, document.documentElement.scrollHeight - vh);
      const start = box ? box.scrollTop : 0;
      const to = (y) => { if (box) box.scrollTop = y; else window.scrollTo(0, y); };
      const told = new Set();
      for (let y = 0; ; y = Math.min(y + 4, max)) {
        to(y);
        const bars = bottomBars();
        for (let k = 0; k + 1 < bars.length; k++) {
          const a = bars[k], b = bars[k + 1];
          const gap = b.r.top - a.r.bottom;
          const left = Math.max(a.r.left, b.r.left, 0), right = Math.min(a.r.right, b.r.right, vw);
          if (gap <= 0.5 || right - left < 1) continue;
          const key = `${k}`;
          if (told.has(key)) continue;
          seen: for (let py = a.r.bottom + 0.5; py < b.r.top; py += 2) {
            for (const f of [0.1, 0.5, 0.9]) {
              const hit = document.elementFromPoint(left + (right - left) * f, py);
              const row = hit && hit.closest(ROW);
              if (row && group.includes(row)) {
                told.add(key);
                add(null, `a list row shows in the ${Math.round(gap)} px gap between ${name(a.el)} and ${name(b.el)} (scrolled to ${y} px)`);
                break seen;
              }
            }
          }
        }
        if (y >= max) break;
      }
      // At the end of the scroll: the last row that shows ends above the top bar.
      const bars = bottomBars();
      const last = [...group].reverse().find((r) => r.getBoundingClientRect().height >= 1);
      if (bars.length && last) {
        const under = last.getBoundingClientRect().bottom - bars[0].r.top;
        if (under > 0.5) add(null, `the last list row ends ${Math.round(under)} px under ${name(bars[0].el)} at the end of the scroll`);
      }
      if (box) box.scrollTop = start;
    }
  }
  window.scrollTo(sx, sy);
  return out;
}

main().catch((e) => setupError(e.message));
