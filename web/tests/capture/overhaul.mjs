// Pictures for the redesign (24 Nov 2026): each of the five board screens (Home, Job, Price card, Sign, Signed) from the
// real web app beside the board's own frame, light and dark at 390 x 844, and 320 x 568 with text at 200% (each
// element's text size doubled, as reach-320.mjs does, then the board's width cap on large numerals and the title). Builds nothing: run npm run build:test first.
// Usage, from web/: node tests/capture/overhaul.mjs <board .dc.html file> <out folder>
// Writes <out>/web-<screen>-<variant>.png (board left, app right) with python and Pillow, and keeps the raw shots in
// <out>/raw/. Headless and muted; its own preview server on port 4191, stopped at the end.
import { chromium } from '@playwright/test';
import { spawn, execFileSync } from 'node:child_process';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath, pathToFileURL } from 'node:url';
import path from 'node:path';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';

holdIfGameUp('overhaul pictures');
const [boardFile, outArg] = process.argv.slice(2);
if (!boardFile || !outArg) { console.error('usage: node tests/capture/overhaul.mjs <board .dc.html> <out folder>'); process.exit(2); }
const root = fileURLToPath(new URL('../../../', import.meta.url));
const out = path.resolve(outArg);
const raw = path.join(out, 'raw');
mkdirSync(raw, { recursive: true });
const cfg = JSON.parse(readFileSync(path.join(root, 'layout.routes.json'), 'utf8'));
const steps = (name) => cfg.routes.find((r) => r.name === name);
const PORT = 4191;
const base = `http://127.0.0.1:${PORT}`;

const signRoute = steps('sign');
const SCREENS = [
  { key: 'home', board: '01 Home', route: steps('home') },
  { key: 'job', board: '02 Job', route: steps('job') },
  { key: 'card', board: '03 Price card', route: steps('card E1') },
  // The board shows the box ticked and the name in, with no signature yet: Sign is off.
  { key: 'sign', board: '04 Sign', route: { path: signRoute.path, steps: [...signRoute.steps, { click: 'role=checkbox[name="The work has not started."]' }] } },
  { key: 'signed', board: '05 Signed', route: steps('signed') },
];
const VARIANTS = [
  { key: '390-light', w: 390, h: 844, scheme: 'light', text: 1 },
  { key: '390-dark', w: 390, h: 844, scheme: 'dark', text: 1 },
  { key: '320-text200-light', w: 320, h: 568, scheme: 'light', text: 2 },
  { key: '320-text200-dark', w: 320, h: 568, scheme: 'dark', text: 2 },
];

function bigText(scale) {
  const els = [...document.querySelectorAll('body *')];
  const sizes = els.map((el) => parseFloat(getComputedStyle(el).fontSize));
  els.forEach((el, i) => { if (sizes[i]) el.style.setProperty('font-size', `${sizes[i] * scale}px`, 'important'); });
  // The board caps large numerals and the title at a share of the screen width after the text grows (min(size, 14cqw)).
  const caps = [['.big', 0.14], ['.grand', 0.12], ['.pagetitle', 0.15]];
  for (const [sel, share] of caps) for (const el of document.querySelectorAll(sel)) {
    const px = Math.min(parseFloat(el.style.fontSize), innerWidth * share);
    el.style.setProperty('font-size', `${px}px`, 'important');
    for (const c of el.querySelectorAll('*')) c.style.setProperty('font-size', `${px}px`, 'important');
  }
}

async function runStep(page, s) {
  if (s.click) await page.click(s.click);
  else if (s.fill) await page.fill(s.fill[0], s.fill[1]);
  else if (s.press) await page.keyboard.press(s.press);
  else if (s.waitFor) await page.waitForSelector(s.waitFor, { timeout: 15000 });
  else if (s.wait) await page.waitForTimeout(s.wait);
  else if (s.eval) await page.evaluate(s.eval);
}

const vite = path.join(root, 'web/node_modules/vite/bin/vite.js');
const server = spawn(process.execPath, [vite, 'preview', '--outDir', 'dist-test', '--host', '127.0.0.1', '--port', String(PORT), '--strictPort'], { cwd: path.join(root, 'web'), windowsHide: true, stdio: 'ignore' });
let failed = 0;
try {
  for (let i = 0; ; i++) {
    try { if ((await fetch(base)).ok) break; } catch { /* not yet */ }
    if (i > 60) throw new Error('preview did not start');
    await new Promise((r) => setTimeout(r, 500));
  }
  const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });

  // The board: one frame per screen and variant, in the order of its rows (390 light, 390 dark, 320 light, 320 dark).
  const bctx = await browser.newContext({ viewport: { width: 1800, height: 1200 }, deviceScaleFactor: 2 });
  const bpage = await bctx.newPage();
  await bpage.goto(pathToFileURL(path.resolve(boardFile)).href);
  await bpage.waitForSelector('[data-screen-label]', { timeout: 30000 });
  await bpage.evaluate(() => document.fonts?.ready);
  await bpage.waitForTimeout(1500);
  const rows = await bpage.$$('[data-fit-row]');
  for (const [ri, row] of rows.entries()) {
    const v = VARIANTS[ri];
    if (!v) break;
    for (const s of SCREENS) {
      const frame = await row.$(`[data-screen-label="${s.board}"]`);
      if (!frame) { failed++; console.log(`board: no ${s.board} in row ${ri}`); continue; }
      await frame.screenshot({ path: path.join(raw, `board-${s.key}-${v.key}.png`) });
    }
  }
  await bctx.close();

  for (const v of VARIANTS) {
    for (const s of SCREENS) {
      const ctx = await browser.newContext({ viewport: { width: v.w, height: v.h }, deviceScaleFactor: 2, colorScheme: v.scheme, reducedMotion: 'reduce' });
      const page = await ctx.newPage();
      try {
        await page.goto(base + s.route.path);
        await page.waitForSelector(cfg.waitFor ?? 'body', { timeout: 15000 });
        for (const st of s.route.steps ?? []) await runStep(page, st);
        await page.evaluate(() => document.fonts?.ready);
        if (v.text !== 1) await page.evaluate(bigText, v.text);
        // A full page picture: the tab bar and a pinned bottom bar go to the page end, as on the board's tall frame.
        await page.addStyleTag({ content: '.shell{flex-direction:column} .nav{position:static!important;order:1} .main{padding-bottom:0!important} .dock{position:static!important} .bottombar{position:static!important;margin:0 -16px -16px!important}' });
        await page.evaluate(() => scrollTo(0, 0));
        await page.waitForTimeout(400);
        await page.screenshot({ path: path.join(raw, `app-${s.key}-${v.key}.png`), fullPage: true });
      } catch (e) {
        failed++;
        console.log(`could not capture ${s.key} @ ${v.key}: ${String(e.message).split('\n')[0]}`);
      }
      await ctx.close();
    }
  }
  await browser.close();
} finally {
  try { server.kill(); } catch { /* gone */ }
}

// Board left, app right, each scaled to the same width, on one sheet.
const py = `
import sys, os
from PIL import Image, ImageDraw
raw, out = sys.argv[1], sys.argv[2]
for name in sorted(os.listdir(raw)):
    if not name.startswith('app-'): continue
    key = name[4:-4]
    b = os.path.join(raw, 'board-' + key + '.png')
    if not os.path.exists(b): continue
    A, B = Image.open(os.path.join(raw, name)).convert('RGB'), Image.open(b).convert('RGB')
    w = max(A.width, B.width)
    A = A.resize((w, round(A.height * w / A.width))) if A.width != w else A
    B = B.resize((w, round(B.height * w / B.width))) if B.width != w else B
    pad, head = 40, 70
    sheet = Image.new('RGB', (w * 2 + pad * 3, max(A.height, B.height) + head + pad), (233, 228, 216))
    d = ImageDraw.Draw(sheet)
    d.text((pad, 24), 'Board: ' + key, fill=(22, 50, 79))
    d.text((w + pad * 2, 24), 'Web app: ' + key, fill=(22, 50, 79))
    sheet.paste(B, (pad, head)); sheet.paste(A, (w + pad * 2, head))
    sheet.save(os.path.join(out, 'web-' + key + '.png'), optimize=True)
    print('web-' + key + '.png')
`;
const pyFile = path.join(raw, 'compose.py');
writeFileSync(pyFile, py);
const python = process.env.PYTHON || (process.platform === 'win32' ? 'python' : 'python3');
console.log(execFileSync(python, [pyFile, raw, out], { encoding: 'utf8' }).trim());
console.log(failed ? `${failed} failed` : 'all captured');
process.exit(failed ? 1 : 0);
