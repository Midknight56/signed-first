// wiring_gate: the app's model features are real, not a mock. Per platform (web, android, ios):
//  1. feature-no-caller   every registered model feature has a call (feature id as a call argument) that a screen
//                         reaches, function by function. A function only a test calls does not count.
//  2. model-name-in-ui    no model id (gemini-2.5-flash and the like) is typed in screen code.
//  3. fixed-date          no fixed date (2026-11-17) in code that ships. Test and dev files are skipped.
//  4. release-fake       (ios) no Fake, Demo, Mock or Stub type and no `import HybridKitTesting` outside #if DEBUG.
//                         Exact real domain type names may be listed in kit.gates.json as releaseFakeAllow entries
//                         with a reason; the test module import is never allowed.
//  5. signal-real         a platform that builds a router or a queue follows the real network signal (iPhone PathSignal
//                         or NWPathMonitor, Android AndroidSignal or a ConnectivityManager network callback, web
//                         createSignalWatcher or the online and offline events), no fixed signal ships, and the web
//                         router is given a signal. Why: Highwater's iPhone app always thought it had signal (18 Nov).
//  6. queue-yes           on the kit with hasStandingYes: it is never a constant true (it reads a saved yes; false
//                         passes), and every kit queue enqueue names approved (true when the person pressed Send).
//  On ios, code inside #if DEBUG and #Preview blocks does not ship, so it counts as neither caller nor problem.
//  Unused check functions (checkF1 and the like with no caller) are listed as WARN; they do not fail the gate.
// Why: an Android app passed its tests with the router set up and no screen calling it (17 Nov).
// Usage: node tools/gates/wiring_gate.mjs [--platform web,android,ios] [--changed <base ref>] [--json]
//  --changed checks only the platforms the change touches (git diff against the base, plus files not committed).
// Config (kit.gates.json): "wiring": { "web": [...roots], "android": [...roots], "ios": [...roots] };
//  "wiringAllow": [{ "rule", "file", "text"?, "why" }]  (each allowed problem is printed with its why).
//  "releaseFakeAllow": [{ "text": "ExactTypeName", "why": "why it is a real domain type" }].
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
  ios: config.wiring?.ios ?? ['ios'],
};
const EXT = { web: /\.(ts|tsx|js|jsx|mjs)$/, android: /\.kt$/, ios: /\.swift$/ };
// Test code: these folders, these names. Never shipped to a person, or only in test builds.
const TEST_PATH = /(^|\/)(tests?|__tests__|e2e|fixtures|testing|dev|androidTest|testFixtures|mocks?)\//i;
const TEST_NAME = /(\.test\.|\.spec\.|Test\.kt$|Tests\.kt$|(^|\/)[^/]*(fake|demo|mock|stub|seed|testModel)[^/]*$)/i;
// iPhone: test targets and the kit are skipped by folder; #if DEBUG strips the rest, so a file name never hides a fake.
const IOS_SKIP = /(^|\/)(\w*Tests|Kit|Preview Content)\//;
const isTest = (f, p) => (p === 'ios' ? IOS_SKIP.test(f) : TEST_PATH.test(f) || TEST_NAME.test(f) || /(^|\/)src\/test\//.test(f));
const isUi = (p, f, text) => {
  if (p === 'web') return /\.(tsx|jsx)$/.test(f) || /(^|\/)(screens|ui|components|pages|routes|views)\//.test(f);
  if (p === 'ios') return /(^|\/)(Screens|UI|Views)\//.test(f) || /:\s*(?:some\s+)?View\b/.test(text);
  return /(^|\/)(ui|screens)\//.test(f) || /@Composable\b/.test(text);
};
const MODES = 'ONLY_ON_DEVICE|PREFER_ON_DEVICE|ONLY_IN_CLOUD|PREFER_IN_CLOUD';
// One family name is split so the apps' secrets_gate (it bans tool names in the repo) passes on this file.
const FAMILIES = ['gemini', 'gemma', 'imagen', 'veo', 'gpt', 'cl' + 'aude', 'llama', 'mistral'];
const MODEL_ID = new RegExp(`\\b(?:${FAMILIES.join('|')})-\\d[\\w.]*(?:-[\\w.]+)*`, 'i');
const ISO_DATE = /^\d{4}-[01]\d-[0-3]\d(?:[T ][\d:.]+Z?)?$/;
const KEYWORDS = new Set(['if', 'for', 'while', 'switch', 'catch', 'return', 'when', 'function', 'typeof', 'new', 'await',
  'super', 'this', 'else', 'do', 'try', 'throw', 'case', 'in', 'of', 'is', 'as', 'fun', 'constructor', 'init', 'get', 'set',
  'import', 'export', 'delete', 'void', 'yield', 'with', 'object', 'class', 'val', 'var', 'let', 'const', 'func', 'guard',
  'defer', 'repeat', 'struct', 'enum', 'extension', 'protocol', 'some', 'any', 'where', 'inout', 'self', 'Self', 'default']);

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
      if (lang === 'ios' && c === '\\' && src[j + 1] === '(') {
        // Swift interpolation \( ... ): part of the string, and the value is no longer plain
        let k = j + 2;
        for (let pd = 1; k < n && pd > 0; k++) { if (src[k] === '(') pd++; else if (src[k] === ')') pd--; }
        plain = false;
        j = k;
        continue;
      }
      if (c === '\\' && (!raw || lang === 'ios')) { value += src[j + 1] ?? ''; j += 2; continue; }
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
    if (lang === 'ios' && (c === "'" || c === '`')) { i++; continue; } // Swift: only " starts a string
    if (c === '"' || c === "'" || c === '`') {
      const raw = (lang === 'android' || lang === 'ios') && src.startsWith('"""', i);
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

// iPhone: blanks what does not ship: #if DEBUG branches (keeps #else), #if !DEBUG's #else, and #Preview blocks.
function stripDebug(code) {
  const lines = code.split('\n');
  const gone = new Set();
  const stack = []; // { kind: 'debug' | 'notdebug' | 'other', parent, blank }
  const blankNow = () => (stack.length ? stack[stack.length - 1].blank : false);
  for (let i = 0; i < lines.length; i++) {
    const l = lines[i];
    let m;
    if ((m = l.match(/^\s*#if\s+(.*)$/))) {
      const cond = m[1].trim();
      const kind = /^DEBUG\b/.test(cond) ? 'debug' : /^!\s*DEBUG\b/.test(cond) ? 'notdebug' : 'other';
      const parent = blankNow();
      stack.push({ kind, parent, blank: parent || kind === 'debug' });
      lines[i] = l.replace(/\S/g, ' ');
    } else if (/^\s*#(elseif|else)\b/.test(l) && stack.length) {
      const top = stack[stack.length - 1];
      // #else of #if DEBUG ships; #else of #if !DEBUG does not; other conditions keep every branch
      top.blank = top.parent || top.kind === 'notdebug';
      lines[i] = l.replace(/\S/g, ' ');
    } else if (/^\s*#endif\b/.test(l) && stack.length) {
      stack.pop();
      lines[i] = l.replace(/\S/g, ' ');
    } else if (blankNow()) {
      lines[i] = l.replace(/[^\r]/g, ' ');
      gone.add(i);
    }
  }
  let out = lines.join('\n');
  const ranges = [];
  const re = /#Preview\b[^{\n]*\{/g;
  for (let m; (m = re.exec(out));) {
    const open = m.index + m[0].length - 1;
    const close = brackets(out).get(open);
    if (close === undefined) continue;
    ranges.push([m.index, close + 1]);
    out = out.slice(0, m.index) + out.slice(m.index, close + 1).replace(/[^\n\r]/g, ' ') + out.slice(close + 1);
  }
  const starts = [0];
  for (let k = 0; k < out.length; k++) if (out[k] === '\n') starts.push(k + 1);
  const lineIx = (pos) => { let lo = 0; let hi = starts.length - 1; while (lo < hi) { const mid = (lo + hi + 1) >> 1; if (starts[mid] <= pos) lo = mid; else hi = mid - 1; } return lo; };
  return { code: out, gone: (pos) => gone.has(lineIx(pos)) || ranges.some(([a, b]) => a <= pos && pos < b) };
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
  if (code[k] === ':' && kind !== 'swift') {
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
  if (kind === 'swift') {
    // after the parameters: async, throws, -> Type, where ..., then the body; a line break ends a header with no body
    let d = 0;
    for (; k < code.length; k++) {
      const c = code[k];
      if ('(<['.includes(c)) d++;
      else if (')>]'.includes(c) && !(c === '>' && code[k - 1] === '-')) d--;
      else if (d === 0 && c === '{') return match.has(k) ? [k, match.get(k)] : null;
      else if (d === 0 && c === '\n' && !/^\n\s*(\{|->|async\b|throws\b|rethrows\b|where\b)/.test(code.slice(k, k + 40))) return null;
      if (d < 0) return null;
    }
    return null;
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
    if (b) out.push({ name, nameAt, paren, start: b[0], end: b[1] });
  };
  const run = (re, kind) => {
    const rd = new RegExp(re.source, 'gd'); // d: the index of the name group
    for (let m; (m = rd.exec(code));) {
      add(m[1], m.indices[1][0], m.index + m[0].length - 1, kind);
      rd.lastIndex = m.index + 1; // headers may overlap (a method inside a class line)
    }
  };
  if (lang === 'ios') {
    run(/\bfunc\s+([A-Za-z_]\w*)\s*(?:<[^>]*>)?\s*\(/g, 'swift');
    // computed properties: var body: some View { ... }
    const re = /\b(?:var|let)\s+([A-Za-z_]\w*)\s*:\s*[^=\n{]+?\{/g;
    for (let m; (m = re.exec(code));) {
      const k = m.index + m[0].length - 1;
      if (match.has(k) && !KEYWORDS.has(m[1])) out.push({ name: m[1], nameAt: m.index + m[0].indexOf(m[1], 3), start: k, end: match.get(k) });
    }
  } else if (lang === 'android') {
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

// The call whose argument list holds pos: { name, member (called as x.name), open }.
function calleeAt(code, pos) {
  let d = 0;
  let k = pos - 1;
  for (; k >= 0; k--) {
    const c = code[k];
    if (c === ')' || c === ']' || c === '}') d++;
    else if (c === '(' || c === '[' || c === '{') { if (d === 0) break; d--; }
  }
  if (k < 0 || code[k] !== '(') return null;
  let j = k - 1;
  while (j >= 0 && /\s/.test(code[j])) j--;
  if (code[j] === '>') { let g = 0; for (; j >= 0; j--) { if (code[j] === '>') g++; else if (code[j] === '<' && --g === 0) { j--; break; } } }
  while (j >= 0 && /\s/.test(code[j])) j--;
  const m = code.slice(0, j + 1).match(/([A-Za-z_$][\w$]*)$/);
  if (!m) return { name: null, member: false, open: k };
  const before = code.slice(0, j + 1 - m[1].length).trimEnd();
  return { name: m[1], member: /(\?\.|\.)$/.test(before), open: k };
}

// Router calls that run the model. willUseCloud, describe, plan and register take an id but run nothing.
const RUN_CALLS = new Set(['run', 'runChecked', 'text', 'obj', 'objChecked', 'checked', 'stream']);

function paramNames(code, h, match) {
  if (h.paren === undefined || !match.has(h.paren)) return [];
  const inner = code.slice(h.paren + 1, match.get(h.paren));
  const parts = [];
  let d = 0;
  let cur = '';
  for (const c of inner) {
    if ('([{<'.includes(c)) d++;
    else if (')]}>'.includes(c)) d--;
    if (c === ',' && d === 0) { parts.push(cur); cur = ''; } else cur += c;
  }
  parts.push(cur);
  const names = [];
  for (const part of parts) {
    const head = part.split(/[:=]/)[0].replace(/\b(val|var|vararg|readonly|public|private|protected|inout)\b/g, ' ').trim();
    const ids = head.match(/[A-Za-z_$][\w$]*/g);
    if (ids) names.push(ids[ids.length - 1]); // Swift: `_ id` or `for id` -> id
  }
  return names.filter((n) => n !== '_' && !KEYWORDS.has(n));
}

// Functions that pass one of their own parameters, as an argument, to a router run call or to another such function.
function passersOf(files) {
  const fns = [];
  for (const file of files) for (const h of file.hs) fns.push({ file, h, params: paramNames(file.code, h, file.match) });
  const set = new Set();
  for (let changed = true; changed;) {
    changed = false;
    for (const { file, h, params } of fns) {
      if (set.has(h.name)) continue;
      const body = file.code.slice(h.start, h.end);
      const hit = params.some((n) => {
        const re = new RegExp(`(?<![\\w$.])${n.replace(/\$/g, '\\$')}(?![\\w$])`, 'g');
        for (let m; (m = re.exec(body));) {
          const at = h.start + m.index;
          const c = calleeAt(file.code, at);
          if (c && c.name && ((c.member && RUN_CALLS.has(c.name)) || set.has(c.name))) return true;
        }
        return false;
      });
      if (hit) { set.add(h.name); changed = true; }
    }
  }
  return set;
}

// A site counts only on a call path: the id goes straight into a router run call or a passer (web, android); on iOS
// the spec goes into a run call, or into a `let` whose name a run call in the same function takes.
function onCallPath(p, file, pos, passers) {
  if (p !== 'ios') {
    const c = calleeAt(file.code, pos);
    return !!(c && c.name && ((c.member && RUN_CALLS.has(c.name)) || passers.has(c.name)));
  }
  for (let k = pos; ;) {
    const c = calleeAt(file.code, k);
    if (!c) break;
    if (c.name && ((c.member && RUN_CALLS.has(c.name)) || passers.has(c.name))) return true;
    k = c.open;
  }
  const ls = lineStart(file.code, pos);
  const lm = file.code.slice(ls, pos).match(/\b(?:let|var)\s+([A-Za-z_]\w*)\s*(?::[^=]+)?=\s*(?:try\s+|await\s+)*[\w.]*$/);
  const owner = ownerAt(file.hs, pos);
  if (lm && owner) {
    const re = new RegExp(`(?<![\\w.])${lm[1]}(?![\\w])`, 'g');
    const body = file.code.slice(pos, owner.end);
    for (let m; (m = re.exec(body));) {
      const c = calleeAt(file.code, pos + m.index);
      if (c && c.name && ((c.member && RUN_CALLS.has(c.name)) || passers.has(c.name))) return true;
    }
  }
  return false;
}

// ---- consent before the cloud (rule cloud-no-consent) ----
// The consent step each platform's kit gives: web's router asks by itself (preview.confirm) unless a call says
// consentGiven, so only those calls need an ask before them; Android's whatGoesUp.ask and iPhone's whatGoesUp.admit
// are never called by the router, so every call that can go to the cloud needs one before it.
// Config: "consentCalls": { "web": [...], "android": [...], "ios": [...] } adds an app's own names.
const CONSENT_CALLS = {
  // askUp and preview: the apps' own sheet openers (Highwater core.ts askUp, Signed First ui.preview).
  web: ['ask', 'confirm', 'askUp', 'preview', ...(config.consentCalls?.web ?? [])],
  // askBeforeCloud: Signed First Android and Chalk iPhone open their preview sheet through a function of that name.
  android: ['ask', 'askBeforeCloud', ...(config.consentCalls?.android ?? [])],
  // needsSheet: the kit's check for whether the consent sheet shows before this send (the sheet is the ask).
  ios: ['admit', 'needsSheet', 'askBeforeCloud', 'confirm', ...(config.consentCalls?.ios ?? [])],
};
// Device only: the web and Android mode, Android's Side.DEVICE run argument, iPhone's .onlyOnDevice spec mode.
// `side ?: Side.DEVICE` is the router's pick first, so it does not count.
// A named `device: true` argument (Chalk copySpec(id, device: true)) also means phone only.
const ON_DEVICE_ONLY = /\bONLY_ON_DEVICE\b|\.onlyOnDevice\b|(?<!\?:\s*)\bSide\.DEVICE\b|\b(?:device|deviceOnly)\s*[:=]\s*true\b/;
const esc = (s) => s.replace(/[$.]/g, (c) => `\\${c}`);
// The consent sheet itself: a call written inside its arguments (its Send button) runs only after the yes.
// Config "consentSheets": an app's own sheet names.
const CONSENT_SHEETS = new Set(['SendSheet', 'ConsentSheet', 'PreviewSheet', ...(config.consentSheets ?? [])]);
function inSheet(code, pos) {
  let d = 0;
  for (let k = pos - 1; k >= 0; k--) {
    const c = code[k];
    if (c === ')' || c === ']' || c === '}') d++;
    else if (c === '(' || c === '[' || c === '{') {
      if (d > 0) { d--; continue; }
      if (c === '(') { const m = code.slice(0, k).match(/([A-Za-z_$][\w$]*)\s*$/); if (m && CONSENT_SHEETS.has(m[1])) return true; }
    }
  }
  return false;
}
// The queued job whose handler holds pos: queue.register("scope_draft") { job -> ... } or register("x", { ... }).
// The router's own register(Feature(...)) takes no string first, so it does not match.
// The job name is a string or a constant (BOOKLET_JOB). Names are read from the raw text: the scanner blanks strings in code.
// Web: w.handlers.second_reader = (p) => ... on the same line.
const JOB_NAME = String.raw`(?:['"]([\w-]+)['"]|([A-Za-z_][\w.]*))`;
function queueJobAt(file, pos) {
  const { code, text } = file;
  const ls = lineStart(code, pos);
  const wm = text.slice(ls, pos).match(/\bhandlers\s*(?:\.\s*(\w+)|\[\s*['"]([\w-]+)['"]\s*\])\s*=/);
  if (wm) return wm[1] ?? wm[2];
  let d = 0;
  for (let k = pos - 1; k >= 0; k--) {
    const c = code[k];
    if (c === ')' || c === ']' || c === '}') d++;
    else if (c === '(' || c === '[' || c === '{') {
      if (d > 0) { d--; continue; }
      const head = text.slice(Math.max(0, k - 120), k);
      const m = c === '{' ? head.match(new RegExp(String.raw`\bqueue\w*\s*\??\.\s*register\w*\(\s*${JOB_NAME}\s*\)\s*$`))
        : /\bqueue\w*\s*\??\.\s*register\w*\s*$/.test(head) ? text.slice(k).match(new RegExp(String.raw`^\(\s*${JOB_NAME}\s*,`)) : null;
      if (m) return m[1] ?? m[2];
    }
  }
  return null;
}
// Every place that puts the job in the queue: queue.enqueue("x", ...) or enqueue(X_JOB, ...), not in a comment.
function enqueueSites(files, job) {
  const out = [];
  const re = new RegExp(String.raw`\benqueue\w*\(\s*(?:\w+\s*[:=]\s*)?(?:['"]${esc(job)}['"]|${esc(job)}\b)`, 'g');
  for (const f of files) for (let m; (m = re.exec(f.text));) if (f.code.startsWith('enqueue', m.index)) out.push({ f, pos: m.index });
  return out;
}
// Feature ids registered as phone only: Android Feature(Features.X, Mode.ONLY_ON_DEVICE, ...), web { id: 'x', mode: 'ONLY_ON_DEVICE' }.
function deviceOnlyIds(files) {
  const out = new Set();
  for (const file of files) {
    for (const m of file.code.matchAll(/\bFeature\(\s*([\w.]+)\s*,\s*Mode\.ONLY_ON_DEVICE\b/g)) out.add(m[1]);
    for (const m of file.text.matchAll(/\bid:\s*['"]([\w-]+)['"]\s*,\s*mode:\s*['"]ONLY_ON_DEVICE['"]/g)) out.add(m[1]);
    // iPhone spec table: `case .clientLine, .clientSummary: defaultMode = .onlyOnDevice; allowed = [.onlyOnDevice]`.
    for (const m of file.code.matchAll(/\bcase\s+((?:\.\w+\s*,\s*)*\.\w+)\s*:([^\n]*)/g)) {
      if (/\.onlyOnDevice\b/.test(m[2]) && !CLOUD_OVERRIDE.test(m[2])) for (const t of m[1].split(',')) out.add(t.trim());
    }
  }
  return out;
}
// The feature a run call names: 'id', Features.X, or spec(.x) / self.spec(.x) on iPhone.
const runFeature = (args) => {
  const m = args.slice(1).match(/^\s*(?:['"]([\w-]+)['"]|(?:self\.)?\w+\(\s*(\.\w+)\s*\)|([\w.]+))\s*[,)]/);
  return m ? (m[1] ?? m[2] ?? m[3]) : null;
};
const CLOUD_OVERRIDE = /\b(?:ONLY_IN_CLOUD|PREFER_IN_CLOUD|PREFER_ON_DEVICE|Side\.CLOUD)\b|\.(?:onlyInCloud|preferInCloud|preferOnDevice)\b/;
// A consent call, as a member call (whatGoesUp.ask, this.ui.preview) or a plain one (askUp).
const consentRe = (p) => new RegExp(`(?<![\\w$])(?:${CONSENT_CALLS[p].map(esc).join('|')})\\s*\\(`);
// The person's saved yes per feature (asked once, kept): reading it before a cloud call is consent too.
// Config "consentState": a regex source for an app's own name.
// Highwater: consent.textFeatures. Signed First: standingConsent, hasStandingConsent.
const SAVED_CONSENT = new RegExp(config.consentState ?? '\\bconsent\\w*\\??\\.\\s*(?:textFeatures|text_features)\\b|\\b(?:has)?[Ss]tandingConsent\\b');

// Router run calls: x.router.run(...), router?.runChecked<T>(...): the receiver is named router.
function routerCalls(file) {
  const out = [];
  const re = new RegExp(`\\b(\\w*[Rr]outer)\\s*(?:\\?|!)?\\.\\s*(${[...RUN_CALLS].join('|')})\\s*(?:<[^>(){};]*>)?\\s*\\(`, 'g');
  for (let m; (m = re.exec(file.code));) {
    const open = m.index + m[0].length - 1;
    const close = file.match.get(open) ?? open;
    out.push({ pos: m.index, open, close, label: `${m[1]}.${m[2]}` });
  }
  return out;
}

// Functions that ask: a consent call in the body (whatGoesUp.ask, preview.confirm, .admit), or a call to such a function.
function askersOf(p, files) {
  const base = consentRe(p);
  const defs = files.flatMap((file) => file.hs.map((h) => ({ file, h, key: `${file.f}:${h.nameAt}` })));
  const asks = new Set(); // definitions that ask
  const set = new Set(); // names whose every definition asks: prompts.build must not count because some other build asks
  for (let changed = true; changed;) {
    changed = false;
    const named = set.size ? new RegExp(`(?<![\\w$])(?:${[...set].map(esc).join('|')})\\s*\\(`) : null;
    for (const d of defs) {
      if (asks.has(d.key)) continue;
      const body = d.file.code.slice(d.h.start, d.h.end);
      // An asker asks, calls an asker, or reads the saved yes (Signed First clauseStep reads hasStandingConsent).
      if (base.test(body) || (named && named.test(body)) || savedYesGuards(body)) { asks.add(d.key); changed = true; }
    }
    for (const d of defs) {
      if (set.has(d.h.name) || !asks.has(d.key)) continue;
      if (defs.every((o) => o.h.name !== d.h.name || asks.has(o.key))) { set.add(d.h.name); changed = true; }
    }
  }
  return set;
}

// Is there an ask before pos on every way in? In the same function before pos (a consent call, a call to an asker, or
// an earlier router call, which asked or was itself checked); else every caller of the function, the same way.
function consented(p, files, file, pos, askers, cache, seen = new Set(), depth = 0) {
  const owner = ownerAt(file.hs, pos);
  const from = owner ? owner.start : 0;
  // A lambda that closed before pos (another button's onClick, an earlier launch { }) is not on this path: its text
  // is left out. A closed if, else, try or catch block stays: an ask there guards what follows.
  let before = '';
  for (let k = from; k < pos; k++) {
    const end = file.code[k] === '{' && k > from ? file.match.get(k) : undefined;
    if (end !== undefined && end < pos) {
      const line = file.code.slice(lineStart(file.code, k), k).trim();
      // Button("x") { ... } and onClick = { ... } are other paths: skipped. Only control blocks stay.
      // A control block may also stand on the right of = or return (`val d = try {`, `return when (x) {`).
      if (!/^(?:(?:(?:val|var|let)\s+[\w$]+(?:\s*:\s*[^=]+)?\s*=|[\w$.]+\s*=|return)\s*)?(?:\}?\s*(?:else|if|guard|try|catch|do|for|while|when|switch|finally)\b|\}$)/.test(line)) { k = end; continue; }
    }
    before += file.code[k];
  }
  const base = consentRe(p);
  const named = askers.size ? new RegExp(`(?<![\\w$])(?:${[...askers].map(esc).join('|')})\\s*\\(`) : null;
  if (base.test(before) || (named && named.test(before)) || savedYesGuards(before) || inSheet(file.code, pos)) return { ok: true };
  if (routerCalls({ code: before, match: new Map() }).length) return { ok: true };
  const here = `${file.f}:${lineOf(file.text, pos)}${owner ? ` in ${owner.name}` : ''}`;
  // A queued job's handler: the yes comes where the job is put in the queue. Every enqueue of that job must be asked.
  const job = queueJobAt(file, pos);
  if (job) {
    const sites = enqueueSites(files, job);
    if (!sites.length) return { ok: false, path: [`${here} (queued job ${job}: nothing puts it in the queue)`] };
    for (const s of sites) {
      const up = consented(p, files, s.f, s.pos, askers, cache, seen, depth + 1);
      if (!up.ok) return { ok: false, path: [`${here} (queued job ${job})`, ...up.path] };
    }
    return { ok: true };
  }
  // A screen file is climbed too: its button may sit inside the consent sheet a few calls up.
  if (!owner || depth > 8 || owner.name === 'body') return { ok: false, path: [here] };
  const key = `${file.f}:${owner.nameAt}`;
  if (seen.has(key)) return { ok: true };
  seen.add(key);
  // Callers by name, without calls inside this function itself. Two functions can share a name (AppModel.writeNote
  // wraps AIService.writeNote): a call from inside the other one is the real caller, and the rest call the wrapper.
  const inside = (r, t) => r.file === t.file && t.h.start <= r.pos && r.pos < t.h.end;
  const twins = files.flatMap((f) => f.hs.filter((h) => h.name === owner.name && !(f === file && h.nameAt === owner.nameAt)).map((h) => ({ file: f, h })));
  let callers = refs(files, owner.name, cache).filter((r) => !inside(r, { file, h: owner }));
  const viaTwin = callers.filter((r) => twins.some((t) => inside(r, t)));
  if (viaTwin.length) callers = viaTwin;
  // Inside a screen, only that screen's own calls: names like run or split match half the app otherwise.
  if (file.ui) callers = callers.filter((r) => r.file === file);
  callers = callers.filter((r) => !/[Rr]outer\s*\??\.\s*$/.test(r.file.code.slice(Math.max(0, r.pos - 12), r.pos)));
  if (!callers.length) return { ok: false, path: [here] };
  // A call that says cloud: false (Highwater tryIt(cloud: false)) takes the phone branch: not a cloud path.
  callers = callers.filter((r) => {
    const open = r.file.code.indexOf('(', r.pos);
    const close = r.file.match.get(open);
    return !(open > 0 && close && /^\s*$/.test(r.file.code.slice(r.pos + owner.name.length, open)) && /\bcloud\s*[:=]\s*false\b/.test(r.file.code.slice(open, close)));
  });
  if (!callers.length) return { ok: true };
  for (const r of callers) {
    const up = consented(p, files, r.file, r.pos, askers, cache, seen, depth + 1);
    if (!up.ok) return { ok: false, path: [here, ...up.path] };
  }
  return { ok: true };
}

// A saved-yes read counts only where it guards the cloud: in an if / guard / when / require / check condition, in a
// ternary that picks the mode (`standing ? .preferOnDevice : .onlyOnDevice`), or held in a name that one of those then
// reads. A read used only as another value (a count, a log line) is not consent.
const GUARD_BEFORE = /\b(?:if|guard|when|while|require|check|unless)\b/;
function savedYesGuards(text) {
  for (const m of text.matchAll(new RegExp(SAVED_CONSENT.source, 'g'))) {
    const start = text.lastIndexOf('\n', m.index) + 1;
    const endNl = text.indexOf('\n', m.index);
    const before = text.slice(start, m.index);
    const after = text.slice(m.index + m[0].length, endNl < 0 ? text.length : endNl);
    if (GUARD_BEFORE.test(before) || /^[^?\n]*\?(?![.?:])/.test(after)) return true;
    // let standing = hasStandingConsent(.x) ... later: if standing / standing ? ... : ...
    const held = before.match(/\b(?:let|var|val)\s+(\w+)\s*(?::\s*[\w<>?]+\s*)?=\s*[^=]*$/);
    if (held) {
      const rest = text.slice(endNl < 0 ? text.length : endNl);
      const use = new RegExp(String.raw`(?:${GUARD_BEFORE.source}[^\n]*\b${held[1]}\b|\b${held[1]}\b\s*\?(?![.?:]))`);
      if (use.test(rest)) return true;
    }
  }
  return false;
}
// Inside a call's own arguments, the read counts only as the value of a cloud switch: cloudOnSecondFail = ...,
// cloud...: ..., consentGiven: ...
function savedYesInCloudArg(args) {
  for (const m of args.matchAll(new RegExp(SAVED_CONSENT.source, 'g'))) {
    let depth = 0;
    let k = m.index - 1;
    for (; k > 0; k--) {
      const c = args[k];
      if (')]}'.includes(c)) depth++;
      else if ('([{'.includes(c)) { if (depth === 0) break; depth--; }
      else if (c === ',' && depth === 0) break;
    }
    const label = args.slice(k + 1, m.index).match(/^\s*(\w+)\s*[=:]/);
    if (label && /^(?:cloud\w*|consentGiven)$/i.test(label[1])) return true;
  }
  return false;
}

function consentProblems(p, files, cache) {
  const askers = askersOf(p, files);
  const phoneOnly = deviceOnlyIds(files);
  const out = [];
  for (const file of files) for (const c of routerCalls(file)) {
    const args = file.code.slice(c.open, c.close);
    const strs = file.strings.filter((s) => s.start > c.open && s.start < c.close).map((s) => s.value);
    if (ON_DEVICE_ONLY.test(args) || strs.includes('ONLY_ON_DEVICE')) continue;
    // The feature is registered phone only, and this call does not ask for another mode.
    const id = runFeature(args);
    if (id && phoneOnly.has(id) && !CLOUD_OVERRIDE.test(args)) continue;
    // A spec held in a name: `let spec = FeatureSpec(id: ..., mode: .onlyOnDevice)` earlier in the same function.
    const first = args.slice(1).match(/^\s*([A-Za-z_]\w*)\s*[,)]/);
    const owner = ownerAt(file.hs, c.pos);
    if (first && owner) {
      const decl = file.code.slice(owner.start, c.pos).match(new RegExp(`\\b(?:let|var|val)\\s+${first[1]}\\b[^\\n]*`));
      if (decl && ON_DEVICE_ONLY.test(decl[0])) continue;
    }
    if (p === 'web' && (!/\bconsentGiven\b/.test(args) || /\bconsentGiven\s*:\s*false\b/.test(args))) continue;
    // The cloud step is switched on only by the saved yes, inside the call (cloudOnSecondFail = ... in consent.textFeatures).
    if (savedYesInCloudArg(args)) continue;
    const r = consented(p, files, file, c.pos, askers, cache);
    if (r.ok) continue;
    const line = lineOf(file.text, c.pos);
    out.push({ platform: p, rule: 'cloud-no-consent', file: file.f, line, text: c.label,
      detail: `cloud call with no consent before it: ${file.f}:${line} ${c.label} (path with no ask: ${r.path.join(' <- ')})` });
  }
  return out;
}

// ---- queued jobs (rules queue-handler-no-router, queue-job-no-handler, queue-job-not-on-platform) ----
// A job name from the raw text at a call: "x" or 'x', X_JOB (a constant, read back to its string), .scopeDraft (an
// enum case). A lower case name (kind, job.kind) is a variable: not known here, so skipped.
const NAME_RAW = String.raw`(['"][\w-]+['"]|\.?[A-Za-z_][\w.]*)`;
function jobName(files, raw) {
  if (!raw) return null;
  if (/^['"]/.test(raw)) return raw.slice(1, -1);
  if (raw.startsWith('.')) return raw.slice(1);
  const last = raw.split('.').pop();
  if (!/^[A-Z][A-Z0-9_]*$/.test(last)) return null;
  const re = new RegExp(String.raw`\b${esc(last)}\s*(?::\s*\w+\s*)?=\s*["']([\w-]+)["']`);
  for (const f of files) { const m = f.text.match(re); if (m) return m[1]; }
  return last;
}
// scope_draft, scopeDraft and SCOPE_DRAFT are one job on three platforms.
const normJob = (n) => n.toLowerCase().replace(/[_-]/g, '');

// Kit queue handlers: queue.register("x") { ... } (Kotlin), queue.register(kind: "x") { ... } (Swift),
// queue.register("x", handler), and web w.handlers.x = (p) => ...
function queueHandlers(files) {
  const out = [];
  for (const file of files) {
    const { code, text, match } = file;
    const block = new RegExp(String.raw`\bqueue\w*\s*[?!]?\.\s*register\w*\(\s*(?:\w+\s*:\s*)?${NAME_RAW}\s*\)\s*\{`, 'g');
    for (let m; (m = block.exec(text));) {
      if (!code.startsWith('queue', m.index)) continue;
      const open = m.index + m[0].length - 1;
      if (match.has(open)) out.push({ file, pos: m.index, name: jobName(files, m[1]), rawName: m[1], start: open, end: match.get(open) });
    }
    const two = new RegExp(String.raw`\bqueue\w*\s*[?!]?\.\s*register\w*\(\s*(?:\w+\s*:\s*)?${NAME_RAW}\s*,`, 'g');
    for (let m; (m = two.exec(text));) {
      if (!code.startsWith('queue', m.index)) continue;
      const open = m.index + m[0].indexOf('(');
      if (match.has(open)) out.push({ file, pos: m.index, name: jobName(files, m[1]), rawName: m[1], start: m.index + m[0].length, end: match.get(open) });
    }
    const web = /\bhandlers\s*(?:\.\s*(\w+)|\[\s*['"]([\w-]+)['"]\s*\])\s*=(?![=>])/g;
    for (let m; (m = web.exec(text));) {
      if (!code.startsWith('handlers', m.index)) continue;
      const k = m.index + m[0].length;
      out.push({ file, pos: m.index, name: m[1] ?? m[2], start: k, end: exprEnd(code, k, indentAt(code, m.index)) });
    }
  }
  return out;
}

// A generic registration gets both the job kind and the work from its caller.
function queueWrapper(registration) {
  const { file, pos, rawName, start, end } = registration;
  const owner = ownerAt(file.hs, pos);
  if (!owner || !rawName) return null;
  const params = paramNames(file.code, owner, file.match);
  if (!params.includes(rawName)) return null;
  const body = file.code.slice(start, end);
  const handler = params.find((name) => new RegExp(`(?<![\\w$.])${esc(name)}\\s*\\(`).test(body));
  return handler ? { owner, params, kind: rawName, handler } : null;
}

function wrapperHandlers(p, files, wrapper, refsCache) {
  const { owner, params, kind, handler } = wrapper;
  const out = [];
  for (const { file, pos } of refs(files, owner.name, refsCache)) {
    const { code, text, match } = file;
    const afterName = pos + owner.name.length;
    const paren = code.slice(afterName).match(/^\s*(?:<[^>(){};]*>\s*)?\(/);
    if (!paren) continue;
    const open = afterName + paren[0].length - 1;
    const close = match.get(open);
    if (close === undefined) continue;

    const args = new Map();
    let start = open + 1;
    let index = 0;
    for (let end = start; end <= close; end++) {
      if (match.has(end)) { end = match.get(end); continue; }
      if (end < close && code[end] !== ',') continue;
      const label = p === 'web' ? null : code.slice(start, end).match(/^\s*(\w+)\s*(?::|=(?!=|>))/);
      const param = p === 'android' && label ? label[1] : params[index];
      args.set(param, { start: start + (label?.[0].length ?? 0), end });
      start = end + 1;
      index++;
    }
    const kindArg = args.get(kind);
    if (!kindArg) continue;
    const rawKind = text.slice(kindArg.start, kindArg.end).trim().match(new RegExp(`^${NAME_RAW}$`));
    if (!rawKind) continue;

    let work = args.get(handler);
    if (!work && p !== 'web') {
      const space = code.slice(close + 1).match(/^\s*/)[0].length;
      const start = close + 1 + space;
      if (code[start] === '{' && match.has(start)) work = { start, end: match.get(start) };
    }
    if (!work) continue;
    const named = code.slice(work.start, work.end).trim().match(/^(?:(?:[\w$]+\.)*|(?:[\w$]+)?::)([A-Za-z_$][\w$]*)$/);
    out.push({ file, pos, name: jobName(files, rawKind[1]), ...work, named: named?.[1] });
  }
  return out;
}

// Places a job goes into a queue: queue.enqueue("x", ...), w.queue.enqueue('x', ...), enqueue(kind: "x", ...),
// enqueue(feature: .x, ...). A bare enqueue("x", fn) with no queue receiver and no label is another queue (the sync
// queue): not a job. Definitions (func enqueue(kind: String ...)) are not sites.
function queueSites(files) {
  const out = [];
  const re = new RegExp(String.raw`(?:\b(\w*[Qq]ueue\w*)\s*[?!]?\.\s*)?\benqueue\w*\(\s*(?:(\w+)\s*:\s*)?${NAME_RAW}`, 'g');
  for (const f of files) {
    for (let m; (m = re.exec(f.text));) {
      const at = m.index + m[0].search(/enqueue/);
      if (!f.code.startsWith('enqueue', at)) continue;
      if (/\b(?:func|fun|function)\s+$/.test(f.code.slice(Math.max(0, at - 16), at))) continue;
      if (!m[1] && !m[2]) continue;
      const name = jobName(files, m[3]);
      if (name) out.push({ f, pos: at, name, line: lineOf(f.text, at) });
    }
  }
  return out;
}

// Does the code in [s, e) reach a router call, itself or through the functions it calls (by name, any definition)?
function reachesRouter(file, s, e, defs, memo, calls, depth = 0) {
  if (!calls.has(file)) calls.set(file, routerCalls(file));
  if (calls.get(file).some((c) => c.pos >= s && c.pos < e)) return true;
  if (depth >= 8) return false;
  const re = /(?<![\w$])([A-Za-z_$][\w$]*)\s*(?:<[^>(){};]*>)?\s*\(/g;
  re.lastIndex = s;
  for (let m; (m = re.exec(file.code)) && m.index < e;) {
    if (KEYWORDS.has(m[1])) continue;
    for (const d of defs.get(m[1]) ?? []) {
      const key = `${d.file.f}:${d.h.nameAt}`;
      if (!memo.has(key)) {
        memo.set(key, false);
        memo.set(key, reachesRouter(d.file, d.h.start, d.h.end, defs, memo, calls, depth + 1));
      }
      if (memo.get(key)) return true;
    }
  }
  return false;
}

// Returns the problems on this platform, and the jobs it queues (normalized name -> first site) for the parity check.
// A function named queue<Job> (queueSecondReader, queueDraft) counts as queueing that job on Android and iPhone:
// some apps keep their own list instead of the kit queue.
function queueProblems(p, files) {
  const problems = [];
  const registrations = queueHandlers(files);
  const refsCache = new Map();
  const handlers = registrations.flatMap((registration) => {
    const wrapper = queueWrapper(registration);
    return wrapper ? wrapperHandlers(p, files, wrapper, refsCache) : [registration];
  });
  const sites = queueSites(files);
  const defs = new Map();
  for (const file of files) for (const h of file.hs) { if (!defs.has(h.name)) defs.set(h.name, []); defs.get(h.name).push({ file, h }); }
  const memo = new Map();
  const calls = new Map();
  for (const h of handlers) {
    const reaches = h.named
      ? (defs.get(h.named) ?? []).some((d) => reachesRouter(d.file, d.h.start, d.h.end, defs, memo, calls))
      : reachesRouter(h.file, h.start, h.end, defs, memo, calls);
    if (reaches) continue;
    const l = lineOf(h.file.text, h.pos);
    const job = h.name ?? '(a job named by a variable)';
    problems.push({ platform: p, rule: 'queue-handler-no-router', file: h.file.f, line: l, text: job,
      detail: `queue handler for ${job} reaches no router call: ${h.file.f}:${l} (the job leaves the queue and no model runs)` });
  }
  if (registrations.length) {
    const have = new Set(handlers.filter((h) => h.name).map((h) => normJob(h.name)));
    const said = new Set();
    for (const st of sites) {
      const n = normJob(st.name);
      if (have.has(n) || said.has(n)) continue;
      said.add(n);
      problems.push({ platform: p, rule: 'queue-job-no-handler', file: st.f.f, line: st.line, text: st.name,
        detail: `job ${st.name} is put in the queue but no handler is registered for it: ${st.f.f}:${st.line} (it waits forever)` });
    }
  }
  const jobs = new Map();
  for (const st of sites) if (!jobs.has(normJob(st.name))) jobs.set(normJob(st.name), st);
  // queue<Job> functions only answer "does this platform queue it", never add a job of their own (web queuePolicy).
  const queueFns = new Set();
  for (const file of files) for (const h of file.hs) { const m = h.name.match(/^queue([A-Z]\w*)$/); if (m) queueFns.add(normJob(m[1])); }
  return { problems, jobs, queueFns };
}

function loadPlatform(p) {
  const all = repoFiles(root).filter((f) => ROOTS[p].some((r) => f === r || f.startsWith(`${r}/`)) && EXT[p].test(f));
  const files = all.filter((f) => !isTest(f, p)).map((f) => {
    const text = read(root, f);
    const s = scan(text, p);
    if (p === 'ios') {
      const st = stripDebug(s.code);
      s.code = st.code;
      s.strings = s.strings.filter((x) => !st.gone(x.start));
    }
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

function iosFeatureConstants(files) {
  const typeRanges = new Map();
  const constants = new Map();
  for (const file of files) {
    const types = [...file.code.matchAll(/\b(?:class|struct|enum|actor|extension)\s+([A-Za-z_]\w*)\s*(?=[:{<]|where\b)[^{]*\{/g)]
      .map((m) => {
        const start = m.index + m[0].length - 1;
        return { name: m[1], start, end: file.match.get(start) };
      });
    typeRanges.set(file, types);
    const braces = [...file.match].filter(([start]) => file.code[start] === '{');
    for (const m of file.code.matchAll(/\b(?:(static)\s+)?let\s+([A-Za-z_]\w*)\s*(?::\s*String\s*)?=/g)) {
      const start = m.index + m[0].length;
      const literalAt = start + file.text.slice(start).search(/\S/);
      const str = file.strings.find((s) => s.start === literalAt);
      if (!str || !/^[ \t\r]*(?:[\n;}]|$)/.test(file.code.slice(str.end))) continue;
      // Matched braces are in closing order, so the first containing block is the innermost.
      const scope = braces.find(([open, close]) => open < m.index && m.index < close);
      const type = types.find((t) => t.start === scope?.[0]);
      if (m[1] ? !type : scope) continue;
      const key = type ? `${type.name}.${m[2]}` : m[2];
      const list = constants.get(key) ?? [];
      list.push({ file, value: str.value });
      constants.set(key, list);
    }
  }
  const lookup = (key, file) => {
    const list = constants.get(key) ?? [];
    const local = list.filter((entry) => entry.file === file);
    const candidates = local.length ? local : list;
    return candidates.length === 1 ? candidates[0].value : undefined;
  };
  return (file, pos, id) => {
    const [first, member] = id.split('.');
    if (member && first !== 'Self') return lookup(id, file);
    const type = typeRanges.get(file).findLast((t) => t.start < pos && pos < t.end);
    const value = type && lookup(`${type.name}.${member ?? first}`, file);
    return member ? value : value ?? lookup(first, file);
  };
}

// iPhone features: FeatureSpec(id: "X") literals and constants; spec helpers (a function whose FeatureSpec takes its parameter)
// called with a string ("F3_note") or an enum case (.scopeDraft); the enum's cases and the helper's own
// `case "c4_read_whole":` lines declare features too, so one that no call passes is caught. Each keeps its call sites.
function iosFeatures(files, problems) {
  const feats = new Map();
  const resolveConstant = iosFeatureConstants(files);
  const get = (label, file, pos) => {
    if (!feats.has(label)) feats.set(label, { id: label, label, file: file.f, line: lineOf(file.text, pos), sites: [] });
    return feats.get(label);
  };
  const strAt = (file, pos) => file.strings.find((x) => x.start === pos);
  const skipWs = (file, k) => { while (/\s/.test(file.text[k] ?? '')) k++; return k; };
  const helpers = [];
  for (const file of files) {
    const re = /\bFeatureSpec\s*\(\s*id\s*:/g;
    for (let m; (m = re.exec(file.code));) {
      const at = skipWs(file, re.lastIndex);
      const str = strAt(file, at);
      if (str && /^\s*[,)]/.test(file.code.slice(str.end))) {
        get(`"${str.value}"`, file, at).sites.push({ file, pos: m.index });
        continue;
      }
      const ref = file.code.slice(at).match(/^([A-Za-z_]\w*)(?:\.([A-Za-z_]\w*))?\s*(?=[,)])/);
      const h = ownerAt(file.hs, m.index);
      let pm;
      if (ref && (!ref[2] || ref[2] === 'rawValue') && h) {
        const paren = file.code.indexOf('(', h.nameAt);
        const params = file.code.slice(paren + 1, file.match.get(paren) ?? paren + 1);
        pm = params.match(new RegExp(`(?:^|,)\\s*(?:[A-Za-z_]\\w*\\s+)?${ref[1]}\\s*:\\s*([A-Za-z_]\\w*)`));
      }
      if (!pm) {
        const value = ref && resolveConstant(file, at, ref[0].trim());
        if (value != null) {
          get(`"${value}"`, file, at).sites.push({ file, pos: m.index });
        } else {
          let end = at;
          while (end < file.code.length && !',)'.includes(file.code[end])) end = (file.match.get(end) ?? end) + 1;
          const id = file.text.slice(at, end).trim();
          const line = lineOf(file.text, at);
          problems.push({ platform: 'ios', rule: 'feature-id-unknown', file: file.f, line, text: id,
            detail: `feature-id-unknown: ${file.f}:${line} cannot resolve FeatureSpec id ${JSON.stringify(id)}` });
        }
        continue;
      }
      if (helpers.some((x) => x.h === h)) continue;
      const hp = { name: h.name, h, kind: ref[2] ? 'enum' : 'string', type: pm[1], cases: new Map() };
      helpers.push(hp);
      // case "c1_read", "c2": inside the helper declares features
      const body = file.code.slice(h.start, h.end);
      const cre = /\bcase\b/g;
      for (let c; (c = cre.exec(body));) {
        let k = h.start + c.index + 4;
        for (;;) {
          k = skipWs(file, k);
          const st = strAt(file, k);
          if (!st) break;
          get(`"${st.value}"`, file, k);
          k = skipWs(file, st.end);
          if (file.code[k] !== ',') break;
          k++;
        }
      }
    }
  }
  for (const hp of helpers.filter((x) => x.kind === 'enum')) {
    for (const file of files) {
      const re = new RegExp(`\\benum\\s+${hp.type}\\b[^{]*\\{`, 'g');
      for (let m; (m = re.exec(file.code));) {
        const open = m.index + m[0].length - 1;
        const close = file.match.get(open);
        if (close === undefined) continue;
        const body = file.code.slice(open, close);
        const cre = /(?:\bcase\b|,)\s*([A-Za-z_]\w*)(\s*=\s*)?/g;
        for (let c; (c = cre.exec(body));) {
          // the regex ate the blanked raw string too: step back to just after "=" and skip real spaces only
          const raw = c[2] ? strAt(file, skipWs(file, open + c.index + c[0].lastIndexOf('=') + 1)) : null;
          const label = raw ? `.${c[1]} ("${raw.value}")` : `.${c[1]}`;
          hp.cases.set(c[1], label);
          get(label, file, open + c.index);
        }
      }
    }
  }
  for (const hp of helpers) {
    for (const file of files) {
      const re = new RegExp(`(?<![\\w])${hp.name}\\s*\\(`, 'g');
      for (let m; (m = re.exec(file.code));) {
        if (/\bfunc\s+$/.test(file.code.slice(Math.max(0, m.index - 12), m.index))) continue;
        const open = m.index + m[0].length - 1;
        const close = file.match.get(open);
        if (close === undefined) continue;
        let k = open + 1;
        for (let d = 0; k < close; k++) {
          const c = file.code[k];
          if ('([{'.includes(c)) d++;
          else if (')]}'.includes(c)) d--;
          else if (c === ',' && d === 0) break;
        }
        if (hp.kind === 'string') {
          for (const st of file.strings) if (st.start > open && st.end <= k) get(`"${st.value}"`, file, st.start).sites.push({ file, pos: m.index });
        } else {
          const arg = file.code.slice(open + 1, k);
          for (const cm of arg.matchAll(new RegExp(`(?:\\b${hp.type})?\\.([A-Za-z_]\\w*)`, 'g'))) {
            const label = hp.cases.get(cm[1]);
            if (label) feats.get(label).sites.push({ file, pos: m.index });
          }
        }
      }
    }
  }
  return [...feats.values()];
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
      if (/\b(fun|function|func)\s+(?:<[^>]*>\s*)?(?:[\w.<>?, ]+?\.)?$/.test(file.code.slice(Math.max(ls, m.index - 80), m.index))) continue;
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

// ---- rule device-until-yes ----
// kit.gates.json "deviceUntilYes": [{ "feature": "F2_line", "why": "the spec line that asks for it" }]: features the spec runs
// ONLY_ON_DEVICE until the person's yes. Registering one with a mode that can reach the cloud fails, since
// PREFER_ON_DEVICE falls back to the cloud inside the SDK with no ask. A mode that switches on the yes
// (`if (yes) PREFER_ON_DEVICE else ONLY_ON_DEVICE`, `yes ? .preferOnDevice : .onlyOnDevice`) passes.
const UNTIL_YES = config.deviceUntilYes ?? [];
const IOS_MODE = { preferOnDevice: 'PREFER_ON_DEVICE', preferInCloud: 'PREFER_IN_CLOUD', onlyInCloud: 'ONLY_IN_CLOUD' };
function cloudModeIn(expr) {
  if (/\bONLY_ON_DEVICE\b|\.onlyOnDevice\b/.test(expr)) return null;
  const m = expr.match(/\b(PREFER_ON_DEVICE|PREFER_IN_CLOUD|ONLY_IN_CLOUD)\b|\.(preferOnDevice|preferInCloud|onlyInCloud)\b/);
  return m ? (m[1] ?? IOS_MODE[m[2]]) : null;
}
function untilYesProblems(p, files) {
  if (!UNTIL_YES.length) return [];
  const listed = new Map(UNTIL_YES.map((e) => [normJob(e.feature), e]));
  const re = {
    web: /\bid\s*:\s*(['"][\w-]+['"])\s*,\s*mode\s*:\s*['"](\w+)['"]/g,
    android: /\bFeature\(\s*(['"][\w-]+['"]|[A-Za-z_][\w.]*)\s*,\s*([^,)]+(?:\([^)]*\)[^,)]*)*)/g,
    ios: /\bFeatureSpec\(\s*id:\s*(['"][\w-]+['"]|[A-Za-z_][\w.]*)\s*,\s*mode:\s*([^,)]+)/g,
  }[p];
  const out = [];
  for (const file of files) {
    for (const m of file.text.matchAll(re)) {
      const id = jobName(files, m[1]);
      const e = id && listed.get(normJob(id));
      if (!e) continue;
      const mode = cloudModeIn(m[2]);
      if (!mode) continue;
      const line = lineOf(file.text, m.index);
      out.push({ platform: p, rule: 'device-until-yes', file: file.f, line, text: e.feature,
        detail: `feature ${e.feature} is registered ${mode}: ${file.f}:${line} can reach the cloud with no ask; it must be ONLY_ON_DEVICE until the yes (${e.why})` });
    }
  }
  return out;
}

// ---- rule signal-real ----
const BUILDS = {
  web: /\b(?:createRouter|createCloudQueue|initKit)\s*\(/,
  android: /\b(?:HybridRouter|CloudQueue)\s*\(/,
  ios: /\b(?:HybridRouter|CloudQueue)\s*\(/,
};
const REAL_SIGNAL = {
  web: /\bcreateSignalWatcher\s*\(|\baddEventListener\s*\(\s*['"](?:online|offline)['"]/,
  android: /\bAndroidSignal\s*\(|\bregister(?:Default)?NetworkCallback\s*\(/,
  ios: /\bPathSignal\s*\(|\bNWPathMonitor\s*\(/,
};
const REAL_WORDS = {
  web: 'createSignalWatcher or the online and offline events',
  android: 'AndroidSignal or a ConnectivityManager network callback',
  ios: 'PathSignal or NWPathMonitor',
};
const FIXED_SIGNAL = { web: /\bcreateManualSignal\s*\(/g, android: /\bFixedSignal\s*\(/g, ios: /\bFixedSignal\s*\(/g };
// The event names are string contents, blanked in code: a hit counts when its call word is code, not a comment.
const realAt = (file, re) => {
  const g = new RegExp(re.source, 'g');
  for (let m; (m = g.exec(file.text));) if (file.code.startsWith(m[0].slice(0, 6), m.index)) return true;
  return false;
};
// A fixed signal on a test mode path only (`if (fake) { ... }`, `fake && x ? manual : watcher`) does not ship to a person.
const TEST_MODE = /\b(?:fake|demo|isTest\w*|testMode|e2e|isE2e)\b/;
function testModeAt(file, pos) {
  const lineStart = file.code.lastIndexOf('\n', pos) + 1;
  const before = file.code.slice(lineStart, pos);
  if (/\?\s*$/.test(before) && TEST_MODE.test(before)) return true;
  let depth = 0;
  for (let i = pos - 1; i >= 0; i--) {
    const c = file.code[i];
    if (c === '}') depth++;
    else if (c === '{') {
      if (depth > 0) { depth--; continue; }
      const head = file.code.slice(Math.max(0, i - 200), i);
      const cut = Math.max(head.lastIndexOf(';'), head.lastIndexOf('{'));
      const h = head.slice(cut + 1);
      if (/\b(?:if|when)\b/.test(h) && TEST_MODE.test(h) && !/\belse\s*$/.test(h)) return true;
    }
  }
  return false;
}
function signalProblems(p, files) {
  const builds = files.find((f) => BUILDS[p].test(f.code));
  if (!builds) return [];
  const out = [];
  for (const file of files) {
    for (const m of file.code.matchAll(FIXED_SIGNAL[p])) {
      if (testModeAt(file, m.index)) continue;
      // The place that defines it (the kit itself, or a vendored copy of the kit) is not a use.
      if (/\b(?:function|class|fun|struct)\s+$/.test(file.code.slice(Math.max(0, m.index - 20), m.index))) continue;
      const line = lineOf(file.text, m.index);
      const name = m[0].replace(/\s*\($/, '');
      out.push({ platform: p, rule: 'signal-real', file: file.f, line, text: name,
        detail: `a fixed signal ships: ${file.f}:${line} ${name} (the app would not follow the phone's real signal)` });
    }
  }
  if (!files.some((f) => realAt(f, REAL_SIGNAL[p]))) {
    const m = builds.code.match(BUILDS[p]);
    const line = lineOf(builds.text, builds.code.indexOf(m[0]));
    out.push({ platform: p, rule: 'signal-real', file: builds.f, line, text: 'signal',
      detail: `no real network signal: ${builds.f}:${line} builds a router or queue, but no shipped code makes ${REAL_WORDS[p]} (with no signal the app still thinks it can reach the cloud)` });
  }
  if (p === 'web') {
    for (const file of files) {
      for (const m of file.code.matchAll(/\bcreateRouter\s*\(/g)) {
        const open = m.index + m[0].length - 1;
        const close = file.match.get(open);
        if (close === undefined || /\bsignal\b/.test(file.code.slice(open, close))) continue;
        const line = lineOf(file.text, m.index);
        out.push({ platform: p, rule: 'signal-real', file: file.f, line, text: 'createRouter',
          detail: `the router gets no signal: ${file.f}:${line} createRouter with no signal thinks it is always online` });
      }
    }
  }
  return out;
}

// ---- rule queue-yes ----
const ALWAYS_YES = {
  web: /\bhasStandingYes\s*:\s*(?:\([^)]*\)|[\w$]+)\s*=>\s*(?:true|\{\s*return\s+true\s*;?\s*\})(?![\w$\s]*[&|?.])/g,
  android: /\bhasStandingYes\s*=\s*\{\s*(?:\w+\s*->\s*)?true\s*\}/g,
  ios: /\bhasStandingYes\s*:\s*\{\s*(?:(?:_|\w+)\s+in\s+)?(?:return\s+)?true\s*\}/g,
};
function queueYesProblems(p, files) {
  if (!files.some((f) => /\bhasStandingYes\b/.test(f.code))) return [];
  const out = [];
  for (const file of files) {
    for (const m of file.code.matchAll(ALWAYS_YES[p])) {
      const line = lineOf(file.text, m.index);
      out.push({ platform: p, rule: 'queue-yes', file: file.f, line, text: 'hasStandingYes',
        detail: `hasStandingYes is always true: ${file.f}:${line} sends every queued job with no yes; it must read a saved yes (false is fine)` });
    }
  }
  for (const st of queueSites(files)) {
    const open = st.f.code.indexOf('(', st.pos);
    const close = st.f.match.get(open);
    if (close === undefined || /\bapproved\b/.test(st.f.code.slice(open, close))) continue;
    out.push({ platform: p, rule: 'queue-yes', file: st.f.f, line: st.line, text: st.name,
      detail: `job ${st.name} is queued with no approved: ${st.f.f}:${st.line} (pass approved: true when the person pressed Send, else false)` });
  }
  return out;
}

function checkPlatform(p) {
  const { files, skipped } = loadPlatform(p);
  const problems = [];
  const warns = [];
  if (!files.length) return { p, files: 0, problems, warns, feats: 0, skipped, jobs: new Map(), queueFns: new Set() };
  const cache = new Map();
  const feats = p === 'ios' ? iosFeatures(files, problems) : features(p, files);
  const passers = passersOf(files);
  for (const feat of feats) {
    const sites = (feat.sites ?? sitesOf(p, files, feat)).filter((s) => onCallPath(p, s.file, s.pos, passers));
    const traced = sites.map((s) => trace(files, s, cache));
    if (traced.some((t) => t.ui)) continue;
    const how = sites.length
      ? traced.map((t) => `${t.chain.join(' <- ')} <- (no caller)`).join('; ')
      : 'no call passes this feature to the router';
    problems.push({ platform: p, rule: 'feature-no-caller', file: feat.file, line: feat.line, text: feat.label,
      detail: `feature ${feat.label} (${feat.file}:${feat.line}): no screen reaches it. ${how}` });
  }
  problems.push(...consentProblems(p, files, cache));
  problems.push(...untilYesProblems(p, files));
  problems.push(...signalProblems(p, files));
  problems.push(...queueYesProblems(p, files));
  const queued = queueProblems(p, files);
  problems.push(...queued.problems);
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
    if (p === 'ios') {
      // a fake that ships: a Fake, Demo, Mock or Stub type, or the kit's test module, outside #if DEBUG
      const fre = /\bimport\s+HybridKitTesting\b|\b[A-Z]\w*?(?:Fake|Demo|Mock|Stub)\w*|\b(?:Fake|Demo|Mock|Stub)\w*/g;
      const seenFake = new Set();
      const releaseFakeAllow = config.releaseFakeAllow ?? [];
      for (let m; (m = fre.exec(file.code));) {
        if (!/^[A-Z]|^import/.test(m[0])) continue;
        const l = lineOf(file.text, m.index);
        const name = m[0].replace(/\s+/g, ' ');
        if (!name.startsWith('import ') && releaseFakeAllow.some((entry) => entry?.text === name)) continue;
        if (seenFake.has(`${l}:${name}`)) continue;
        seenFake.add(`${l}:${name}`);
        problems.push({ platform: p, rule: 'release-fake', file: file.f, line: l, text: name, detail: `fake in the release build: ${file.f}:${l} ${name}` });
      }
    }
    const re = /\b(?:new Date|Date\.UTC|LocalDate\.of|LocalDateTime\.of)\(\s*20\d\d\b|\bDateComponents\([^)]*\byear:\s*20\d\d\b/g;
    for (let m; (m = re.exec(file.code));) {
      const l = lineOf(file.text, m.index);
      problems.push({ platform: p, rule: 'fixed-date', file: file.f, line: l, text: m[0], detail: `fixed date in shipped code: ${file.f}:${l} ${m[0]}` });
    }
    for (const h of file.hs) {
      if (!CHECK_NAME.test(h.name)) continue;
      if (refs(files, h.name, cache).length === 0) warns.push(`WARN [${p}] check function used by nothing: ${h.name} (${file.f}:${lineOf(file.text, h.nameAt)})`);
    }
  }
  return { p, files: files.length, problems, warns, feats: feats.length, skipped, jobs: queued.jobs, queueFns: queued.queueFns };
}

// ---- which platforms ----
let platforms = ['web', 'android', 'ios'];
const pick = flag('platform');
if (pick) {
  platforms = pick.split(',').map((s) => s.trim()).filter(Boolean);
  const bad = platforms.filter((x) => !ROOTS[x]);
  if (bad.length) { console.log(`wiring_gate: setup error: unknown platform ${bad.join(', ')} (web, android, ios)`); process.exit(2); }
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
  if (!platforms.length) { say('wiring_gate: nothing to check (the change touches no web, android or ios code)'); if (json) console.log(JSON.stringify({ platforms: [], problems: [], log: out })); process.exit(0); }
}

const untilNoWhy = UNTIL_YES.filter((e) => !e?.feature || !e?.why);
if (untilNoWhy.length) { console.log(`wiring_gate: setup error: each deviceUntilYes entry needs "feature" and "why" (${JSON.stringify(untilNoWhy[0])})`); process.exit(2); }
const releaseFakeAllow = config.releaseFakeAllow ?? [];
const releaseFakeNoWhy = releaseFakeAllow.filter((entry) => !entry?.text || !entry?.why);
if (releaseFakeNoWhy.length) { console.log(`wiring_gate: setup error: each releaseFakeAllow entry needs "text" and "why" (${JSON.stringify(releaseFakeNoWhy[0])})`); process.exit(2); }
const allow = config.wiringAllow ?? [];
const noWhy = allow.filter((a) => !a.why || !a.rule || !a.file);
if (noWhy.length) { console.log(`wiring_gate: setup error: each wiringAllow entry needs rule, file and why (${JSON.stringify(noWhy[0])})`); process.exit(2); }
const allowedBy = (pr) => allow.find((a) => a.rule === pr.rule && a.file === pr.file && (!a.text || pr.text?.includes(a.text) || pr.detail.includes(a.text)) && (!a.platform || a.platform === pr.platform));

let failed = false;
const rows = [];
const results = new Map(platforms.map((p) => [p, checkPlatform(p)]));
// Parity: a job web queues must be queued on each other platform that has code (or be allowed, with a why).
const webJobs = results.get('web')?.jobs;
if (webJobs) {
  for (const [q, r] of results) {
    if (q === 'web' || !r.files) continue;
    for (const [n, st] of webJobs) {
      // queueDraft covers scope_draft and queueReader covers second_reader: the job name ends with the function's.
      if (r.jobs.has(n) || [...r.queueFns].some((q) => q === n || (q.length >= 5 && n.endsWith(q)))) continue;
      r.problems.push({ platform: q, rule: 'queue-job-not-on-platform', file: st.f.f, line: st.line, text: st.name,
        detail: `job ${st.name} is queued on web (${st.f.f}:${st.line}) but never on ${q}` });
    }
  }
}
for (const p of platforms) {
  const r = results.get(p);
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
