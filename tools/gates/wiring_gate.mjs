// wiring_gate: the app's model features are real, not a mock. Per platform (web, android):
//  1. feature-no-caller   every registered model feature has a call (feature id as a call argument) that a screen
//                         reaches, function by function. A function only a test calls does not count.
//  2. model-name-in-ui    no model id (gemini-2.5-flash and the like) is typed in screen code.
//  3. fixed-date          no fixed date (2026-11-17) in code that ships. Test and dev files are skipped.
//  Unused check functions (checkF1 and the like with no caller) are listed as WARN; they do not fail the gate.
// Why: an Android app passed its tests with the router set up and no screen calling it (17 Nov).
// Usage: node tools/gates/wiring_gate.mjs [--platform web,android] [--changed <base ref>] [--json]
//  --changed checks only the platforms the change touches (git diff against the base, plus files not committed).
// Config (kit.gates.json): "wiring": { "web": [...roots], "android": [...roots] };
//  "wiringAllow": [{ "rule", "file", "text"?, "why" }]  (each allowed problem is printed with its why).
// Exit: 0 pass, 1 fail, 2 setup error.
import { execFileSync } from 'node:child_process';
import { loadConfig, repoFiles, read } from './_common.mjs';

const { root, config, flag } = loadConfig();
const json = process.argv.includes('--json');
const out = [];
const say = (s) => { if (!json) console.log(s); else out.push(s); };

const ROOTS = {
  web: config.wiring?.web ?? ['web/src', 'shared'],
  android: config.wiring?.android ?? ['android/app/src/main'],
};
const EXT = { web: /\.(ts|tsx|js|jsx|mjs)$/, android: /\.kt$/ };
// Test code: these folders, these names. Never shipped to a person, or only in test builds.
const TEST_PATH = /(^|\/)(tests?|__tests__|e2e|fixtures|testing|dev|androidTest|testFixtures|mocks?)\//i;
const TEST_NAME = /(\.test\.|\.spec\.|Test\.kt$|Tests\.kt$|(^|\/)[^/]*(fake|demo|mock|stub|seed|testModel)[^/]*$)/i;
const isTest = (f) => TEST_PATH.test(f) || TEST_NAME.test(f) || /(^|\/)src\/test\//.test(f);
const isUi = (p, f, text) => (p === 'web'
  ? /\.(tsx|jsx)$/.test(f) || /(^|\/)(screens|ui|components|pages|routes|views)\//.test(f)
  : /(^|\/)(ui|screens)\//.test(f) || /@Composable\b/.test(text));
const MODES = 'ONLY_ON_DEVICE|PREFER_ON_DEVICE|ONLY_IN_CLOUD|PREFER_IN_CLOUD';
const MODEL_ID = /\b(?:gemini|gemma|imagen|veo|gpt|claude|llama|mistral)-\d[\w.]*(?:-[\w.]+)*/i;
const ISO_DATE = /^\d{4}-[01]\d-[0-3]\d(?:[T ][\d:.]+Z?)?$/;
const KEYWORDS = new Set(['if', 'for', 'while', 'switch', 'catch', 'return', 'when', 'function', 'typeof', 'new', 'await',
  'super', 'this', 'else', 'do', 'try', 'throw', 'case', 'in', 'of', 'is', 'as', 'fun', 'constructor', 'init', 'get', 'set',
  'import', 'export', 'delete', 'void', 'yield', 'with', 'object', 'class', 'val', 'var', 'let', 'const']);

// ---- a small code reader: blanks comments and string contents (keeps line breaks), keeps plain string values ----
function scan(src, lang) {
  const code = src.split('');
  const strings = [];
  const n = src.length;
  const blank = (a, b) => { for (let k = a; k < b; k++) if (code[k] !== '\n' && code[k] !== '\r') code[k] = ' '; };
  const holes = []; // open interpolations: { q, depth, start, raw }
  let depth = 0;
  let i = 0;
  let prevSig = ''; // last code character that is not a space (for regex literals)
  // Reads a string body from pos; returns the next code position. Stops at an interpolation and records it.
  const body = (pos, q, start, raw) => {
    let j = pos;
    let plain = true;
    let value = '';
    for (;;) {
      if (j >= n) { blank(start, n); return n; }
      const c = src[j];
      if (c === '\\' && !raw) { value += src[j + 1] ?? ''; j += 2; continue; }
      if ((q === '"' || q === "'") && !raw && c === '\n') return -1; // not a string: a lone quote in screen text
      if (raw ? src.startsWith('"""', j) : c === q) {
        const end = j + (raw ? 3 : 1);
        blank(start, end);
        if (plain && start === pos - (raw ? 3 : 1)) strings.push({ start, end, value });
        return end;
      }
      const interp = (q === '`' && c === '$' && src[j + 1] === '{') || (lang === 'android' && q === '"' && c === '$' && src[j + 1] === '{');
      if (interp) {
        blank(start, j + 2);
        holes.push({ q, depth, raw });
        depth++;
        return j + 2;
      }
      value += c;
      j++;
      if (!raw && q !== '`' && c === '$') plain = plain && true;
    }
  };
  while (i < n) {
    const c = src[i];
    const d = src[i + 1];
    if (c === '/' && d === '/') { const e = src.indexOf('\n', i); const end = e < 0 ? n : e; blank(i, end); i = end; continue; }
    if (c === '/' && d === '*') { const e = src.indexOf('*/', i + 2); const end = e < 0 ? n : e + 2; blank(i, end); i = end; continue; }
    if (c === '}' && holes.length && holes[holes.length - 1].depth === depth - 1) {
      const h = holes.pop();
      depth--;
      code[i] = ' ';
      const r = body(i + 1, h.q, i, h.raw);
      i = r < 0 ? i + 1 : r;
      continue;
    }
    if (lang === 'web' && c === '/' && (prevSig === '' || '(,=:[!&|?{};+-*%~^'.includes(prevSig))) {
      // a regex literal: skip it so quotes inside do not start strings
      let j = i + 1;
      let cls = false;
      while (j < n && src[j] !== '\n') {
        if (src[j] === '\\') { j += 2; continue; }
        if (src[j] === '[') cls = true; else if (src[j] === ']') cls = false; else if (src[j] === '/' && !cls) break;
        j++;
      }
      if (src[j] === '/') { blank(i, j + 1); i = j + 1; prevSig = 'x'; continue; }
    }
    // A quote right after a letter is screen text (Don't), never the start of a string in code.
    if ((c === '"' || c === "'") && /[A-Za-z0-9]/.test(src[i - 1] ?? '')) { i++; continue; }
    if (c === '"' || c === "'" || c === '`') {
      const raw = lang === 'android' && src.startsWith('"""', i);
      const q = raw ? '"' : c;
      const r = body(i + (raw ? 3 : 1), q, i, raw);
      if (r < 0) { i++; continue; }
      i = r;
      prevSig = 'x';
      continue;
    }
    if (c === '{') depth++;
    else if (c === '}') depth--;
    if (!/\s/.test(c)) prevSig = c;
    i++;
  }
  return { code: code.join(''), strings };
}

function brackets(code) {
  const match = new Map();
  const stack = [];
  const open = { '(': ')', '[': ']', '{': '}' };
  for (let i = 0; i < code.length; i++) {
    const c = code[i];
    if (open[c]) stack.push(i);
    else if (c === ')' || c === ']' || c === '}') {
      for (let k = stack.length - 1; k >= 0; k--) {
        if (open[code[stack[k]]] === c) { match.set(stack[k], i); stack.length = k; break; }
      }
    }
  }
  return match;
}

const lineOf = (text, pos) => { let l = 1; for (let k = 0; k < pos; k++) if (text[k] === '\n') l++; return l; };
const lineStart = (text, pos) => text.lastIndexOf('\n', pos - 1) + 1;
const indentAt = (text, pos) => { const s = lineStart(text, pos); let k = s; while (text[k] === ' ' || text[k] === '\t') k++; return k - s; };

// End of an expression body (no braces): the next line that is not deeper than the header line.
function exprEnd(code, from, headerIndent) {
  let k = code.indexOf('\n', from);
  while (k >= 0 && k < code.length) {
    const next = code.indexOf('\n', k + 1);
    const line = code.slice(k + 1, next < 0 ? code.length : next);
    if (line.trim() && indentAt(code, k + 1) <= headerIndent && !/^\s*[.?:)\]}]/.test(line)) return k;
    if (next < 0) return code.length;
    k = next;
  }
  return code.length;
}

// After a parameter list: skips a return type, then finds `{` (block body), `=>` (arrow) or `=` (Kotlin expression).
function bodyAfter(code, close, kind, match, headerIndent) {
  let k = close + 1;
  while (/\s/.test(code[k] ?? '')) k++;
  if (code[k] === ':') {
    let d = 0;
    for (k++; k < code.length; k++) {
      const c = code[k];
      if ('(<['.includes(c)) d++;
      else if (')>]'.includes(c) && !(c === '>' && code[k - 1] === '=')) d--;
      else if (d === 0 && (c === '{' || (c === '=' && code[k + 1] === '>') || (kind === 'kt' && c === '='))) break;
      else if (d === 0 && (c === ';' || (c === '\n' && kind !== 'kt' && code.slice(k).match(/^\n\s*[{=]/) === null && false))) return null;
      if (d < 0) return null;
    }
  }
  if (code[k] === '=' && code[k + 1] === '>') {
    if (kind === 'kt') return null;
    k += 2;
    while (/\s/.test(code[k] ?? '')) k++;
    if (code[k] === '{' && match.has(k)) return [k, match.get(k)];
    return [k, exprEnd(code, k, headerIndent)];
  }
  if (code[k] === '{' && kind !== 'arrow' && match.has(k)) return [k, match.get(k)];
  if (kind === 'kt' && code[k] === '=') return [k, exprEnd(code, k, headerIndent)];
  return null;
}

// Named functions with their body span.
function headers(code, lang, match) {
  const out = [];
  const add = (name, nameAt, paren, kind) => {
    if (!name || KEYWORDS.has(name) || !match.has(paren)) return;
    const b = bodyAfter(code, match.get(paren), kind, match, indentAt(code, nameAt));
    if (b) out.push({ name, nameAt, start: b[0], end: b[1] });
  };
  const run = (re, kind) => {
    const rd = new RegExp(re.source, 'gd'); // d: the index of the name group
    for (let m; (m = rd.exec(code));) {
      add(m[1], m.indices[1][0], m.index + m[0].length - 1, kind);
      rd.lastIndex = m.index + 1; // headers may overlap (a method inside a class line)
    }
  };
  if (lang === 'android') {
    run(/\bfun\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+?\.)?([A-Za-z_]\w*)\s*\(/g, 'kt');
  } else {
    run(/\bfunction\b\s*\*?\s*([A-Za-z_$][\w$]*)\s*(?:<[^>{}()]*>)?\s*\(/g, 'block');
    run(/([A-Za-z_$][\w$]*)\s*(?::[^=;\n()]*?)?=\s*(?:async\s*)?(?:<[^>{}()]*>\s*)?\(/g, 'arrow');
    run(/([A-Za-z_$][\w$]*)\s*(?::[^=;\n()]*?)?=\s*(?:async\s*)?function\b\s*\*?\s*[\w$]*\s*\(/g, 'block');
    run(/([A-Za-z_$][\w$]*)\s*:\s*(?:async\s*)?\(/g, 'arrow');
    run(/(?:^|[\n;{}])[ \t]*(?:(?:public|private|protected|static|readonly|async|override|abstract)\s+)*([A-Za-z_$][\w$]*)\s*(?:<[^>{}()]*>)?\s*\(/g, 'block');
    // single parameter arrow: name = x => ...
    const re = /([A-Za-z_$][\w$]*)\s*=\s*(?:async\s+)?[A-Za-z_$][\w$]*\s*=>\s*/g;
    for (let m; (m = re.exec(code));) {
      const k = m.index + m[0].length;
      const end = code[k] === '{' && match.has(k) ? match.get(k) : exprEnd(code, k, indentAt(code, m.index));
      if (!KEYWORDS.has(m[1])) out.push({ name: m[1], nameAt: m.index, start: k, end });
    }
  }
  return out;
}

// The innermost named function whose body holds pos.
const ownerAt = (hs, pos) => hs.filter((h) => h.start <= pos && pos < h.end).sort((a, b) => (a.end - a.start) - (b.end - b.start))[0] ?? null;

// Is the text at [s, e) an argument of a call (not a comparison, not inside an arrow or a list)?
function callArg(code, s, e, lang, callees = []) {
  let d = 0;
  let k = s - 1;
  for (; k >= 0; k--) {
    const c = code[k];
    if (c === ')' || c === ']' || c === '}') d++;
    else if (c === '(' || c === '[' || c === '{') { if (d === 0) break; d--; }
  }
  if (k < 0 || code[k] !== '(') return false;
  const between = code.slice(k + 1, s);
  if (/=>/.test(between) || /->/.test(between)) return false;
  const before = code.slice(Math.max(0, s - 6), s).trimEnd();
  const after = code.slice(e, e + 6).trimStart();
  if (/(===|!==|==|!=)$/.test(before) || /^(===|!==|==|!=)/.test(after)) return false;
  let j = k - 1;
  while (j >= 0 && /\s/.test(code[j])) j--;
  if (code[j] === '>') { let g = 0; for (; j >= 0; j--) { if (code[j] === '>') g++; else if (code[j] === '<' && --g === 0) { j--; break; } } }
  while (j >= 0 && /\s/.test(code[j])) j--;
  if (code[j] === ')' || code[j] === ']') return true;
  const m = code.slice(0, j + 1).match(/([A-Za-z_$][\w$]*)$/);
  if (!m || KEYWORDS.has(m[1]) || callees.includes(m[1])) return false;
  return true;
}

function loadPlatform(p) {
  const all = repoFiles(root).filter((f) => ROOTS[p].some((r) => f === r || f.startsWith(`${r}/`)) && EXT[p].test(f));
  const files = all.filter((f) => !isTest(f)).map((f) => {
    const text = read(root, f);
    const s = scan(text, p);
    const match = brackets(s.code);
    return { f, text, ...s, match, hs: headers(s.code, p, match), ui: isUi(p, f, text) };
  });
  return { files, skipped: all.length - files.length };
}

function features(p, files) {
  const out = [];
  for (const file of files) {
    if (p === 'web') {
      for (const s of file.strings) {
        if (!/\bid\s*:\s*$/.test(file.code.slice(Math.max(0, s.start - 20), s.start))) continue;
        const rest = file.text.slice(s.end, s.end + 240);
        const close = rest.indexOf('}');
        if (new RegExp(`mode\\s*:\\s*['"](${MODES})['"]`).test(close < 0 ? rest : rest.slice(0, close))) {
          out.push({ id: s.value, label: s.value, file: file.f, line: lineOf(file.text, s.start), match: { str: s.value } });
        }
      }
    } else {
      const re = new RegExp(`\\bFeature\\(\\s*`, 'g');
      for (let m; (m = re.exec(file.code));) {
        // The regex ate the blanked string too: step back to just after "Feature(" and skip real spaces only.
        let at = m.index + m[0].indexOf('(') + 1;
        while (/\s/.test(file.text[at] ?? '')) at++;
        const str = file.strings.find((s) => s.start === at);
        const rest = file.code.slice(at, at + 200);
        let label;
        let match;
        let after;
        if (str) { label = `"${str.value}"`; match = { str: str.value }; after = file.code.slice(str.end, str.end + 120); }
        else {
          const id = rest.match(/^([A-Za-z_][\w.]*)/);
          if (!id) continue;
          label = id[1]; match = { token: id[1] }; after = rest.slice(id[1].length, id[1].length + 120);
        }
        if (!new RegExp(`^\\s*,\\s*(?:Mode\\.)?(${MODES})\\b`).test(after)) continue;
        out.push({ id: label, label, file: file.f, line: lineOf(file.text, m.index), match });
      }
    }
  }
  return out;
}

function sitesOf(p, files, feat) {
  const out = [];
  const callees = p === 'android' ? ['Feature'] : ['FeatureSpec'];
  for (const file of files) {
    if (feat.match.str !== undefined) {
      for (const s of file.strings) if (s.value === feat.match.str && callArg(file.code, s.start, s.end, p, callees)) out.push({ file, pos: s.start });
    } else {
      const re = new RegExp(`(?<![\\w.])${feat.match.token.replace(/\./g, '\\.')}(?![\\w])`, 'g');
      for (let m; (m = re.exec(file.code));) if (callArg(file.code, m.index, m.index + m[0].length, p, callees)) out.push({ file, pos: m.index });
    }
  }
  return out;
}

// From a call, follows callers by function name up to a screen. Returns { ui, chain }.
function trace(files, site, refsCache) {
  const where = (file, pos) => `${file.f}:${lineOf(file.text, pos)}`;
  if (site.file.ui) return { ui: where(site.file, site.pos), chain: [] };
  const first = ownerAt(site.file.hs, site.pos);
  if (!first) return { ui: null, chain: [`${where(site.file, site.pos)} (not inside a named function)`] };
  const seen = new Set();
  const queue = [{ name: first.name, chain: [`${where(site.file, site.pos)} in ${first.name}`] }];
  let last = queue[0].chain;
  while (queue.length) {
    const { name, chain } = queue.shift();
    if (seen.has(name) || chain.length > 10) continue;
    seen.add(name);
    last = chain;
    for (const r of refs(files, name, refsCache)) {
      if (r.file.ui) return { ui: where(r.file, r.pos), chain };
      const o = ownerAt(r.file.hs, r.pos);
      if (o && !seen.has(o.name)) queue.push({ name: o.name, chain: [...chain, `${where(r.file, r.pos)} in ${o.name}`] });
    }
  }
  return { ui: null, chain: last };
}

function refs(files, name, cache) {
  if (cache.has(name)) return cache.get(name);
  const out = [];
  const re = new RegExp(`(?<![\\w$])${name.replace(/\$/g, '\\$')}(?![\\w$])`, 'g');
  for (const file of files) {
    const defs = new Set(file.hs.filter((h) => h.name === name).map((h) => h.nameAt));
    for (let m; (m = re.exec(file.code));) {
      const ls = lineStart(file.code, m.index);
      if (/^\s*import\b/.test(file.code.slice(ls, m.index))) continue;
      if (/\b(fun|function)\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+?\.)?$/.test(file.code.slice(Math.max(ls, m.index - 80), m.index))) continue;
      if ([...defs].some((d) => Math.abs(d - m.index) < name.length + 2 && file.code.indexOf(name, d) === m.index)) continue;
      // a definition: name followed by its parameter list and a body
      const own = file.hs.find((h) => file.code.indexOf(name, h.nameAt) === m.index && h.name === name);
      if (own) continue;
      out.push({ file, pos: m.index });
    }
  }
  cache.set(name, out);
  return out;
}

const CHECK_NAME = /^(check|verify|validate)[A-Z0-9_]|^findQuote$|^readyCheck$/;

function checkPlatform(p) {
  const { files, skipped } = loadPlatform(p);
  const problems = [];
  const warns = [];
  if (!files.length) return { p, files: 0, problems, warns, feats: 0, skipped };
  const cache = new Map();
  const feats = features(p, files);
  for (const feat of feats) {
    const sites = sitesOf(p, files, feat);
    const traced = sites.map((s) => trace(files, s, cache));
    if (traced.some((t) => t.ui)) continue;
    const how = sites.length
      ? traced.map((t) => `${t.chain.join(' <- ')} <- (no caller)`).join('; ')
      : 'no call passes this feature to the router';
    problems.push({ platform: p, rule: 'feature-no-caller', file: feat.file, line: feat.line, text: feat.label,
      detail: `feature ${feat.label} (${feat.file}:${feat.line}): no screen reaches it. ${how}` });
  }
  for (const file of files) {
    if (file.ui) {
      const seenLines = new Set();
      for (const s of file.strings) {
        const m = s.value.match(MODEL_ID);
        if (m) { const l = lineOf(file.text, s.start); seenLines.add(l); problems.push({ platform: p, rule: 'model-name-in-ui', file: file.f, line: l, text: m[0], detail: `model name in screen code: ${file.f}:${l} ${m[0]}` }); }
      }
      const re = new RegExp(MODEL_ID.source, 'gi');
      for (let m; (m = re.exec(file.code));) {
        const l = lineOf(file.text, m.index);
        if (!seenLines.has(l)) problems.push({ platform: p, rule: 'model-name-in-ui', file: file.f, line: l, text: m[0], detail: `model name in screen code: ${file.f}:${l} ${m[0]}` });
      }
    }
    for (const s of file.strings) {
      if (ISO_DATE.test(s.value)) {
        const l = lineOf(file.text, s.start);
        problems.push({ platform: p, rule: 'fixed-date', file: file.f, line: l, text: s.value, detail: `fixed date in shipped code: ${file.f}:${l} ${s.value}` });
      }
    }
    const re = /\b(?:new Date|Date\.UTC|LocalDate\.of|LocalDateTime\.of)\(\s*20\d\d\b/g;
    for (let m; (m = re.exec(file.code));) {
      const l = lineOf(file.text, m.index);
      problems.push({ platform: p, rule: 'fixed-date', file: file.f, line: l, text: m[0], detail: `fixed date in shipped code: ${file.f}:${l} ${m[0]}` });
    }
    for (const h of file.hs) {
      if (!CHECK_NAME.test(h.name)) continue;
      if (refs(files, h.name, cache).length === 0) warns.push(`WARN [${p}] check function used by nothing: ${h.name} (${file.f}:${lineOf(file.text, h.nameAt)})`);
    }
  }
  return { p, files: files.length, problems, warns, feats: feats.length, skipped };
}

// ---- which platforms ----
let platforms = ['web', 'android'];
const pick = flag('platform');
if (pick) {
  platforms = pick.split(',').map((s) => s.trim()).filter(Boolean);
  const bad = platforms.filter((x) => !ROOTS[x]);
  if (bad.length) { console.log(`wiring_gate: setup error: unknown platform ${bad.join(', ')} (web, android)`); process.exit(2); }
}
const base = flag('changed');
if (base) {
  let changed = [];
  try {
    const git = (...a) => execFileSync('git', ['-c', 'safe.directory=*', ...a], { cwd: root, encoding: 'utf8' });
    changed = [...git('diff', '--name-only', base).split('\n'), ...git('ls-files', '--others', '--exclude-standard').split('\n')].filter(Boolean);
  } catch (e) {
    console.log(`wiring_gate: setup error: git diff against ${base} failed (${String(e.message).split('\n')[0]})`);
    process.exit(2);
  }
  platforms = platforms.filter((p) => changed.some((f) => ROOTS[p].some((r) => f.startsWith(`${r}/`)) || (p === 'android' && f.startsWith('android/'))));
  if (!platforms.length) { say('wiring_gate: nothing to check (the change touches no web or android code)'); if (json) console.log(JSON.stringify({ platforms: [], problems: [], log: out })); process.exit(0); }
}

const allow = config.wiringAllow ?? [];
const noWhy = allow.filter((a) => !a.why || !a.rule || !a.file);
if (noWhy.length) { console.log(`wiring_gate: setup error: each wiringAllow entry needs rule, file and why (${JSON.stringify(noWhy[0])})`); process.exit(2); }
const allowedBy = (pr) => allow.find((a) => a.rule === pr.rule && a.file === pr.file && (!a.text || pr.text?.includes(a.text) || pr.detail.includes(a.text)) && (!a.platform || a.platform === pr.platform));

let failed = false;
const rows = [];
for (const p of platforms) {
  const r = checkPlatform(p);
  if (!r.files) { say(`wiring_gate [${p}]: no code (${ROOTS[p].join(', ')})`); continue; }
  const real = [];
  for (const pr of r.problems) {
    const a = allowedBy(pr);
    if (a) say(`  ALLOWED [${p}] ${pr.detail} (why: ${a.why})`);
    else real.push(pr);
  }
  rows.push(...real);
  if (real.length) {
    failed = true;
    say(`wiring_gate [${p}]: FAIL (${real.length})`);
    for (const pr of real) say(`  [${p}] ${pr.detail}`);
  } else {
    say(`wiring_gate [${p}]: PASS (${r.feats} features reach a screen; ${r.files} files read, ${r.skipped} test files skipped)`);
  }
  for (const w of r.warns) say(`  ${w}`);
}
if (json) console.log(JSON.stringify({ platforms, problems: rows.map(({ platform, rule, file, line, text, detail }) => ({ platform, rule, file, line, text, detail })), log: out }, null, 1));
process.exit(failed ? 1 : 0);
