// release_gate: what ships carries no registered App Check debug token, no test model, no debug App Check provider,
// and every shared file the code opens at run time. Token values are never printed: only the file and the offset.
//  web:     the built folder ("releaseScan", a string or a list; default web/dist): tokens and test model strings;
//           the source: no alias of import.meta.env (it makes Vite inline every VITE_ value), and every shared file a
//           fetch() names is in the built folder. An app with web/vite.config.* must use the kit's requireKeys plugin
//           and have a prodGuard entry; prod_guard's three builds then run here (prod_guard.mjs).
//  android: the release APK or AAB ("releaseApk", else android/app/build/outputs/{apk,bundle}/release) is opened and
//           its dex, assets and resources scanned: tokens, a Fake or Demo engine, the debug App Check provider, every
//           shared file the code names, and default_web_client_id when the code reads it (R8 can strip it). A typed
//           answer class must keep its name next to its <class>_MlKitCompanion, in the dex and in R8's mapping.txt
//           ("releaseMapping", else the release build's own): firebase-ai-ondevice looks the class up by name. That
//           mapping.txt must hold no Gson JavaTimeTypeAdapters beside the on device model library (ML Kit genai-prompt).
//  ios:     Swift outside #if DEBUG (tests and Kit/ skipped): no debug App Check provider and no token; the built app
//           holds no kit test module (HybridKitTesting, FakeBackend). With
//           --ios-bundle <built .app folder> (the Mac form) the bundle is scanned for tokens and for each resource
//           the code opens with forResource:withExtension:. Launch flags (screen run switches such as -screen) are
//           read only inside #if DEBUG: none is read in the shipped Swift, and with --ios-bundle the app's own
//           executable holds none of the flag words the code names.
// Usage: node tools/gates/release_gate.mjs [--platform web,android,ios] [--tokens-file a.txt,b.txt] [--ios-bundle dir] [built folder ...]
import { existsSync, readFileSync, readdirSync, statSync } from 'node:fs';
import { join, basename, relative, resolve } from 'node:path';
import { inflateRawSync } from 'node:zlib';
import { loadConfig, finish, readText, walk, appCheckTokenFiles } from './_common.mjs';
import { runProdGuard } from './prod_guard.mjs';

const { root, config, files, flag } = loadConfig();
// Strings that live only in the kit's test models and test runners, and survive minifying.
const MARKERS = ['fake model: no scripted answer', 'scripted error', 'GenerateRequestsPerDayPerProjectPerModel-FreeTier', ...(config.releaseMarkers ?? [])];
const FAKE_CLASS = /[/.$](Fake|Demo)(Engine|Backend|World|Model|Script)(?=[;$\0.])/g;
const DEBUG_PROVIDER = /DebugAppCheckProviderFactory|AppCheckDebugProvider(?:Factory)?\b/;
const SHARED_EXT = /\.(json|txt|csv|md|ttf|otf)$/i;

const tokenFiles = flag('tokens-file')?.split(',') ?? appCheckTokenFiles();
const tokens = [...new Set(tokenFiles.filter((f) => existsSync(f)).flatMap((f) =>
  [...readFileSync(f, 'utf8').matchAll(/\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi)].map((m) => m[0].toLowerCase())))];

const problems = [];
const counts = { web: 0, android: 0, ios: 0, shared: 0, clientId: false };
const asked = flag('platform')?.split(',');
const want = (p, present) => (asked ? asked.includes(p) : present);

/** Offsets of each registered token in a buffer or string, any letter case. Never the value. */
function tokenOffsets(data) {
  const lower = (typeof data === 'string' ? data : data.toString('latin1')).toLowerCase();
  return tokens.map((t) => lower.indexOf(t)).filter((i) => i >= 0);
}
const lineOf = (text, pos) => text.slice(0, pos).split('\n').length;
function scanBytes(label, data) {
  for (const off of tokenOffsets(data)) problems.push(`${label}: holds a registered App Check debug token at offset ${off}`);
  const s = typeof data === 'string' ? data : data.toString('latin1');
  for (const m of MARKERS) if (s.includes(m)) problems.push(`${label}: holds test model code ("${m}")`);
  return s;
}
function listAll(rel) {
  const abs = join(root, rel);
  if (!existsSync(abs)) return [];
  if (!statSync(abs).isDirectory()) return [rel];
  return readdirSync(abs).flatMap((e) => listAll(`${rel}/${e}`));
}
const sharedFiles = existsSync(join(root, 'shared')) ? listAll('shared') : [];
/** The shared/ file a literal path names: shared/<lit>, or a shared file whose path ends with /<lit>. */
function sharedFor(lit) {
  const l = lit.replace(/^\.?\/+/, '').replace(/^shared\//, '');
  if (!SHARED_EXT.test(l) || l.includes('${')) return null;
  return sharedFiles.find((f) => f === `shared/${l}` || f.endsWith(`/${l}`)) ? l : null;
}
const sharedPath = (l) => sharedFiles.find((f) => f === `shared/${l}` || f.endsWith(`/${l}`));

// ---- web ----
const webTargets = files.length ? files : [].concat(config.releaseScan ?? 'web/dist');
if (want('web', existsSync(join(root, 'web')) || config.releaseScan !== undefined || files.length > 0)) {
  const built = [];
  for (const t of webTargets) {
    if (!existsSync(join(root, t))) { problems.push(`${t}: not built yet (nothing to check)`); continue; }
    for (const f of listAll(t)) {
      built.push(f);
      if (!/\.(js|mjs|cjs|html|json|map|txt|css|webmanifest)$/i.test(f)) continue;
      counts.web++;
      scanBytes(f, readFileSync(join(root, f)));
    }
  }
  const src = existsSync(join(root, 'web/src')) ? walk(root, 'web/src').filter((f) => /\.(ts|tsx|js|jsx|mjs)$/.test(f)) : [];
  for (const f of src) {
    const text = readText(join(root, f));
    for (const m of text.matchAll(/=\s*import\.meta\.env(?![\w$.])/g)) {
      problems.push(`${f}:${lineOf(text, m.index)}: an alias of import.meta.env (Vite then puts every VITE_ value in the build; read import.meta.env.VITE_X directly)`);
    }
    for (const m of text.matchAll(/fetch\(\s*[`'"]([^`'"]+)[`'"]/g)) {
      const l = sharedFor(m[1]);
      if (l && !built.some((b) => b.endsWith(`/${l}`))) {
        problems.push(`${sharedPath(l)}: read at run time (${f}:${lineOf(text, m.index)}) but not in ${webTargets.join(', ')}`);
      }
    }
  }

  // The build for judges: no key means no build, and no test model in it (prod_guard.mjs).
  const viteConfig = ['web/vite.config.ts', 'web/vite.config.mts', 'web/vite.config.js', 'web/vite.config.mjs'].find((f) => existsSync(join(root, f)));
  if (viteConfig) {
    if (!/(^|[^\w$])requireKeys\s*\(/m.test(readText(join(root, viteConfig)))) {
      problems.push(`${viteConfig}: no requireKeys plugin (web/kit/requireKeys.mjs): a production build with no Firebase key would still build`);
    }
    if (!config.prodGuard) problems.push('web: no prodGuard entry in kit.gates.json (keys, testMode, markers), so nothing proves the release build holds no test model');
    else for (const f of runProdGuard(root, config.prodGuard).fails) problems.push(`prod_guard: ${f}`);
  }
}

// ---- android ----
const androidSrc = 'android/app/src/main';
if (want('android', existsSync(join(root, androidSrc)))) {
  const code = existsSync(join(root, androidSrc)) ? walk(root, androidSrc).filter((f) => /\.(kt|java)$/.test(f)).map((f) => ({ f, text: readText(join(root, f)) })) : [];
  const archives = config.releaseApk !== undefined ? [].concat(config.releaseApk)
    : ['android/app/build/outputs/apk/release', 'android/app/build/outputs/bundle/release'].flatMap((d) => listAll(d).filter((f) => /\.(apk|aab)$/i.test(f)));
  if (!archives.length) problems.push('android: no release APK or AAB built (android/app/build/outputs/apk/release or bundle/release)');
  const named = [];
  for (const { f, text } of code) {
    for (const m of text.matchAll(/"([^"\n$]+)"/g)) { const l = sharedFor(m[1]); if (l) named.push({ l, where: `${f}:${lineOf(text, m.index)}` }); }
  }
  const readsClientId = code.some((c) => c.text.includes('default_web_client_id'));
  counts.shared += new Set(named.map((n) => n.l)).size;
  counts.clientId = readsClientId;
  // R8's mapping.txt ("releaseMapping", else the release build's own): an answer class renamed while its
  // _MlKitCompanion keeps its name makes every typed device read throw (firebase-ai-ondevice looks it up by name).
  const mapping = [].concat(config.releaseMapping ?? ['android/app/build/outputs/mapping/release/mapping.txt',
    'android/app/build/intermediates/mapping/release/minifyReleaseWithR8/mapping.txt']).find((m) => existsSync(join(root, m)));
  if (mapping) {
    const renamed = new Map();
    const companions = [];
    for (const m of readFileSync(join(root, mapping), 'utf8').matchAll(/^(\S+) -> (\S+):\s*$/gm)) {
      renamed.set(m[1], m[2]);
      if (m[1].endsWith('_MlKitCompanion')) companions.push(m[1].slice(0, -'_MlKitCompanion'.length));
    }
    // The on device model library loads this Gson class by name from its own copy of Gson and casts it. Only R8's
    // mapping can tell: the library's own string for the name stays in the dex either way.
    const adapters = 'com.google.gson.internal.bind.JavaTimeTypeAdapters';
    if (renamed.has(adapters) && [...renamed.keys()].some((k) => k.startsWith('com.google.android.gms.internal.mlkit_genai_prompt.'))) {
      problems.push(`${mapping}: holds ${adapters} beside the on device model library (its load by name then throws on every typed device read in a release build; hold com.google.code.gson:gson at 2.13.2)`);
    }
    for (const base of companions) {
      const to = renamed.get(base);
      if (to && to !== base) problems.push(`${mapping}: ${base} is renamed to ${to} in mapping.txt while ${base}_MlKitCompanion keeps its name (firebase-ai-ondevice looks it up by name, so typed device reads fail; keep its name)`);
    }
  }
  for (const a of archives) {
    const abs = join(root, a);
    if (!existsSync(abs)) { problems.push(`${a}: not built yet`); continue; }
    const name = basename(a);
    let entries;
    try { entries = readZip(readFileSync(abs)); } catch (e) { problems.push(`${a}: could not open (${e.message})`); continue; }
    let clientId = false;
    for (const e of entries) {
      if (/\.so$/.test(e.name) || e.size > 200 * 2 ** 20) continue;
      counts.android++;
      const data = e.data();
      const s = scanBytes(`${name}!${e.name}`, data);
      if (/\.dex$/.test(e.name)) {
        for (const m of new Set([...s.matchAll(FAKE_CLASS)].map((x) => x[1] + x[2]))) problems.push(`${name}!${e.name}: holds ${m}`);
        if (DEBUG_PROVIDER.test(s)) problems.push(`${name}!${e.name}: holds the debug App Check provider`);
      }
      if (/resources\.(arsc|pb)$/.test(e.name) && (s.includes('default_web_client_id') || data.toString('utf16le').includes('default_web_client_id'))) clientId = true;
    }
    // A typed answer's class must keep its name next to its _MlKitCompanion (firebase-ai-ondevice looks it up by name).
    const dexText = entries.filter((e) => /\.dex$/.test(e.name)).map((e) => ({ name: e.name, s: e.data().toString('latin1') }));
    const all = dexText.map((d) => d.s).join('\0');
    for (const { name: dn, s } of dexText) {
      for (const base of new Set([...s.matchAll(/L([\w/$]+)_MlKitCompanion;/g)].map((x) => x[1]))) {
        if (!all.includes(`L${base};`)) problems.push(`${name}!${dn}: holds ${base.replace(/\//g, '.')}_MlKitCompanion but not ${base.replace(/\//g, '.')} (R8 renamed it; firebase-ai-ondevice looks it up by name, so typed device reads fail; keep its name)`);
      }
    }
    for (const { l, where } of named) {
      if (!entries.some((e) => e.name.endsWith(`/${l}`))) problems.push(`${sharedPath(l)}: read at run time (${where}) but not in ${name}`);
    }
    if (readsClientId && !clientId) problems.push(`${name}: default_web_client_id is read by the code but not in the resources (R8 or resource shrinking removed it)`);
  }
}

// ---- ios ----
if (want('ios', existsSync(join(root, 'ios')))) {
  // Swift and Objective-C (or C) both ship in the app: both are read.
  const swift = existsSync(join(root, 'ios')) ? walk(root, 'ios').filter((f) => /\.(swift|m|mm|h|c)$/.test(f) && !/(^|\/)(\w*Tests|Kit|Preview Content)\//.test(f)) : [];
  const opens = [];
  // The vendored kit ships too: its sources (not its tests) are read for the debug provider.
  const kit = existsSync(join(root, 'ios')) ? walk(root, 'ios').filter((f) => /(^|\/)Kit\/Sources\/.*\.(swift|m|mm|h|c)$/.test(f)) : [];
  for (const f of kit) {
    stripDebug(readText(join(root, f))).split('\n').forEach((l, i) => { if (DEBUG_PROVIDER.test(l)) problems.push(`${f}:${i + 1}: the debug App Check provider outside #if DEBUG`); });
  }
  // A launch flag is a "-word" literal on a line that reads the launch arguments (value("-x"), has("-x"), arguments).
  const FLAG_READ = /\b(value|has|firstIndex)\s*\(|\barguments\b/;
  const flagsIn = (text) => text.split('\n').filter((l) => FLAG_READ.test(l)).flatMap((l) => [...l.matchAll(/"(-[A-Za-z][A-Za-z0-9]*)"/g)].map((m) => m[1]));
  const launchFlags = new Set();
  // The shipped readers: each func or var whose shipped body reads the arguments. A release Launch whose value() is a
  // plain nil reads none, so its call sites obey no flag.
  const readers = new Set();
  const shippedText = swift.map((f) => [f, stripDebug(readText(join(root, f)))]);
  for (const [, text] of shippedText) {
    let owner = null;
    for (const l of text.split('\n')) {
      const d = l.match(/\b(?:func|var)\s+(\w+)/);
      if (d) owner = d[1];
      if (/\.arguments\b/.test(l) && owner) readers.add(owner);
    }
  }
  const reads = (l) => /\.arguments\b/.test(l) || [...readers].some((r) => new RegExp(`\\b${r}\\b`).test(l));
  for (const [f, text] of shippedText) {
    for (const x of flagsIn(readText(join(root, f)))) launchFlags.add(x);
    text.split('\n').forEach((l, i) => {
      if (reads(l)) for (const x of [...l.matchAll(/"(-[A-Za-z][A-Za-z0-9]*)"/g)].map((m) => m[1])) problems.push(`${f}:${i + 1}: the launch flag ${x} is read outside #if DEBUG, so a release build obeys it`);
    });
  }
  for (const f of swift) {
    counts.ios++;
    const shipped = stripDebug(readText(join(root, f)));
    shipped.split('\n').forEach((l, i) => { if (DEBUG_PROVIDER.test(l)) problems.push(`${f}:${i + 1}: the debug App Check provider outside #if DEBUG`); });
    scanBytes(f, shipped);
    for (const m of shipped.matchAll(/forResource:\s*"([^"]+)"\s*,\s*withExtension:\s*"([^"]+)"/g)) opens.push({ file: `${m[1]}.${m[2]}`, where: `${f}:${lineOf(shipped, m.index)}` });
  }
  // A full path (Xcode builds into derived data) is read relative to the app folder, as the rest of the gate reads paths.
  const bundle = flag('ios-bundle') && relative(root, resolve(root, flag('ios-bundle'))).split('\\').join('/'); // forward slashes on Windows too
  if (bundle) {
    if (!existsSync(join(root, bundle))) problems.push(`${bundle}: no such built app folder`);
    else {
      const all = listAll(bundle);
      for (const f of all) {
        const st = statSync(join(root, f));
        if (st.size > 200 * 2 ** 20) continue;
        counts.ios++;
        const s = scanBytes(f, readFileSync(join(root, f)));
        // The Firebase SDK's own classes (FIR, GAC names) are in every Firebase app; the sources above carry this check.
        if (DEBUG_PROVIDER.test(s.replace(/(FIR|GAC)AppCheckDebugProvider\w*/g, ''))) problems.push(`${f}: holds the debug App Check provider`);
        // The kit's test module (the scripted model) must not ship: its Swift names carry the module name.
        if (/HybridKitTesting|\bFakeBackend\b|11FakeBackend/.test(s)) problems.push(`${f}: links the kit test module (HybridKitTesting), the scripted model ships`);
      }
      for (const o of opens) if (!all.some((f) => basename(f) === o.file)) problems.push(`${o.file}: opened by the code (${o.where}) but not in ${bundle}`);
      // The app's own executable (and a debug dylib, which only a debug build has): a flag word in it is a flag that ships.
      const exe = basename(bundle).replace(/\.app$/, '');
      for (const f of [`${bundle}/${exe}`, `${bundle}/${exe}.debug.dylib`].filter((x) => existsSync(join(root, x)))) {
        const s = readFileSync(join(root, f)).toString('latin1');
        // Swift keeps a word of 15 bytes or less inside the code, not in the text table: on x86_64 its first 8 bytes sit
        // right after a movabs opcode (48 or 49, then B8 to BF). An arm64 only build splits it into 2 byte pieces that
        // no search finds, so the shipped Swift check above is the one that covers a device build.
        const esc = (t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        for (const x of launchFlags) {
          if (s.includes(`\0${x}\0`) || new RegExp(`[\\x48\\x49][\\xb8-\\xbf]${esc(x.slice(0, 8))}`).test(s)) problems.push(`${f}: holds the launch flag ${x}, so a release build obeys it`);
        }
      }
    }
  }
}

/** The entries of a zip file (an APK or AAB): name, size and a reader. */
function readZip(buf) {
  let e = buf.length - 22;
  const stop = Math.max(0, buf.length - 65557);
  while (e >= stop && buf.readUInt32LE(e) !== 0x06054b50) e--;
  if (e < stop) throw new Error('no zip end record');
  const count = buf.readUInt16LE(e + 10);
  let p = buf.readUInt32LE(e + 16);
  const out = [];
  for (let i = 0; i < count; i++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) throw new Error(`bad zip entry ${i}`);
    const method = buf.readUInt16LE(p + 10);
    const csize = buf.readUInt32LE(p + 20);
    const size = buf.readUInt32LE(p + 24);
    const nlen = buf.readUInt16LE(p + 28);
    const local = buf.readUInt32LE(p + 42);
    const name = buf.toString('utf8', p + 46, p + 46 + nlen);
    p += 46 + nlen + buf.readUInt16LE(p + 30) + buf.readUInt16LE(p + 32);
    out.push({ name, size, data: () => {
      const s = local + 30 + buf.readUInt16LE(local + 26) + buf.readUInt16LE(local + 28);
      const raw = buf.subarray(s, s + csize);
      return method === 0 ? raw : inflateRawSync(raw);
    } });
  }
  return out;
}

/** Swift with what does not ship blanked (same length): #if DEBUG branches, #if !DEBUG's #else, #Preview blocks. */
function stripDebug(text) {
  const lines = text.split('\n');
  const stack = [];
  const blank = () => (stack.length ? stack[stack.length - 1].blank : false);
  let preview = 0;
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i];
    let m;
    if ((m = l.match(/^\s*#(if|ifdef|ifndef)\s+(.*?)\s*(\/\/.*)?$/))) {
      // Debug only: DEBUG alone, or DEBUG && more. DEBUG || more builds in release too, so it is read as shipped.
      const cond = m[1] === 'ifdef' ? 'DEBUG' === m[2] && 'DEBUG' : m[1] === 'ifndef' ? 'DEBUG' === m[2] && '!DEBUG' : m[2];
      const kind = typeof cond === 'string' && /^DEBUG\b/.test(cond) && !cond.includes('||') && (cond === 'DEBUG' || /^DEBUG\s*&&/.test(cond)) ? 'debug'
        : cond === '!DEBUG' || /^!\s*DEBUG$/.test(String(cond)) ? 'notdebug' : 'other';
      const parent = blank();
      stack.push({ kind, parent, blank: parent || kind === 'debug' });
    } else if (/^\s*#(elseif|else)\b/.test(l) && stack.length) {
      const top = stack[stack.length - 1];
      top.blank = top.parent || top.kind === 'notdebug';
    } else if (/^\s*#endif\b/.test(l) && stack.length) {
      stack.pop();
    } else if (blank()) {
      lines[i] = l.replace(/[^\r]/g, ' ');
      continue;
    }
    if (/^\s*#Preview\b/.test(l) || preview > 0) {
      preview += (l.match(/\{/g) ?? []).length - (l.match(/\}/g) ?? []).length;
      lines[i] = l.replace(/[^\r]/g, ' ');
      if (preview <= 0) preview = 0;
    }
  }
  return lines.join('\n');
}

const seen = [...new Set(problems)];
finish('release_gate', seen, `web ${counts.web} built files, android ${counts.android} archive entries, ios ${counts.ios} files; ${tokens.length} registered tokens checked; android: ${counts.shared} shared files the code names found in the build${counts.clientId ? ', default_web_client_id kept' : ''}`);
