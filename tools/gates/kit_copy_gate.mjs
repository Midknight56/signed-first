// Usage: node tools/gates/kit_copy_gate.mjs --root <app> [--list]
// --list prints each ios/Kit file that differs from the kit, with the sha256 an ios/kit-edits.json entry needs.
import { createHash } from 'node:crypto';
import { mkdirSync, mkdtempSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join, relative, resolve, sep } from 'node:path';
import { parseArgs } from 'node:util';
import { finish, isKitOwnShell, skip } from './_common.mjs';
import {
  interpreter, lf, readAppFile, run, trackedKits, withKitSource, writeKitCopies,
} from './_kit-copy.mjs';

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


// ios/Kit is a plain copy of the kit's ios folder made by tools/vendor-ios.sh. App edits inside it are allowed only
// when ios/kit-edits.json lists them: { "edits": [{ "path", "sha256" (of the LF text), "why" }] }. The list lives
// outside ios/Kit so a fresh copy cannot remove it, and a listed edit that a fresh copy erased fails the gate.
const iosKit = 'ios/Kit';
const iosEdits = 'ios/kit-edits.json';
const iosSources = ['tools/vendor-ios.sh', 'ios/Package.swift', 'ios/Sources', 'ios/UITestSupport', 'ios/tools'];
const sha256 = (bytes) => createHash('sha256').update(lf(bytes)).digest('hex');

function iosTracked(root) {
  try {
    const out = run('git', ['-c', 'safe.directory=*', 'ls-files', '-z', '--', iosKit], { cwd: root });
    return new Set(out.split('\0').filter(Boolean));
  } catch {
    fail('could not list tracked ios/Kit files in the app Git root');
  }
}

function iosCommit(root) {
  let ref;
  try {
    ref = readAppFile(root, `${iosKit}/KIT_COMMIT`)?.toString('utf8').trim();
  } catch {
    // Reported below.
  }
  if (!ref || !/^[0-9a-f]{4,64}$/i.test(ref)) fail('ios/Kit/KIT_COMMIT: missing or not a Git commit hash');
  try {
    const commit = run('git', ['rev-parse', '--verify', '--end-of-options', `${ref}^{commit}`]).trim();
    if (commit.startsWith(ref.toLowerCase())) return commit;
  } catch {
    // Git diagnostics can include user input. Report the remedy instead.
  }
  fail('ios/Kit/KIT_COMMIT is not in local history. fetch the kit.');
}

function iosEditList(root) {
  let list;
  try {
    const bytes = readAppFile(root, iosEdits);
    list = bytes === null ? { edits: [] } : JSON.parse(bytes.toString('utf8'));
  } catch {
    fail('ios/kit-edits.json: cannot read valid JSON');
  }
  if (!Array.isArray(list?.edits)) fail('ios/kit-edits.json: needs an "edits" list');
  const edits = new Map();
  for (const edit of list.edits) {
    const ok = typeof edit?.path === 'string' && edit.path.startsWith(`${iosKit}/`)
      && !edit.path.split('/').includes('..')
      && typeof edit.sha256 === 'string' && /^[0-9a-f]{64}$/.test(edit.sha256)
      && typeof edit.why === 'string' && edit.why.trim() !== '';
    if (!ok) fail('ios/kit-edits.json: each edit needs path, sha256 and why');
    if (edits.has(edit.path)) fail(`ios/kit-edits.json: ${edit.path} is listed twice`);
    edits.set(edit.path, edit);
  }
  return edits;
}

function iosReason(actual, unreadable, tracked, expected, edit) {
  if (unreadable) return 'differs (could not read a regular file)';
  if (edit) {
    if (actual === null) return 'edit erased (ios/kit-edits.json lists it, but the file is missing)';
    if (expected !== null && lf(expected).equals(lf(actual))) {
      return 'edit erased (ios/kit-edits.json lists it, but the file is the plain kit copy)';
    }
    if (sha256(actual) !== edit.sha256) return 'differs from its listed edit (update its sha256 in ios/kit-edits.json)';
    return undefined;
  }
  if (expected === null) return 'extra (not listed in ios/kit-edits.json)';
  if (!tracked) return 'missing (not tracked)';
  if (actual === null) return 'missing';
  if (!lf(expected).equals(lf(actual))) return 'differs (not listed in ios/kit-edits.json)';
  return undefined;
}

function compareIos(root, commit, tracked, edits) {
  const scratch = mkdtempSync(join(tmpdir(), 'kit-copy-ios-'));
  try {
    withKitSource(commit, (source) => {
      const sh = interpreter(['sh', 'C:/Program Files/Git/bin/sh.exe'], ['-c', 'exit 0'], source);
      run(sh, ['tools/vendor-ios.sh', scratch], { cwd: source });
    }, iosSources);
    const expected = new Set();
    for (const entry of readdirSync(join(scratch, iosKit), { recursive: true, withFileTypes: true })) {
      if (entry.isFile()) expected.add(relative(scratch, join(entry.parentPath, entry.name)).split(sep).join('/'));
    }
    const files = [...new Set([...expected, ...tracked, ...edits.keys()])].sort();
    const failures = [];
    const differing = [];
    for (const path of files) {
      const want = expected.has(path) ? readAppFile(scratch, path) : null;
      let actual = null;
      let unreadable = false;
      if (tracked.has(path)) {
        try {
          actual = readAppFile(root, path);
        } catch {
          unreadable = true;
        }
      }
      const reason = iosReason(actual, unreadable, tracked.has(path), want, edits.get(path));
      if (reason) failures.push({ path, reason });
      if (actual !== null && (want === null || !lf(want).equals(lf(actual)))) {
        differing.push({ path, sum: sha256(actual) });
      }
    }
    return { files: files.length, failures, differing };
  } finally {
    rmSync(scratch, { recursive: true, force: true });
  }
}

function main() {
  let root;
  let list;
  try {
    const { values } = parseArgs({ options: { root: { type: 'string' }, list: { type: 'boolean' } } });
    root = resolve(values.root ?? process.cwd());
    list = values.list ?? false;
  } catch {
    fail('usage: node tools/gates/kit_copy_gate.mjs --root <app> [--list]');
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
  const failures = result.count ? [{ ...result.first, count: result.count }] : [];
  let summary = `${result.files} files match kit ${commit}`;
  const ios = iosTracked(root);
  if (ios.size) {
    const iosAt = iosCommit(root);
    const edits = iosEditList(root);
    let iosResult;
    try {
      iosResult = compareIos(root, iosAt, ios, edits);
    } catch {
      fail(`could not build or read the expected ios/Kit copy from kit ${iosAt}`);
    }
    if (list) {
      console.log(`ios/Kit at kit ${iosAt}: ${iosResult.differing.length} files differ`);
      for (const { path, sum } of iosResult.differing) console.log(`  ${sum}  ${path}`);
    }
    for (const failure of iosResult.failures) failures.push({ ...failure, count: 1 });
    summary += `; ${iosResult.files} ios/Kit files match kit ${iosAt} (${edits.size} listed edits)`;
  }
  if (failures.length) {
    const count = failures.reduce((sum, failure) => sum + failure.count, 0);
    console.log(`${name}: FAIL (${count})\n${failures.map(({ path, reason }) => `  ${path}: ${reason}`).join('\n')}`);
    process.exitCode = 1;
    return;
  }
  finish(name, [], summary);
}

main();
