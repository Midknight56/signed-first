// submit_ready: for each app, is it ready to submit? Each check prints PASS or FAIL with its receipt.
// Usage: node tools/gates/submit_ready.mjs [--apps <file>] [--only <app>]
// The app list (paths on this PC) is configs/submit_ready.apps.json unless --apps names another file.
// It reads the live sites, Firebase, git history, the APK and public text, and runs local app gates.
import { readFileSync, existsSync, writeFileSync, mkdirSync, mkdtempSync, readdirSync, lstatSync, unlinkSync, rmdirSync, rmSync } from 'node:fs';
import { join, relative, dirname, resolve, basename, isAbsolute } from 'node:path';
import { homedir, tmpdir } from 'node:os';
import { execFileSync, spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { readText, appCheckTokenFiles } from './_common.mjs';
import { runAppGates } from './run-app-gates.mjs';

// ---------- the checks: pure, so a fake input can show each one going red ----------
const verdict = (pass, receipt) => ({ pass: Boolean(pass), receipt });

/** Live site: / and /privacy both answer 200. */
export function checkSite({ url, home, privacy }) {
  return verdict(home === 200 && privacy === 200, `${url}/ ${home}, ${url}/privacy ${privacy}`);
}

/** The judges preview serves the build of origin/main: its entry script is the one a build of main makes. */
export function checkPreview({ channelUrl, previewEntry, mainEntry, mainNote }) {
  if (!channelUrl) return verdict(false, 'no "judges" preview channel');
  if (!previewEntry) return verdict(false, `${channelUrl}: no entry script found in its index.html`);
  if (!mainEntry) return verdict(false, `${channelUrl} serves ${previewEntry}; main build not comparable: ${mainNote}`);
  return verdict(previewEntry === mainEntry, `${channelUrl} serves ${previewEntry}; main (${mainNote}) builds ${mainEntry}`);
}

/** No registered App Check debug token in the served bundle. */
export function checkTokens({ files, tokensKnown, hits }) {
  if (!tokensKnown) return verdict(false, 'no registered debug tokens to look for (tokens file missing or empty)');
  if (!files) return verdict(false, 'no served files read');
  return verdict(hits.length === 0, `${hits.length} of ${tokensKnown} known debug tokens in ${files} served files${hits.length ? ': ' + hits.join(', ') : ''}`);
}

/**
 * The built or served web app carries the app's Firebase web config: its apiKey (from the kit's web-config.json) is in
 * at least one script. Without it the app runs on the device only, with no sign in and no cloud. The key is never printed.
 */
export function checkConfig({ apiKey, source, files, found }) {
  if (!apiKey) return verdict(false, `no apiKey to look for (${source ?? 'no web-config.json named'})`);
  if (!files) return verdict(false, 'no script files read');
  return verdict(found.length > 0, found.length
    ? `the web apiKey from ${source} is in ${found.join(', ')}`
    : `the web apiKey from ${source} is in none of ${files} script files: the build had no Firebase settings`);
}

/** A release copy of an env file: the debug token, test model and emulator lines and all comments are left out. */
export function releaseEnv(text) {
  const lines = [];
  const kept = [];
  const dropped = [];
  for (const line of String(text).split(/\r?\n/)) {
    const m = line.match(/^\s*([A-Za-z0-9_]+)\s*=/);
    if (!m) continue;
    if (RELEASE_DROP.test(m[1])) { dropped.push(m[1]); continue; }
    kept.push(m[1]);
    lines.push(line);
  }
  return { text: lines.length ? lines.join('\n') + '\n' : '', kept, dropped };
}
export const RELEASE_DROP = /DEBUG_TOKEN|TEST_MODEL|USE_EMULATORS/;

/** The release APK exists and its signing SHA-1 is registered on the Firebase Android app. */
export function checkApk({ apk, exists, sha1, registered, error, kept }) {
  if (kept?.stale) return verdict(false, `${apk}: stale, ${kept.note}`);
  if (!exists) return verdict(false, `${apk}: not built`);
  if (!sha1) return verdict(false, `apksigner gave no SHA-1${error ? ': ' + error : ''}`);
  if (!registered) return verdict(false, `APK SHA-1 ${sha1}; Firebase SHA-1 list not read${error ? ': ' + error : ''}`);
  const ok = registered.includes(sha1);
  return verdict(ok, `${kept ? `${apk} (${kept.note}): ` : ''}APK SHA-1 ${sha1} ${ok ? 'is' : 'is NOT'} among ${registered.length} registered (${registered.join(', ') || 'none'})`);
}

/**
 * The kept release APK for an app: `<dir>/<name>-<version>-<commit>.apk` (the file that gets uploaded).
 * `files` are the names in the folder; `head` is the full origin/main commit; `changedSince(commit)` lists the files
 * changed from that commit to head. A file for head is current. An older one is stale unless only docs changed since.
 * Returns { file, commit, stale, note } or null when no kept file has this app's name.
 */
export function pickReleaseApk({ name, files, head, changedSince }) {
  const mine = files.map((f) => ({ f, m: f.match(new RegExp(`^${name.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}-(\\d[\\w.]*)-([0-9a-f]{7,40})\\.apk$`)) }))
    .filter((x) => x.m).map((x) => ({ file: x.f, commit: x.m[2] }));
  if (!mine.length) return null;
  const current = mine.find((x) => head.startsWith(x.commit));
  if (current) return { ...current, stale: false, note: `built from origin/main ${current.commit}` };
  const code = (c) => (changedSince(c) ?? null)?.filter((f) => !f.startsWith('docs/') && !/\.md$/i.test(f));
  const ranked = mine.map((x) => ({ ...x, code: code(x.commit) })).filter((x) => x.code).sort((a, b) => a.code.length - b.code.length);
  const best = ranked[0];
  if (!best) return { ...mine[0], stale: true, note: `no kept APK is from a commit on origin/main ${head.slice(0, 7)}` };
  if (!best.code.length) return { ...best, stale: false, note: `built from ${best.commit}; only docs changed up to origin/main ${head.slice(0, 7)}` };
  return { ...best, stale: true, note: `built from ${best.commit}; ${best.code.length} app files changed up to origin/main ${head.slice(0, 7)} (${best.code.slice(0, 3).join(', ')})` };
}

const SECRET = /(^|\/)\.env(\.(?!example$|sample$)[^/]*)?$|\.(jks|keystore|p8|p12)$/i;
/** No keystore, .env, .p8 or .p12 tracked now or ever added in the history. */
export function checkSecretsInGit({ tracked, history }) {
  const now = tracked.filter((f) => SECRET.test(f));
  const ever = [...new Set(history.filter((f) => SECRET.test(f)))];
  return verdict(now.length === 0 && ever.length === 0, `tracked ${now.length}${now.length ? ' (' + now.join(', ') + ')' : ''}, in history ${ever.length}${ever.length ? ' (' + ever.join(', ') + ')' : ''}`);
}

const TRAILER = Buffer.from('Q2xhdWRlLVNlc3Npb246', 'base64').toString('utf8');
/** The git log holds no session trailer line (kept encoded, as secrets_gate keeps its words). */
export function checkSessions({ count }) {
  return verdict(count === 0, `session trailer lines in git log --all: ${count}`);
}

/** The public text gate passes on README and JUDGES.md; it and the internal names gate pass on the entry form text. */
export function checkPublicText({ missing, exit, output }) {
  if (missing.length) return verdict(false, `missing: ${missing.join(', ')}`);
  const lines = output.trim().split('\n').map((l) => l.trim()).filter(Boolean);
  const hits = lines.filter((l) => /:\d+: /.test(l));
  if (exit === 0) return verdict(true, 'README, JUDGES.md and the entry form text pass the public text and internal names gates');
  return verdict(false, `gates exit ${exit}: ${hits.join(' / ') || lines.slice(-2).join(' / ')}`);
}

export function checkAppGates(results) {
  const failed = results.filter(({ pass }) => !pass);
  const pass = results.length > 0 && failed.length === 0;
  const count = `${results.length - failed.length} of ${results.length} app gates passed`;
  const failures = failed.map(({ name }) => `${name}: FAIL`);
  return verdict(pass, [count, ...failures].join(' / '));
}

export function checkReleaseScan({ exit, output }) {
  const lines = output.trim().split('\n').map((l) => l.trim()).filter(Boolean);
  if (exit === 0) return verdict(true, lines.find((l) => l.startsWith('release_gate:')) ?? 'release_gate PASS');
  return verdict(false, `release_gate exit ${exit}: ${lines.filter((l) => !l.startsWith('release_gate:')).slice(0, 6).join(' / ') || lines.join(' / ')}`);
}

/** The kit's release_gate on the app's built web folder, release APK or AAB, and the iPhone code that ships. */
export function releaseScanFacts(app, tokensFiles) {
  const here = dirname(fileURLToPath(import.meta.url));
  const r = spawnSync(process.execPath, [join(here, 'release_gate.mjs'), '--root', app.repo, '--tokens-file', tokensFiles.join(',')], { encoding: 'utf8', timeout: 300000 });
  return { exit: r.status ?? 1, output: `${r.stdout}\n${r.stderr}` };
}

// ---------- gathering the facts (read only) ----------
const git = (cwd, args) => execFileSync('git', ['-c', 'safe.directory=*', ...args], { cwd, encoding: 'utf8', maxBuffer: 1 << 28 });

async function status(url) {
  try { return (await fetch(url, { redirect: 'manual' })).status; } catch (e) { return `error ${e.code ?? e.message}`; }
}
async function text(url) {
  try { const r = await fetch(url); return r.ok ? await r.text() : null; } catch { return null; }
}

/** The entry script of a built index.html (Vite: /assets/index-<hash>.js). */
export function entryOf(html) {
  return html?.match(/<script[^>]+src="[^"]*?(assets\/index-[\w-]+\.js)"/)?.[1] ?? null;
}

function firebaseToken() {
  // A light call refreshes the saved login token first; the token itself is never printed.
  spawnSync('firebase projects:list --json', { shell: true, encoding: 'utf8', timeout: 60000 });
  const file = join(homedir(), '.config', 'configstore', 'firebase-tools.json');
  if (!existsSync(file)) return null;
  return JSON.parse(readFileSync(file, 'utf8')).tokens?.access_token ?? null;
}
async function api(token, url) {
  const r = await fetch(url, { headers: { Authorization: `Bearer ${token}` } });
  if (!r.ok) throw new Error(`HTTP ${r.status} on ${url.replace(/^https:\/\/[^/]+/, '')}`);
  return r.json();
}

async function previewFacts(app, token) {
  const out = { channelUrl: null, previewEntry: null, mainEntry: null, mainNote: '' };
  try {
    const d = await api(token, `https://firebasehosting.googleapis.com/v1beta1/sites/${app.site}/channels`);
    out.channelUrl = (d.channels ?? []).find((c) => c.name.endsWith('/channels/judges'))?.url ?? null;
  } catch (e) { out.mainNote = e.message; return out; }
  if (out.channelUrl) out.previewEntry = entryOf(await text(`${out.channelUrl}/`));
  // A fresh build of origin/main in a temp worktree (npm ci, then the web build), so no local folder state counts.
  const built = buildMain(app);
  out.mainEntry = built.entry;
  out.mainNote = built.note;
  return out;
}

/**
 * Builds origin/main's web app in a temp git worktree and returns its entry script. The worktree is removed after:
 * its links are listed and unlinked one by one first, then git removes it, then the folder if anything is left.
 */
export function buildMain(app, run = spawnSync, onBuilt = null) {
  git(app.repo, ['fetch', '-q', 'origin', 'main']);
  const main = git(app.repo, ['rev-parse', 'origin/main']).trim();
  const note = (s) => `${s} (origin/main ${main.slice(0, 7)})`;
  // A fresh worktree has no ignored files, so the web build gets the app's env file (Firebase web settings) as a
  // release copy. Without it the build has no Firebase settings and is not the app the judges should get.
  if (!app.env?.from || !app.env?.to) return { entry: null, note: note('no env file named for the build (apps.json "env": {"from", "to"})') };
  const envFrom = envFromPath(app.env.from);
  if (!existsSync(envFrom)) return { entry: null, note: note(`env file ${envFrom} not found`) };
  const env = releaseEnv(readFileSync(envFrom, 'utf8'));
  const tmp = mkdtempSync(join(tmpdir(), 'submit-ready-'));
  rmdirSync(tmp); // git worktree add makes the folder itself
  try {
    git(app.repo, ['worktree', 'add', '-q', '--detach', tmp, main]);
    // The release copy goes only where git ignores it, and it is deleted right after the build.
    try { git(tmp, ['check-ignore', '-q', app.env.to]); } catch {
      return { entry: null, note: note(`${app.env.to} is not ignored by git in this repo, so no env copy is written there`) };
    }
    const envPath = join(tmp, app.env.to);
    writeFileSync(envPath, env.text);
    const web = join(tmp, 'web');
    const blank = Object.fromEntries([...env.dropped, ...Object.keys(process.env).filter((k) => RELEASE_DROP.test(k))].map((k) => [k, '']));
    try {
      // An app that tracks its kit in git (KIT-TRACKED) already holds it, and a fill would need a kit checkout.
      const kitTracked = git(tmp, ['ls-files', '--', 'web/kit']).trim() !== '';
      if (!kitTracked && existsSync(join(tmp, 'tools', 'fill-kit.mjs'))) {
        const r = run('node tools/fill-kit.mjs', { cwd: tmp, shell: true, encoding: 'utf8', timeout: 120000, env: { ...process.env, ...blank } });
        if (r.status !== 0) return { entry: null, note: note(`kit fill failed, exit ${r.status}: ${String(r.stderr || r.stdout).trim().split('\n').slice(-1)[0]}`) };
      }
      for (const [cmd, label] of [['npm ci --no-audit --no-fund', 'npm ci'], ['npm run build', 'web build']]) {
        const r = run(cmd, { cwd: web, shell: true, encoding: 'utf8', timeout: 900000, env: { ...process.env, ...blank } });
        if (r.status !== 0) return { entry: null, note: note(`${label} failed, exit ${r.status}: ${String(r.stderr || r.stdout).trim().split('\n').slice(-1)[0]}`) };
      }
    } finally {
      rmSync(envPath, { force: true });
    }
    const index = join(web, 'dist', 'index.html');
    if (!existsSync(index)) return { entry: null, note: note('the build made no web/dist/index.html') };
    const out = { entry: entryOf(readText(index)), note: note('fresh build'), main, dist: join(web, 'dist') };
    if (onBuilt) out.after = onBuilt({ tmp, web, dist: out.dist, main });
    delete out.dist;
    return out;
  } finally {
    removeWorktree(app.repo, tmp);
  }
}

const KIT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..');

/** An apps.json env.from that is relative is read from the kit root (configs/<app>/web.env.local, git ignored), so no
 *  row depends on an app's own main folder or on the folder a tool runs from. An absolute path stays as written. */
export function envFromPath(from, kit = KIT) {
  if (!from) return null;
  return isAbsolute(from) ? from : resolve(kit, from);
}

/** The app's Firebase web apiKey, from the kit's configs/<kitConfig>/web-config.json. */
export function apiKeyOf(app, kit = KIT) {
  const source = app.kitConfig ? `configs/${app.kitConfig}/web-config.json` : null;
  if (!source || !existsSync(join(kit, source))) return { apiKey: null, source };
  return { apiKey: JSON.parse(readFileSync(join(kit, source), 'utf8')).apiKey ?? null, source };
}

/** Which script files in a built dist folder hold the apiKey. */
export function distKeyFacts(dist, apiKey) {
  const found = [];
  let files = 0;
  const visit = (p) => {
    for (const e of readdirSync(p, { withFileTypes: true })) {
      const q = join(p, e.name);
      if (e.isDirectory()) visit(q);
      else if (/\.(m?js|html)$/.test(e.name)) {
        files++;
        if (apiKey && readText(q).includes(apiKey)) found.push(relative(dist, q).replace(/\\/g, '/'));
      }
    }
  };
  if (existsSync(dist)) visit(dist);
  return { files, found };
}

/** Every link under a folder (symbolic links and junctions), found without following them. */
export function linksUnder(dir) {
  const out = [];
  const visit = (p) => {
    for (const e of readdirSync(p, { withFileTypes: true })) {
      const q = join(p, e.name);
      if (lstatSync(q).isSymbolicLink()) out.push(q);
      else if (e.isDirectory()) visit(q);
    }
  };
  if (existsSync(dir)) visit(dir);
  return out;
}

function removeWorktree(repo, tmp) {
  // Links first, one at a time, so no delete goes through a link into another folder.
  for (const link of linksUnder(tmp)) { try { unlinkSync(link); } catch { rmdirSync(link); } }
  try { git(repo, ['worktree', 'remove', '--force', tmp]); } catch { /* the folder check below covers it */ }
  if (existsSync(tmp) && linksUnder(tmp).length === 0) rmSync(tmp, { recursive: true, force: true });
  try { git(repo, ['worktree', 'prune']); } catch { /* nothing to prune */ }
}

/**
 * The served files one file names: assets/ names from the site root, and, inside a file under assets/, a name
 * relative to its own folder ("./firebase-<hash>.js": Vite writes lazy chunks as import(`./name.js`)).
 */
export function scriptLinks(path, body) {
  const links = [...body.matchAll(/assets\/[\w.-]+\.(?:js|css|json)/g)].map((m) => m[0]);
  if (path.startsWith('assets/')) {
    const folder = path.slice(0, path.lastIndexOf('/') + 1);
    for (const m of body.matchAll(/(?<![\w/.:-])\.\/([\w.-]+\.(?:js|css|json))(?=[`'"])/g)) links.push(folder + m[1]);
  }
  return [...new Set(links)];
}

async function tokenFacts(url, tokensFile, apiKey = null) {
  const tokens = existsSync(tokensFile)
    ? [...readFileSync(tokensFile, 'utf8').matchAll(/\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi)].map((m) => m[0].toLowerCase())
    : [];
  if (!url) return { files: 0, tokensKnown: tokens.length, hits: [], keyFound: [], scripts: 0 };
  // index.html, then every assets/ file it or any script names (lazy chunks too), at most 300 files.
  const seen = new Set(['']);
  const queue = [''];
  const hits = [];
  const keyFound = [];
  let files = 0;
  let scripts = 0;
  while (queue.length && files < 300) {
    const path = queue.shift();
    const body = await text(`${url}/${path}`);
    if (body == null) continue;
    files++;
    const lower = body.toLowerCase();
    for (const t of tokens) if (lower.includes(t)) hits.push(`${t.slice(0, 8)}… in /${path}`);
    if (path === '' || path.endsWith('.js')) { scripts++; if (apiKey && body.includes(apiKey)) keyFound.push(`/${path}`); }
    for (const link of scriptLinks(path, body)) if (!seen.has(link)) { seen.add(link); queue.push(link); }
  }
  return { files, tokensKnown: tokens.length, hits, keyFound, scripts };
}

async function apkFacts(app, token, apksigner, releaseApkDir) {
  // The kept file in releaseApkDir (the one that gets uploaded) comes first; the build folder is the fallback.
  let apk = join(app.repo, 'android', 'app', 'build', 'outputs', 'apk', 'release', 'app-release.apk');
  let kept = null;
  if (releaseApkDir && existsSync(releaseApkDir)) {
    const head = git(app.repo, ['rev-parse', 'origin/main']).trim();
    const changedSince = (c) => { try { return git(app.repo, ['diff', '--name-only', c, head]).split('\n').filter(Boolean); } catch { return null; } };
    kept = pickReleaseApk({ name: basename(app.repo), files: readdirSync(releaseApkDir), head, changedSince });
    if (kept) apk = join(releaseApkDir, kept.file);
  }
  const out = { apk: kept ? `${basename(releaseApkDir)}/${kept.file}` : relative(app.repo, apk).split('\\').join('/'), exists: existsSync(apk), sha1: null, registered: null, error: '', kept };
  if (!out.exists) return out;
  // apksigner is a .bat on Windows, so it runs through the shell with both paths quoted.
  const r = spawnSync(`"${apksigner}" verify --print-certs "${apk}"`, { shell: true, encoding: 'utf8', timeout: 120000 });
  out.sha1 = (r.stdout ?? '').match(/certificate SHA-1 digest:\s*([0-9a-f]{40})/i)?.[1]?.toLowerCase() ?? null;
  if (!out.sha1) out.error = (r.stderr || r.stdout || '').trim().split('\n')[0];
  try {
    const apps = await api(token, `https://firebase.googleapis.com/v1beta1/projects/${app.project}/androidApps`);
    const a = (apps.apps ?? []).find((x) => x.packageName === app.package);
    if (!a) throw new Error(`no Firebase Android app for ${app.package}`);
    const sha = await api(token, `https://firebase.googleapis.com/v1beta1/${a.name}/sha`);
    out.registered = (sha.certificates ?? []).filter((c) => c.certType === 'SHA_1').map((c) => c.shaHash.toLowerCase());
  } catch (e) { out.error = e.message; }
  return out;
}

export function gitFacts(app) {
  const tracked = git(app.repo, ['ls-files']).split('\n').filter(Boolean);
  const history = git(app.repo, ['log', '--all', '--diff-filter=A', '--name-only', '--format=']).split('\n').filter(Boolean);
  const count = git(app.repo, ['log', '--all', '--format=%B']).split('\n').filter((l) => l.startsWith(TRAILER)).length;
  return { tracked, history, count };
}

/**
 * The text of an entry form draft that goes into the form: everything under the field headings. Blank in its place (so
 * line numbers stay the draft's): the notes above the first "## " heading, the field label headings ("## 3.1 ..."),
 * and lines that start with **OWED** (who owes a field). Headings inside a field's text (the story's own) stay.
 */
export function fieldText(md) {
  // Source notes for us sit in HTML comments; they are blanked line by line so line numbers stay the same.
  const bare = md.replace(/<!--[\s\S]*?-->/g, (c) => c.replace(/[^\r\n]/g, ''));
  const lines = bare.split(/\r?\n/);
  const first = lines.findIndex((l) => l.startsWith('## '));
  return lines.map((l, i) => (first < 0 || i < first || /^## \d+(\.\d+)*\s/.test(l) || l.startsWith('**OWED') ? '' : l)).join('\n');
}

/** Lines of the field text that still hold an OWED mark: the draft is not ready to paste. */
export function owedLines(text, name) {
  return text.split('\n').flatMap((l, i) => (/\bOWED\b/.test(l) ? [`${name}:${i + 1}: OWED left in the field text`] : []));
}

/**
 * public_text_gate on README and docs/JUDGES.md in the repo; public_text_gate and internal_names_gate on the entry form
 * field text, written to a temp folder with the app's gate config (the draft itself is never changed).
 */
export function publicTextFacts(app) {
  const files = [join(app.repo, 'README.md'), join(app.repo, 'docs', 'JUDGES.md'), app.entryText];
  const missing = files.filter((f) => !existsSync(f));
  if (missing.length) return { missing, exit: null, output: '' };
  const gates = app.gates ?? join(KIT, 'tools', 'gates');
  const node = (gate, args, cwd) => spawnSync(process.execPath, [join(gates, gate), ...args], { encoding: 'utf8', cwd });
  const outputs = [];
  let exit = 0;
  const note = (r, label) => { exit = Math.max(exit, r.status ?? 1); outputs.push(`${label}: ${`${r.stdout}\n${r.stderr}`.trim()}`); };
  note(node('public_text_gate.mjs', ['--root', app.repo, 'README.md', 'docs/JUDGES.md'], app.repo), 'repo');
  const tmp = mkdtempSync(join(tmpdir(), 'submit-ready-text-'));
  try {
    const cfgFile = join(app.repo, 'kit.gates.json');
    const cfg = existsSync(cfgFile) ? JSON.parse(readFileSync(cfgFile, 'utf8')) : {};
    // The quote source the gate reads (the rules' own words) comes along at its own path.
    if (cfg.publicTextQuoteSource && existsSync(join(app.repo, cfg.publicTextQuoteSource))) {
      mkdirSync(dirname(join(tmp, cfg.publicTextQuoteSource)), { recursive: true });
      writeFileSync(join(tmp, cfg.publicTextQuoteSource), readText(join(app.repo, cfg.publicTextQuoteSource)));
    }
    writeFileSync(join(tmp, 'kit.gates.json'), JSON.stringify({ ...cfg, internalNamesIgnore: ['kit.gates.json', 'tools/'] }));
    const name = basename(app.entryText);
    const fields = fieldText(readText(app.entryText));
    writeFileSync(join(tmp, name), fields);
    // OWED is read from the draft itself (after the first field heading), comments and OWED lines included: a field
    // that still waits on something is not ready, even when the paste step would skip the mark.
    const draft = readText(app.entryText).split(/\r?\n/);
    const firstField = draft.findIndex((l) => l.startsWith('## '));
    const owed = owedLines(draft.map((l, i) => (i < firstField ? '' : l)).join('\n'), name);
    if (owed.length) { exit = Math.max(exit, 1); outputs.push(`entry form fields (${name}): ${owed.length} OWED\n${owed.join('\n')}`); }
    note(node('public_text_gate.mjs', ['--root', tmp, name], tmp), `entry form fields (${name})`);
    note(node('internal_names_gate.mjs', ['--root', tmp], tmp), `entry form fields (${name})`);
  } finally {
    rmSync(tmp, { recursive: true, force: true }); // a folder this run made with mkdtemp, holding only plain files
  }
  return { missing, exit, output: outputs.join('\n') };
}

// ---------- the run ----------
async function main() {
  const argv = process.argv.slice(2);
  const flag = (n) => { const i = argv.indexOf(`--${n}`); return i >= 0 ? argv[i + 1] : undefined; };
  const here = dirname(fileURLToPath(import.meta.url));
  const cfgFile = resolve(flag('apps') ?? join(here, '..', '..', 'configs', 'submit_ready.apps.json'));
  const cfg = JSON.parse(readFileSync(cfgFile, 'utf8'));
  const apps = cfg.apps.filter((a) => !flag('only') || a.name === flag('only'));
  const token = firebaseToken();
  const tokenFiles = appCheckTokenFiles();
  const tokensFile = tokenFiles[0];
  const rows = [];
  for (const app of apps) {
    const pv = token ? await previewFacts(app, token) : { channelUrl: null, mainNote: 'no Firebase login token' };
    const gf = gitFacts(app);
    const key = apiKeyOf(app);
    const served = await tokenFacts(pv.channelUrl, tokensFile, key.apiKey);
    const checks = {
      'live site': checkSite({ url: app.url, home: await status(`${app.url}/`), privacy: await status(`${app.url}/privacy`) }),
      'preview is main': checkPreview(pv),
      'firebase config': checkConfig({ ...key, files: served.scripts, found: served.keyFound }),
      'debug tokens': checkTokens(served),
      'release APK': token ? checkApk(await apkFacts(app, token, cfg.apksigner, cfg.releaseApkDir)) : verdict(false, 'no Firebase login token'),
      'release scan': checkReleaseScan(releaseScanFacts(app, tokenFiles)),
      'secrets in git': checkSecretsInGit(gf),
      'session trailer': checkSessions(gf),
      'public text': checkPublicText(publicTextFacts(app)),
      'app gates': checkAppGates([...runAppGates(app.repo)]),
    };
    for (const [name, v] of Object.entries(checks)) rows.push([app.name, name, v.pass ? 'PASS' : 'FAIL', v.receipt]);
  }
  console.log('| App | Check | Result | Receipt |\n| --- | --- | --- | --- |');
  for (const r of rows) console.log(`| ${r.map((c) => String(c).replace(/\|/g, '/')).join(' | ')} |`);
  const failed = rows.filter((r) => r[2] === 'FAIL').length;
  console.log(`\nsubmit_ready: ${failed ? 'FAIL' : 'PASS'} (${rows.length - failed} of ${rows.length} checks pass)`);
  process.exitCode = failed ? 1 : 0;
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) await main();
