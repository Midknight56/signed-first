// layout_gate: opens every route of a web app in headless Chromium at phone sizes from five years back and at a
// desktop size, and measures every button and control:
//   - text and icon inside the control with 8 px padding, and no text cut off
//   - 16 px from the screen edge (left and right; top and bottom too for fixed bars)
//   - 12 px or more between neighbouring controls, and no two controls overlapping
//   - nothing past the screen edge, no sideways page scroll, no control covered by another element
// It fails naming the route, the size and the control, and saves a picture of each failing screen.
//
// Routes: `layout.routes.json` at the app root (the app lane fills it). See tools/gates/README.md.
// Usage: node tools/gates/layout_gate.mjs [--root <app>] [--routes <file>] [--only <route name>]
//        [--min-free-gb 8] [--wait-mem <minutes, default 10>]
// Exit: 0 pass, 1 fail, 2 setup error, 3 not run (a game is up, or free memory under the floor).
// Headless only. Audio muted. Starts and stops its own preview server when the routes file names one.
import { readFileSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { join, resolve, isAbsolute } from 'node:path';
import { createRequire } from 'node:module';
import { spawn, execFileSync } from 'node:child_process';
import { freemem } from 'node:os';
import { holdIfGameUp } from './_common.mjs';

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
  if (!existsSync(routesFile)) return setupError(`no routes file at ${routesFile} (the app lane fills layout.routes.json)`);
  const cfg = JSON.parse(readFileSync(routesFile, 'utf8'));
  const routes = (cfg.routes ?? []).filter((r) => !flags.only || r.name === flags.only);
  if (routes.length === 0) return setupError('the routes file lists no routes');
  const sizes = cfg.sizes ?? DEFAULT_SIZES;
  const outDir = resolve(root, cfg.outDir ?? 'test-results/layout');

  // Memory floor: a browser test starts only with this much free memory (8 GB by default).
  const floorGb = Number(flags['min-free-gb'] ?? cfg.minFreeGb ?? 8);
  const waitMin = Number(flags['wait-mem'] ?? 10);
  const deadline = Date.now() + waitMin * 60_000;
  while (freemem() / 2 ** 30 < floorGb) {
    if (Date.now() >= deadline) {
      console.log(`layout_gate: NOT RUN: free memory ${(freemem() / 2 ** 30).toFixed(1)} GB is under the ${floorGb} GB floor`);
      process.exitCode = 3;
      return;
    }
    console.log(`layout_gate: waiting for memory (${(freemem() / 2 ** 30).toFixed(1)} GB free, need ${floorGb} GB)`);
    await new Promise((r) => setTimeout(r, 15_000));
  }

  // Playwright comes from the app's web folder (pinned there), or the folder the routes file names.
  const from = process.env.LAYOUT_PLAYWRIGHT_FROM ?? cfg.playwrightFrom ?? 'web';
  const fromDir = isAbsolute(from) ? from : join(root, from);
  let chromium;
  try {
    chromium = createRequire(join(fromDir, 'package.json'))('@playwright/test').chromium;
  } catch (e) {
    return setupError(`@playwright/test not found from ${fromDir} (add "@playwright/test": "1.65.1" to its devDependencies and run npm install; then "npx playwright install --only-shell chromium")`);
  }

  let server = null;
  const baseUrl = (cfg.serve?.url ?? cfg.baseUrl ?? '').replace(/\/$/, '');
  if (!baseUrl) return setupError('the routes file needs "baseUrl" or "serve": {"command", "url"}');
  try {
    if (cfg.serve?.command) server = await startServer(cfg.serve.command, baseUrl, resolve(root, cfg.serve.cwd ?? '.'));
    const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
    const problems = [];
    let screens = 0;
    try {
      for (const size of sizes) {
        const context = await browser.newContext({
          viewport: { width: size.width, height: size.height },
          isMobile: !!size.mobile, hasTouch: !!size.mobile, deviceScaleFactor: 1, reducedMotion: 'reduce',
        });
        for (const route of routes) {
          const page = await context.newPage();
          screens++;
          const where = `${route.name} @ ${size.name} ${size.width}x${size.height}`;
          try {
            await page.goto(baseUrl + route.path, { waitUntil: 'load', timeout: 30_000 });
            if (route.waitFor ?? cfg.waitFor) await page.waitForSelector(route.waitFor ?? cfg.waitFor, { timeout: 15_000 });
            for (const step of route.steps ?? []) await runStep(page, step);
            await page.evaluate(() => document.fonts?.ready);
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
          } catch (e) {
            problems.push(`${where}: could not measure (${String(e.message).split('\n')[0]})`);
          } finally {
            await page.close();
          }
        }
        await context.close();
      }
    } finally {
      await browser.close();
    }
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

async function runStep(page, step) {
  if (step.click) await page.click(step.click);
  else if (step.fill) await page.fill(step.fill[0], step.fill[1]);
  else if (step.press) await page.keyboard.press(step.press);
  else if (step.waitFor) await page.waitForSelector(step.waitFor, { timeout: 15_000 });
  else if (step.wait) await page.waitForTimeout(step.wait);
  else if (step.eval) await page.evaluate(step.eval);
}

async function startServer(command, url, cwd) {
  const child = spawn(command, { cwd, shell: true, windowsHide: true, stdio: 'ignore' });
  const until = Date.now() + 90_000;
  while (Date.now() < until) {
    if (child.exitCode !== null) throw new Error(`server command exited with ${child.exitCode}: ${command}`);
    try { const r = await fetch(url); if (r.status < 500) return child; } catch { /* not up yet */ }
    await new Promise((r) => setTimeout(r, 500));
  }
  stopServer(child);
  throw new Error(`server did not answer at ${url} within 90 s`);
}

function stopServer(child) {
  if (child.exitCode !== null) return;
  if (process.platform === 'win32') {
    try { execFileSync('taskkill', ['/pid', String(child.pid), '/T', '/F'], { stdio: 'ignore' }); } catch { /* already gone */ }
  } else {
    child.kill('SIGTERM');
  }
}

const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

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

  // Neighbours: overlap and the 12 px gap. Controls in a fixed bar and controls in the page are compared only
  // by the covering check below, because the page scrolls under the bar.
  for (let a = 0; a < info.length; a++) {
    for (let b = a + 1; b < info.length; b++) {
      const A = info[a], B = info[b];
      if (!!A.fixed !== !!B.fixed) continue;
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
  window.scrollTo(sx, sy);
  return out;
}

main().catch((e) => setupError(e.message));
