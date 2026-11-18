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

export function read(root, f) {
  try { return readFileSync(join(root, f), 'utf8'); } catch { return ''; }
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
  if (process.platform !== 'win32') return;
  const script = join(dirname(fileURLToPath(import.meta.url)), 'game_up.ps1');
  // Tests only: GAME_GUARD_IGNORE names the kit's own stand-in game (game_up.test.mjs) to leave out while other gate
  // tests run beside it. Only names that start with KitFake are taken, so no setting can hide a real game.
  const ignore = guardIgnoreNames(process.env.GAME_GUARD_IGNORE);
  const args = ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', script, ...(ignore.length ? ['-Ignore', ignore.join(',')] : [])];
  const r = spawnSync('powershell.exe', args, { encoding: 'utf8', windowsHide: true });
  if (r.status === 0) return;
  const lines = String(r.stdout ?? '').trim();
  // The owner's ruling, 17 Nov 9:20 PM: runs may go on while he games (windows on the side monitor), with
  // GAME_GUARD_ALLOW=1 set by the lead. Only the exact value 1 allows. The free memory floor still holds
  // (8 GB, GAME_GUARD_MIN_FREE_GB to change it), and a check that failed still stops.
  if (r.status === 1 && process.env.GAME_GUARD_ALLOW === '1') {
    const floorGb = Number(process.env.GAME_GUARD_MIN_FREE_GB ?? 8);
    const freeGb = freemem() / 2 ** 30;
    if (freeGb >= floorGb) {
      console.log(`${name}: game up, allowed by owner 17 Nov (${freeGb.toFixed(1)} GB free)`);
      if (lines) console.log(lines);
      return;
    }
    console.log(`${name}: NOT RUN: game up and free memory ${freeGb.toFixed(1)} GB is under the ${floorGb} GB floor`);
    if (lines) console.log(lines);
    process.exit(3);
  }
  console.log(r.status === 1 ? `${name}: NOT RUN: game up` : `${name}: NOT RUN: game check failed (exit ${r.status ?? r.error?.code})`);
  if (lines) console.log(lines);
  process.exit(3);
}
