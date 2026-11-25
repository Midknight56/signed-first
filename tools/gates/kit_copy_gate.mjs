// Usage: node tools/gates/kit_copy_gate.mjs --root <app>
import { mkdirSync, mkdtempSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, relative, resolve, sep } from 'node:path';
import { parseArgs } from 'node:util';
import { finish, isKitOwnShell, skip } from './_common.mjs';
import { lf, readAppFile, run, trackedKits, withKitSource, writeKitCopies } from './_kit-copy.mjs';

const name = 'kit_copy_gate';
const versionFiles = new Set(['web/kit/KIT_VERSION.txt', 'android/kit/KIT_VERSION']);
const fail = (message) => finish(name, [message]);

function recordedCommit(root) {
  let metadata;
  try {
    const bytes = readAppFile(root, 'kit-shell.json');
    metadata = bytes === null ? null : JSON.parse(bytes.toString('utf8'));
  } catch {
    fail('kit-shell.json: cannot read valid JSON');
  }
  const ref = metadata?.kit_commit;
  if (typeof ref !== 'string' || !ref.trim()) fail('kit-shell.json: missing kit_commit');
  if (!/^[0-9a-f]{4,64}$/i.test(ref)) fail('kit-shell.json: kit_commit must be a Git commit hash');
  try {
    const commit = run('git', ['rev-parse', '--verify', '--end-of-options', `${ref}^{commit}`]).trim();
    if (commit.startsWith(ref.toLowerCase())) return commit;
  } catch {
    // Git diagnostics can include user input. Report the remedy instead.
  }
  fail('kit_commit is not in local history. fetch the kit.');
}

function trackedFiles(root) {
  const git = (...args) => run('git', ['-c', 'safe.directory=*', ...args], { cwd: root });
  try {
    if (git('rev-parse', '--show-prefix').trim()) fail('--root must point to the app Git root');
    return new Set(git('ls-files', '-z', '--', ...trackedKits).split('\0').filter(Boolean));
  } catch {
    fail('could not list tracked kit files in the app Git root');
  }
}

function difference(root, path, tracked, expected) {
  if (expected === null) return 'extra';
  if (!tracked.has(path)) return 'missing (not tracked)';
  let actual;
  try {
    actual = readAppFile(root, path);
  } catch {
    return 'differs (could not read a regular file)';
  }
  if (actual === null) return 'missing';
  if (versionFiles.has(path) && actual.includes('+changes')) return 'differs (has +changes)';
  if (!lf(expected).equals(lf(actual))) return 'differs';
}

function compare(root, commit, tracked) {
  const scratch = mkdtempSync(join(tmpdir(), 'kit-copy-check-'));
  try {
    mkdirSync(join(scratch, '.git'));
    withKitSource(commit, (source) => writeKitCopies(source, scratch));
    const expected = new Set();
    for (const dir of trackedKits) {
      for (const entry of readdirSync(join(scratch, dir), { recursive: true, withFileTypes: true })) {
        if (entry.isFile()) expected.add(relative(scratch, join(entry.parentPath, entry.name)).split(sep).join('/'));
      }
    }
    const files = [...new Set([...expected, ...tracked])].sort();
    let count = 0;
    let first;
    for (const path of files) {
      const reason = difference(root, path, tracked, expected.has(path) ? readAppFile(scratch, path) : null);
      if (!reason) continue;
      count++;
      first ??= { path, reason };
    }
    return { files: files.length, first, count };
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

function main() {
  let root;
  try {
    const { values } = parseArgs({ options: { root: { type: 'string' } } });
    root = resolve(values.root ?? process.cwd());
  } catch {
    fail('usage: node tools/gates/kit_copy_gate.mjs --root <app>');
  }
  if (isKitOwnShell(root)) skip(name, "the kit's own shell: its kit is the repo it lives in, not a copy");
  const commit = recordedCommit(root);
  const tracked = trackedFiles(root);
  let result;
  try {
    result = compare(root, commit, tracked);
  } catch {
    fail(`could not build or read the expected copies from kit ${commit}`);
  }
  if (result.count) {
    const { path, reason } = result.first;
    console.log(`${name}: FAIL (${result.count})\n  ${path}: ${reason}`);
    process.exitCode = 1;
    return;
  }
  finish(name, [], `${result.files} files match kit ${commit}`);
}

main();
