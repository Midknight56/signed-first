import { spawnSync } from 'node:child_process';
import { lstatSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';

export const kitRoot = fileURLToPath(new URL('../..', import.meta.url));
export const trackedKits = ['web/kit', 'android/kit'];

export function run(command, args, { cwd = kitRoot, encoding = 'utf8' } = {}) {
  const result = spawnSync(command, args, { cwd, encoding, maxBuffer: 64 * 1024 * 1024 });
  if (result.error) throw result.error;
  if (result.status !== 0) {
    const detail = [result.stdout, result.stderr].map((output) => output.toString().trim()).filter(Boolean).join('\n');
    throw new Error(`${command} ${args[0]} failed (${result.signal ?? result.status})\n${detail}`);
  }
  return result.stdout;
}

export function interpreter(commands, probe, cwd = kitRoot) {
  // A Windows app execution alias can start and still provide no interpreter.
  const command = commands.find((candidate) => spawnSync(candidate, probe, { cwd }).status === 0);
  if (!command) throw new Error(`Could not run any of: ${commands.join(', ')}`);
  return command;
}

export function withKitSource(commit, use, extraPaths = []) {
  const scratch = mkdtempSync(join(tmpdir(), 'kit-copy-source-'));
  const source = join(scratch, 'source');
  try {
    run('git', ['worktree', 'add', '-q', '--detach', '--no-checkout', source, commit]);
    try {
      const paths = [
        'tools/vendor.mjs', 'tools/gates', 'web/src', 'web/package.json',
        'shell/shared/tables/theme.json', 'android/tools/vendor.py', 'android/kit',
        ...extraPaths,
      ];
      const inputs = run('git', ['ls-tree', '--name-only', '-z', commit, '--', ...paths]).split('\0').filter(Boolean);
      run('git', ['restore', '--source', commit, '--staged', '--worktree', '--', ...inputs], { cwd: source });
      return use(source);
    } finally {
      run('git', ['worktree', 'remove', '--force', source]);
    }
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

export function writeKitCopies(source, to) {
  run(process.execPath, ['tools/vendor.mjs', to], { cwd: source });
  const python = interpreter(
    ['python3', 'python', 'C:/Users/adria/AppData/Local/Programs/Python/Python312/python.exe'],
    ['--version'], source,
  );
  run(python, ['android/tools/vendor.py', to], { cwd: source });
}

// Check each parent before opening a file or replacing an app path.
export function appPathStat(to, path) {
  const parts = path.split('/');
  let file = to;
  for (const [index, part] of parts.entries()) {
    file = join(file, part);
    const stat = lstatSync(file, { throwIfNoEntry: false });
    if (!stat) return undefined;
    if (stat.isSymbolicLink() || (index < parts.length - 1 && !stat.isDirectory())) {
      throw new Error(`Unsafe app path: ${path}`);
    }
    if (index === parts.length - 1) return stat;
  }
}

export function readAppFile(to, path) {
  const stat = appPathStat(to, path);
  if (!stat) return null;
  if (!stat.isFile()) throw new Error(`Expected an app file: ${path}`);
  return readFileSync(join(to, path));
}

export function lf(bytes) {
  return bytes === null ? null : Buffer.from(bytes.toString('latin1').replaceAll('\r\n', '\n'), 'latin1');
}
