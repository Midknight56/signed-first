// Pictures of every web screen and state, at phone and desktop size, from the routes in layout.routes.json.
// Build first (npm run build), then from web/: node tests/capture/capture.mjs [outDir] [route name filter]
// Headless, muted. Uses the test model (?fake=1). Port 4183 (lane B uses 4180 to 4189).
import { chromium } from '@playwright/test';
import { spawn } from 'node:child_process';
import { mkdirSync, readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';

holdIfGameUp('capture'); // opens a browser: not while a game is up (exit 3)

const root = fileURLToPath(new URL('../../../', import.meta.url));
const cfg = JSON.parse(readFileSync(path.join(root, 'layout.routes.json'), 'utf8'));
const outDir = process.argv[2] ? path.resolve(process.argv[2]) : path.join(root, 'docs/web-screens');
const filter = process.argv[3] ? new RegExp(process.argv[3]) : null;
const PORT = 4183;
const base = `http://127.0.0.1:${PORT}`;
const sizes = [
  { name: 'phone', width: 390, height: 844 },
  { name: 'desktop', width: 1280, height: 800 },
];
const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');

const vite = path.join(root, 'web/node_modules/vite/bin/vite.js');
const server = spawn(process.execPath, [vite, 'preview', '--host', '127.0.0.1', '--port', String(PORT), '--strictPort'], { cwd: path.join(root, 'web'), windowsHide: true, stdio: 'ignore' });
const stop = () => { try { server.kill(); } catch { /* gone */ } };

async function waitUp() {
  for (let i = 0; i < 60; i++) {
    try { if ((await fetch(base)).ok) return; } catch { /* not yet */ }
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error('preview did not start');
}

async function runStep(page, s) {
  if (s.click) await page.click(s.click);
  else if (s.fill) await page.fill(s.fill[0], s.fill[1]);
  else if (s.press) await page.keyboard.press(s.press);
  else if (s.waitFor) await page.waitForSelector(s.waitFor, { timeout: 15000 });
  else if (s.wait) await page.waitForTimeout(s.wait);
  else if (s.eval) await page.evaluate(s.eval);
}

let failed = 0;
let shots = 0;
try {
  await waitUp();
  const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
  for (const size of sizes) {
    mkdirSync(path.join(outDir, size.name), { recursive: true });
    for (const route of cfg.routes) {
      if (filter && !filter.test(route.name)) continue;
      const ctx = await browser.newContext({ viewport: { width: size.width, height: size.height }, deviceScaleFactor: 2, reducedMotion: 'reduce' });
      const page = await ctx.newPage();
      try {
        await page.goto(base + route.path);
        await page.waitForSelector(cfg.waitFor ?? 'body', { timeout: 15000 });
        for (const s of route.steps ?? []) await runStep(page, s);
        await page.evaluate(() => document.fonts?.ready);
        // A full page picture: the phone nav bar goes to the page bottom instead of the middle.
        await page.addStyleTag({ content: '.shell{position:relative} @media (max-width:899px){.nav{position:absolute!important}}' });
        await page.waitForTimeout(250);
        await page.screenshot({ path: path.join(outDir, size.name, `${slug(route.name)}.png`), fullPage: !route.name.includes('sheet') && !route.name.includes('prompt') && !route.name.includes('confirm') && !route.name.includes('menu') });
        shots++;
      } catch (e) {
        failed++;
        console.log(`could not capture ${route.name} @ ${size.name}: ${String(e.message).split('\n')[0]}`);
      }
      await ctx.close();
    }
  }
  await browser.close();
} finally {
  stop();
}
console.log(`captured ${shots} pictures into ${outDir}${failed ? `, ${failed} failed` : ''}`);
process.exit(failed ? 1 : 0);
