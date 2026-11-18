// Spec 9.6 Fit (web): every route of layout.routes.json at 320 x 568 and at 360 x 640, both with the text 1.3 times
// larger (the Android FitTest font scale), through the same measure as layout_gate (48 x 48, 8 inside, 16 from the
// edge, 12 between, no overlap, no cut text). The six normal sizes stay in layout_gate. A failure names the route, the
// size and the control.
//   npm --prefix web run build:test && node tools/dev/fit.mjs
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { spawnSync } from 'node:child_process';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const cfg = JSON.parse(readFileSync(resolve(root, 'layout.routes.json'), 'utf8'));

// Every type size token times 1.3, set on the root after the route's own steps.
const bigText = "(()=>{const r=document.documentElement,s=getComputedStyle(r);for(const n of ['--fs-xs','--fs-s','--fs-body','--fs-h3','--fs-amount','--fs-h2','--fs-bar','--fs-h1','--fs-total','--fs-stamp','--fs-big']){const v=parseFloat(s.getPropertyValue(n));if(v)r.style.setProperty(n,Math.round(v*1.3)+'px')}})()";

// Its own port: another worktree's preview server on the layout gate's 4180 would be measured instead of this build.
const port = Number(process.env.FIT_PORT ?? 4187);
const fit = {
  ...cfg,
  serve: { ...cfg.serve, command: cfg.serve.command.replace(/--port \d+/, `--port ${port}`), url: cfg.serve.url.replace(/:\d+$/, `:${port}`) },
  outDir: 'test-results/fit',
  sizes: [
    { name: 'narrow 320, text 1.3', width: 320, height: 568, mobile: true },
    { name: 'small Android, text 1.3', width: 360, height: 640, mobile: true },
  ],
  routes: cfg.routes.map((r) => ({ ...r, steps: [...(r.steps ?? []), { eval: bigText }, { wait: 150 }] })),
};
mkdirSync(resolve(root, 'test-results'), { recursive: true });
const file = resolve(root, 'test-results', 'fit.routes.json');
writeFileSync(file, JSON.stringify(fit, null, 2));
// --keyboard-only skips the 1.3 text pass (used to prove the keyboard pass alone can fail).
const keyboardOnly = process.argv.includes('--keyboard-only');
const passArgs = process.argv.slice(2).filter((x) => x !== '--keyboard-only');
if (!keyboardOnly) {
  const run = spawnSync(process.execPath, [resolve(root, 'tools/gates/layout_gate.mjs'), '--routes', file, ...passArgs], { cwd: root, stdio: 'inherit' });
  if (run.status !== 0) process.exit(run.status ?? 1);
}

// The keyboard stand in (lead, 18 Nov): a phone keyboard shrinks the visible page to about 360 x 320. On the form
// routes the focused field must be fully in view and not under a fixed bar, and the main button, scrolled to, must be
// in view and not covered. Headless, its own preview port, the server stopped by its own id.
const KEYBOARD = [
  { route: 'ask', field: 'textarea', button: 'Draft the extra' },
  { route: 'card details sheet', field: null, button: 'These details are right' },
  { route: 'sign', field: '.page input:not([type=checkbox]), main input:not([type=checkbox])', button: 'Sign' },
];
const { createRequire } = await import('node:module');
const { pathToFileURL } = await import('node:url');
const req = createRequire(resolve(root, 'web', 'package.json'));
const pw = await import(pathToFileURL(req.resolve('playwright')).href);
const chromium = pw.chromium ?? pw.default.chromium;
const kport = port + 1;
// vite started directly (no npm, no shell) so stopping this one process stops the server.
const server = (await import('node:child_process')).spawn(process.execPath, [resolve(root, 'web/node_modules/vite/bin/vite.js'), 'preview', '--outDir', 'dist-test', '--host', '127.0.0.1', '--port', String(kport), '--strictPort'], { cwd: resolve(root, 'web'), stdio: 'ignore' });
const base = `http://127.0.0.1:${kport}`;
let up = false;
for (let i = 0; i < 60 && !up; i++) { try { up = (await fetch(base)).ok; } catch { await new Promise((r) => setTimeout(r, 500)); } }
const faults = [];
const browser = await chromium.launch({ args: ['--mute-audio'] });
try {
  for (const k of KEYBOARD) {
    const r = cfg.routes.find((x) => x.name === k.route);
    if (!r) { faults.push(`${k.route}: no such route in layout.routes.json`); continue; }
    const page = await browser.newPage({ viewport: { width: 360, height: 320 }, isMobile: true, hasTouch: true });
    try {
    await page.goto(base + r.path);
    await page.waitForSelector(cfg.waitFor ?? '#app > *');
    for (const st of r.steps ?? []) {
      if (st.click) await page.locator(st.click).click();
      else if (st.fill) await page.locator(st.fill[0]).first().fill(st.fill[1]);
      else if (st.waitFor) await page.waitForSelector(st.waitFor);
      else if (st.wait) await page.waitForTimeout(st.wait);
      else if (st.eval) await page.evaluate(st.eval);
    }
    await page.waitForTimeout(300);
    const seen = async (loc, what) => {
      await loc.scrollIntoViewIfNeeded();
      const res = await loc.evaluate((el) => {
        const b = el.getBoundingClientRect();
        const inView = b.top >= 0 && b.left >= 0 && b.bottom <= innerHeight && b.right <= innerWidth;
        const hit = document.elementFromPoint(b.left + b.width / 2, b.top + Math.min(b.height / 2, 20));
        return { inView, covered: !(hit && (hit === el || el.contains(hit) || hit.contains(el))), by: hit ? (hit.className || hit.tagName) : 'nothing', b: [b.top, b.bottom].map(Math.round) };
      });
      if (!res.inView) faults.push(`${k.route} @ 360x320: ${what} is not fully in view (top ${res.b[0]}, bottom ${res.b[1]})`);
      else if (res.covered) faults.push(`${k.route} @ 360x320: ${what} is covered by ${res.by}`);
    };
    if (k.field) { const f = page.locator(k.field).first(); await f.focus(); await seen(f, 'the focused field'); }
    await seen(page.getByRole('button', { name: k.button, exact: true }).last(), `button "${k.button}"`);
    } catch (e) {
      faults.push(k.route + ' @ 360x320: the route could not run: ' + String(e.message ?? e).split(String.fromCharCode(10))[0]);
    }
    await page.close();
  }
} finally {
  await browser.close();
  server.kill();
}
if (faults.length) { console.log(`keyboard: FAIL (${faults.length})` + String.fromCharCode(10) + faults.map((f) => "  " + f).join(String.fromCharCode(10))); process.exit(1); }
console.log(`keyboard: PASS (${KEYBOARD.length} form routes at 360 x 320)`);
