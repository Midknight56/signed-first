// prod_guard: the web build made for judges can never ship the test model, and never builds without its Firebase keys.
// Three builds with the app's own vite, into a temp folder (never web/dist, so a stand-in key build cannot be deployed):
//   1. production with no VITE_ value set: must exit non-zero (the kit's requireKeys plugin in vite.config);
//   2. production with stand-in values for prodGuard.keys: must exit 0 and hold none of prodGuard.markers;
//   3. the app's test mode (prodGuard.testMode): must hold a marker. This control proves the markers are real.
// Config (kit.gates.json): "prodGuard": { "keys": [...], "testMode": "e2e", "markers": ["text only the test model has"] }.
// Usage: node tools/gates/prod_guard.mjs [--root <app>]
import { spawnSync } from 'node:child_process';
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { loadConfig, finish } from './_common.mjs';

function listFiles(dir) {
  if (!existsSync(dir)) return [];
  return readdirSync(dir).flatMap((f) => {
    const p = join(dir, f);
    return statSync(p).isDirectory() ? listFiles(p) : [p];
  });
}

/** Runs the three builds. Returns the lines to print and the failures, each a sentence. */
export function runProdGuard(root, cfg) {
  const lines = [];
  const fails = [];
  const web = join(root, 'web');
  const vite = join(web, 'node_modules', 'vite', 'bin', 'vite.js');
  if (!cfg || !Array.isArray(cfg.keys) || !cfg.testMode || !Array.isArray(cfg.markers) || !cfg.markers.length) {
    return { lines, fails: ['prodGuard in kit.gates.json needs keys, testMode and markers'] };
  }
  if (!existsSync(vite)) return { lines, fails: [`no vite at ${vite} (run npm ci in web first)`] };
  const clean = Object.fromEntries(Object.entries(process.env).filter(([k]) => !k.startsWith('VITE_')));
  const tmp = mkdtempSync(join(tmpdir(), 'kit-prodguard-'));
  const build = (mode, env, name) => {
    const out = join(tmp, name);
    const r = spawnSync(process.execPath, [vite, 'build', '--mode', mode, '--outDir', out, '--emptyOutDir'], { cwd: web, env, encoding: 'utf8', windowsHide: true });
    const hits = [];
    for (const f of listFiles(out)) {
      if (!/\.(js|mjs|cjs|html)$/.test(f)) continue;
      const text = readFileSync(f, 'utf8');
      for (const m of cfg.markers) if (text.includes(m)) hits.push(`"${m}" in ${f.slice(out.length + 1).replace(/\\/g, '/')}`);
    }
    return { code: r.status, hits, text: `${r.stdout ?? ''}${r.stderr ?? ''}` };
  };
  try {
    const none = build('production', clean, 'nokeys');
    if (none.code === 0) fails.push('a production build with no Firebase key exited 0 (add the kit requireKeys plugin to vite.config)');
    else lines.push(`1. production build with no key: exit ${none.code} (${(/production build stopped: [^\n]*/.exec(none.text) ?? ['no reason printed'])[0]})`);

    const stand = Object.fromEntries(cfg.keys.map((k) => [k, 'stand-in']));
    const withKeys = build('production', { ...clean, ...stand }, 'keys');
    if (withKeys.code !== 0) fails.push(`a production build with stand-in keys failed: ${withKeys.text.trim().split('\n').slice(-2).join(' / ')}`);
    else if (withKeys.hits.length) fails.push(`the production build holds the test model (${withKeys.hits.join(', ')})`);
    else lines.push('2. production build with stand-in keys: exit 0, no test model');

    const test = build(cfg.testMode, clean, 'test');
    if (test.code !== 0) fails.push(`control: the ${cfg.testMode} build failed: ${test.text.trim().split('\n').slice(-2).join(' / ')}`);
    else if (!test.hits.length) fails.push(`control: the ${cfg.testMode} build holds none of the markers, so they prove nothing`);
    else lines.push(`3. control: the ${cfg.testMode} build holds the test model (${test.hits[0]})`);
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
  return { lines, fails };
}

if (resolve(process.argv[1] ?? '') === fileURLToPath(import.meta.url)) {
  const { root, config } = loadConfig();
  const { lines, fails } = runProdGuard(root, config.prodGuard);
  for (const l of lines) console.log(l);
  finish('prod_guard', fails, '3 builds');
}
