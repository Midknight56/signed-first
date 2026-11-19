// prod_guard: the web build made for judges can never ship the test model, and never builds without its Firebase keys.
// Three builds with the app's own vite, into a temp folder (never web/dist, so a stand-in key build cannot be deployed).
// Each build gets an empty temp envDir, so no .env file on this machine (a developer's .env.local with real keys)
// reaches it: the no key build sees no key, and the stand-in build sees only the stand-ins.
//   1. production with no VITE_ value set: must exit non-zero (the kit's requireKeys plugin in vite.config);
//   2. production with stand-in values for prodGuard.keys: must exit 0, hold none of prodGuard.markers, and hold no
//      VITE_ value from the app's own .env files;
//   3. the app's test mode (prodGuard.testMode): must hold a marker. This control proves the markers are real.
// Config (kit.gates.json): "prodGuard": { "keys": [...], "testMode": "e2e", "markers": ["text only the test model has"] }.
// Usage: node tools/gates/prod_guard.mjs [--root <app>]
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, statSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { loadConfig, finish } from './_common.mjs';

function listFiles(dir) {
  if (!existsSync(dir)) return [];
  return readdirSync(dir).flatMap((f) => {
    const p = join(dir, f);
    return statSync(p).isDirectory() ? listFiles(p) : [p];
  });
}

/** VITE_ values (6 characters or more) in the app's .env files, in the app root and web/. Values are never printed. */
function envValues(root) {
  const out = [];
  for (const dir of [root, join(root, 'web')]) {
    if (!existsSync(dir)) continue;
    for (const f of readdirSync(dir).filter((n) => /^\.env(\..+)?$/.test(n) && !/example|sample|template/i.test(n))) {
      for (const line of readFileSync(join(dir, f), 'utf8').split(/\r?\n/)) {
        const m = /^\s*(?:export\s+)?(VITE_\w+)\s*=\s*['"]?([^'"\s#]+)/.exec(line);
        if (m && m[2].length >= 6) out.push({ name: m[1], value: m[2], file: f });
      }
    }
  }
  return out;
}

const SOURCE_SKIP = new Set(['node_modules', 'dist', 'build', '.git', 'kit', 'test-results', 'coverage']);
/** The text of the app's web source and shared files: an env value written there too (a project id used as the app's
 *  name) is in every build by design, so finding it is not a leak. */
function sourceText(root) {
  let all = '';
  const walkDir = (dir) => {
    if (!existsSync(dir)) return;
    for (const f of readdirSync(dir)) {
      const p = join(dir, f);
      if (statSync(p).isDirectory()) { if (!SOURCE_SKIP.has(f)) walkDir(p); }
      else if (/\.(ts|tsx|js|jsx|mjs|json|html|css|txt)$/.test(f)) all += readFileSync(p, 'utf8');
    }
  };
  walkDir(join(root, 'web', 'src'));
  walkDir(join(root, 'shared'));
  return all;
}

/** Runs the three builds. Returns the lines to print and the failures, each a sentence. */
export function runProdGuard(root, cfg) {
  const lines = [];
  const fails = [];
  const web = join(root, 'web');
  const vite = join(web, 'node_modules', 'vite', 'dist', 'node', 'index.js');
  if (!cfg || !Array.isArray(cfg.keys) || !cfg.testMode || !Array.isArray(cfg.markers) || !cfg.markers.length) {
    return { lines, fails: ['prodGuard in kit.gates.json needs keys, testMode and markers'] };
  }
  if (!existsSync(vite)) return { lines, fails: [`no vite at ${vite} (run npm ci in web first)`] };
  const clean = Object.fromEntries(Object.entries(process.env).filter(([k]) => !k.startsWith('VITE_')));
  const tmp = mkdtempSync(join(tmpdir(), 'kit-prodguard-'));
  const emptyEnv = join(tmp, 'env');
  mkdirSync(emptyEnv);
  // Vite's own build(): an inline envDir wins over the app's vite.config, and the kit requireKeys plugin reads it.
  const runner = `import(${JSON.stringify(pathToFileURL(vite).href)}).then((v) => v.build({ root: process.cwd(), mode: process.argv[1], envDir: process.argv[2], logLevel: 'warn', build: { outDir: process.argv[3], emptyOutDir: true } })).catch((e) => { console.error(e && e.message ? e.message : String(e)); process.exit(1); });`;
  const build = (mode, env, name) => {
    const out = join(tmp, name);
    const r = spawnSync(process.execPath, ['--input-type=module', '-e', runner, mode, emptyEnv, out], { cwd: web, env, encoding: 'utf8', windowsHide: true });
    const hits = [];
    let all = '';
    for (const f of listFiles(out)) {
      if (!/\.(js|mjs|cjs|html)$/.test(f)) continue;
      const text = readFileSync(f, 'utf8');
      all += text;
      for (const m of cfg.markers) if (text.includes(m)) hits.push(`"${m}" in ${f.slice(out.length + 1).replace(/\\/g, '/')}`);
    }
    return { code: r.status, hits, all, text: `${r.stdout ?? ''}${r.stderr ?? ''}` };
  };
  const tail = (t) => t.trim().split('\n').slice(-2).join(' / ');
  try {
    const none = build('production', clean, 'nokeys');
    if (none.code === 0) fails.push('a production build with no Firebase key exited 0 (add the kit requireKeys plugin to vite.config)');
    else lines.push(`1. production build with no key: exit ${none.code} (${(/production build stopped: [^\n]*/.exec(none.text) ?? ['no reason printed'])[0]})`);

    const stand = Object.fromEntries(cfg.keys.map((k) => [k, 'stand-in']));
    const withKeys = build('production', { ...clean, ...stand }, 'keys');
    const source = sourceText(root);
    const leaked = envValues(root).filter((v) => withKeys.all.includes(v.value) && !source.includes(v.value)).map((v) => `${v.name} from ${v.file}`);
    if (withKeys.code !== 0) fails.push(`a production build with stand-in keys failed: ${tail(withKeys.text)}`);
    else if (withKeys.hits.length) fails.push(`the production build holds the test model (${withKeys.hits.join(', ')})`);
    else if (leaked.length) fails.push(`the stand-in key build holds values from the app's env files (${leaked.join(', ')}), so its builds are not cut off from them`);
    else lines.push("2. production build with stand-in keys: exit 0, no test model, no value from the app's env files");

    const test = build(cfg.testMode, clean, 'test');
    if (test.code !== 0) fails.push(`control: the ${cfg.testMode} build failed: ${tail(test.text)}`);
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
