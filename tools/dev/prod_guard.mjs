// Proves the test model can never reach judges (lead, 18 Nov):
//   1. a production build with no Firebase key exits non-zero (vite.config.ts requireKeys);
//   2. a production build with keys holds no test model code, while a --mode test build does (the control).
// Builds go to test-results/, never to web/dist, so a build with stand-in keys cannot be deployed by mistake.
//   node tools/dev/prod_guard.mjs
import { spawnSync } from 'node:child_process';
import { readdirSync, rmSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');
const web = resolve(root, 'web');
const KEYS = ['VITE_FIREBASE_API_KEY', 'VITE_FIREBASE_APP_ID', 'VITE_FIREBASE_AUTH_DOMAIN', 'VITE_FIREBASE_PROJECT_ID', 'VITE_RECAPTCHA_ENTERPRISE_SITE_KEY'];
const clean = Object.fromEntries(Object.entries(process.env).filter(([k]) => !k.startsWith('VITE_')));
const fails = [];

function build(mode, env, out) {
  const dir = resolve(root, 'test-results', out);
  const r = spawnSync(process.execPath, [resolve(web, 'node_modules/vite/bin/vite.js'), 'build', '--mode', mode, '--outDir', dir, '--emptyOutDir'], { cwd: web, env, encoding: 'utf8' });
  return { code: r.status, out: (r.stdout ?? '') + (r.stderr ?? ''), dir };
}
const hasFake = (dir) => readdirSync(resolve(dir, 'assets')).some((f) => /fakeWorld/.test(f));

const noKeys = build('production', clean, 'prod-guard-nokeys');
if (noKeys.code === 0) fails.push('1. a production build with no Firebase key exited 0');
else console.log(`1. production build with no key: exit ${noKeys.code} (${(/production build stopped: [^\n]*/.exec(noKeys.out) ?? ['no reason printed'])[0]})`);

const stand = Object.fromEntries(KEYS.map((k) => [k, 'stand-in']));
const withKeys = build('production', { ...clean, ...stand }, 'prod-guard-keys');
if (withKeys.code !== 0) fails.push(`2. a production build with keys failed: ${withKeys.out.slice(-300)}`);
else if (hasFake(withKeys.dir)) fails.push('2. the production build holds the test model (a fakeWorld file)');
else console.log('2. production build with keys: exit 0, no test model file');

const test = build('test', clean, 'prod-guard-test');
if (test.code !== 0 || !hasFake(test.dir)) fails.push('2. control: a --mode test build should hold the test model');
else console.log('2. control: --mode test build holds the test model');

for (const d of [noKeys.dir, withKeys.dir, test.dir]) rmSync(d, { recursive: true, force: true });
if (fails.length) { console.log('prod_guard: FAIL\n  ' + fails.join('\n  ')); process.exit(1); }
console.log('prod_guard: PASS');
