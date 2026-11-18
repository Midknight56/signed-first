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
const run = spawnSync(process.execPath, [resolve(root, 'tools/gates/layout_gate.mjs'), '--routes', file, ...process.argv.slice(2)], { cwd: root, stdio: 'inherit' });
process.exit(run.status ?? 1);
