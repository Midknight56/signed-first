// release_gate: the built release has no test model in it and no registered App Check debug token.
// Usage: node tools/gates/release_gate.mjs [built folder ...]   (default: "releaseScan" in kit.gates.json, else web/dist)
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { loadConfig, finish } from './_common.mjs';

const { root, config, files, flag } = loadConfig();
const targets = files.length ? files : config.releaseScan ?? ['web/dist'];
// Strings that live only in the kit's test model and test runner, and survive minifying.
const MARKERS = ['fake model: no scripted answer', 'scripted error', 'GenerateRequestsPerDayPerProjectPerModel-FreeTier', ...(config.releaseMarkers ?? [])];

const tokensFile = flag('tokens-file') ?? process.env.APPCHECK_DEBUG_TOKENS_FILE ?? join(homedir(), '.cloudflare', 'buildhybridai-appcheck-debug.local.txt');
const tokens = existsSync(tokensFile)
  ? [...readFileSync(tokensFile, 'utf8').matchAll(/\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi)].map((m) => m[0].toLowerCase())
  : [];

const problems = [];
let scanned = 0;
for (const t of targets) {
  const p = join(root, t);
  if (!existsSync(p)) { problems.push(`${t}: not built yet (nothing to check)`); continue; }
  const list = statSync(p).isDirectory() ? walkAll(t) : [t];
  for (const f of list) {
    if (!/\.(js|mjs|html|json|map|txt|css)$/i.test(f)) continue;
    scanned++;
    const text = readFileSync(join(root, f), 'utf8');
    for (const m of MARKERS) if (text.includes(m)) problems.push(`${f}: holds test model code ("${m}")`);
    const lower = text.toLowerCase();
    for (const tok of tokens) if (lower.includes(tok)) problems.push(`${f}: holds a registered App Check debug token`);
  }
}

function walkAll(rel) {
  // The shared walk() skips dist and build folders, which are what this gate reads.
  const abs = join(root, rel);
  if (!statSync(abs).isDirectory()) return [rel];
  return readdirSync(abs).flatMap((e) => walkAll(`${rel}/${e}`));
}

finish('release_gate', problems, `${scanned} built files`);
