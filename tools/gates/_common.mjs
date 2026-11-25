// Shared parts of the gates: config, file lists, and the pass or fail line.
import { readFileSync, existsSync, readdirSync, statSync } from 'node:fs';
import { join, relative, resolve, sep, dirname } from 'node:path';
import { execFileSync, spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { freemem } from 'node:os';

/** Reads `kit.gates.json` at the app root (or the folder given by --root). */
export function loadConfig(argv = process.argv.slice(2)) {
  const files = [];
  const flags = {};
  for (let i = 0; i < argv.length; i++) {
    if (argv[i].startsWith('--')) { flags[argv[i].slice(2)] = argv[i + 1]; i++; }
    else files.push(argv[i]);
  }
  const root = resolve(flags.root ?? process.cwd());
  const file = join(root, 'kit.gates.json');
  const config = existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : {};
  return { root, config, files, flag: (name) => flags[name] };
}

const SKIP_DIRS = new Set(['node_modules', '.git', 'dist', 'build', '.gradle', '.idea', 'DerivedData', 'Pods', '.build', 'coverage', '.firebase', '.vite']);

/** Every file under a path, skipping build and package folders. */
export function walk(root, rel) {
  const start = join(root, rel);
  if (!existsSync(start)) return [];
  const out = [];
  const visit = (p) => {
    const s = statSync(p);
    if (s.isDirectory()) {
      const name = p.split(sep).pop();
      if (SKIP_DIRS.has(name)) return;
      for (const e of readdirSync(p)) visit(join(p, e));
    } else {
      out.push(relative(root, p).split(sep).join('/'));
    }
  };
  visit(start);
  return out;
}

/** Files git tracks plus new files it does not ignore. Falls back to a walk outside a repo. */
export function repoFiles(root) {
  try {
    const out = execFileSync('git', ['-c', 'safe.directory=*', 'ls-files', '--cached', '--others', '--exclude-standard', '-z'], { cwd: root, encoding: 'utf8' });
    return out.split('\0').filter(Boolean).filter((f) => existsSync(join(root, f)));
  } catch {
    return walk(root, '.');
  }
}

export function commitMessages(root) {
  try {
    return execFileSync('git', ['-c', 'safe.directory=*', 'log', '--all', '--format=%H%x00%B%x01'], { cwd: root, encoding: 'utf8' })
      .split('\x01').map((s) => s.trim()).filter(Boolean).map((s) => { const [hash, body] = s.split('\0'); return { hash, body }; });
  } catch {
    return [];
  }
}

const TEXT_EXT = /\.(ts|tsx|js|mjs|cjs|jsx|json|md|txt|kt|kts|swift|java|xml|html|css|yml|yaml|toml|gradle|properties|plist|strings|vtt|srt|sh|ps1|py|rules|gitignore|example|pbxproj|xcconfig|entitlements)$/i;
export const isText = (f) => TEXT_EXT.test(f) || !/\.[^/]+$/.test(f.split('/').pop());

/** Read source text with the same line endings on every platform. */
export function readText(file) {
  return readFileSync(file, 'utf8').replaceAll('\r\n', '\n');
}

export function read(root, f) {
  try { return readText(join(root, f)); } catch { return ''; }
}

/** Prints the result. `soft` sets the exit code and returns: use it after a fetch, because
 *  process.exit with an open socket trips a libuv assertion on Windows (exit 127). */
export function finish(name, problems, okLine, { soft = false } = {}) {
  if (problems.length) {
    console.log(`${name}: FAIL (${problems.length})`);
    for (const p of problems) console.log(`  ${p}`);
  } else {
    console.log(`${name}: PASS${okLine ? ` (${okLine})` : ''}`);
  }
  const code = problems.length ? 1 : 0;
  if (soft) { process.exitCode = code; return; }
  process.exit(code);
}

/** True only for the kit's own shell: the folder `shell` at the top of a Git repo that also holds the kit's gate
 *  runner and scaffold. That is the template apps are made from, not an app; an app made from it has its own repo, so
 *  it never matches. */
export function isKitOwnShell(root) {
  try {
    const top = execFileSync('git', ['-c', 'safe.directory=*', 'rev-parse', '--show-toplevel'], { cwd: root, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
    const same = (a, b) => (process.platform === 'win32' ? resolve(a).toLowerCase() === resolve(b).toLowerCase() : resolve(a) === resolve(b));
    return same(join(top, 'shell'), root)
      && ['tools/gates/run-app-gates.mjs', 'tools/scaffold_app.mjs', 'shell/kit-path.mjs'].every((f) => existsSync(join(top, f)));
  } catch {
    return false;
  }
}

/** Prints "<name>: SKIP (<reason>)" and exits 0: a check that does not apply here, said out loud, never a silent pass. */
export function skip(name, reason) {
  console.log(`${name}: SKIP (${reason})`);
  process.exit(0);
}

/** Decodes a base64 JSON list (keeps trace words out of plain text in public repos). */
export const decodeList = (b64) => JSON.parse(Buffer.from(b64, 'base64').toString('utf8'));

/** Stops a whole gate or a browser run while a game or full screen app is open (game_up.ps1 beside this file).
 *  Prints "<name>: NOT RUN: game up" and the game lines, then exits 3, like the memory floor. A check that cannot
 *  run also stops with 3: a guard that fails open is no guard. Not Windows: nothing to check, returns. */
/** The GAME_GUARD_IGNORE names the guard takes: only the kit's own stand-in games, whose names start with KitFake. */
export function guardIgnoreNames(value) {
  return String(value ?? '').split(',').map((x) => x.trim()).filter((x) => /^KitFake[\w-]*$/.test(x));
}

export function holdIfGameUp(name) {
  let status = 0;
  let lines = '';
  if (process.platform === 'win32') {
    const script = join(dirname(fileURLToPath(import.meta.url)), 'game_up.ps1');
    // Tests only: ignore the kit's KitFake stand-in while gate tests run beside it.
    const ignore = guardIgnoreNames(process.env.GAME_GUARD_IGNORE);
    const args = ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', script, ...(ignore.length ? ['-Ignore', ignore.join(',')] : [])];
    const r = spawnSync('powershell.exe', args, { encoding: 'utf8', windowsHide: true });
    status = r.status;
    lines = String(r.stdout ?? '').trim();
    if (status !== 0 && status !== 1) console.log(`${name}: game check failed (exit ${status ?? r.error?.code})`);
  }
  const floorGb = Number(process.env.GAME_GUARD_MIN_FREE_GB ?? 8);
  const testFreeGb = process.env.GAME_GUARD_TEST === '1' ? Number(process.env.GAME_GUARD_TEST_FREE_GB) : NaN;
  const freeGb = Number.isFinite(testFreeGb) ? testFreeGb : freemem() / 2 ** 30;
  if (freeGb < floorGb) {
    console.log(`${name}: NOT RUN: free memory ${freeGb.toFixed(1)} GB is under the ${floorGb} GB floor`);
    if (lines) console.log(lines);
    process.exit(3);
  }
  if (status === 1) {
    console.log(`${name}: game up, runs on (${freeGb.toFixed(1)} GB free)`);
    if (lines) console.log(lines);
  }
}

/** The private files that list the App Check debug tokens (web, then iOS), never a path in a tracked file:
 *  APPCHECK_DEBUG_TOKENS_FILE (comma separated) and APPCHECK_IOS_DEBUG_TOKENS_FILE, else "appcheckDebugTokensFiles"
 *  in kit.local.json at the kit root (git ignores it). Exits with a clear message when neither names one. */
export function appCheckTokenFiles(kitRoot = process.env.HYBRID_KIT ?? resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')) {
  const env = [process.env.APPCHECK_DEBUG_TOKENS_FILE, process.env.APPCHECK_IOS_DEBUG_TOKENS_FILE]
    .filter(Boolean).flatMap((v) => v.split(',')).map((v) => v.trim()).filter(Boolean);
  if (env.length) return env;
  // A worktree of the kit reads the file of the main kit folder too.
  let common = null;
  try { common = dirname(resolve(kitRoot, execFileSync('git', ['-c', 'safe.directory=*', 'rev-parse', '--git-common-dir'], { cwd: kitRoot, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim())); } catch { /* not a git folder */ }
  for (const dir of [kitRoot, common].filter(Boolean)) {
    const local = join(dir, 'kit.local.json');
    const files = existsSync(local) ? JSON.parse(readFileSync(local, 'utf8')).appcheckDebugTokensFiles ?? [] : [];
    if (files.length) return files;
  }
  console.error('No App Check debug token file named. Set APPCHECK_DEBUG_TOKENS_FILE to the private token file (comma separated for more), or put "appcheckDebugTokensFiles": ["<path>"] in kit.local.json at the kit root (git ignores it).');
  process.exit(2);
}
