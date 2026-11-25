// Fail on regex flags that Android's regex engine (ICU) rejects at run time. Desktop Java accepts them, so JVM and
// Robolectric tests pass while the app crashes on a phone the first time the pattern is built.
// Receipt: Delay Due 4170d31 on the emulator, "PatternSyntaxException: Syntax error in regexp pattern near index 3"
// for an inline U flag before \s+, thrown from a top level val, so the screen that loads it crashed.
// Scans the Kotlin and Java that runs on the phone; JVM only unit tests (src/test) are skipped.
// Usage: node tools/gates/android_regex_gate.mjs [--root <shell or app>]
import { lstatSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { finish, loadConfig, repoFiles } from './_common.mjs';

const { root } = loadConfig();
const skipDir = /^(?:node_modules|build(?:-.+)?|out|\.git|\.gradle|\.kotlin|\.cxx|\.idea)$/i;
const source = /\.(?:kt|kts|java)$/i;
// An inline flag group such as (?U) or (?iU:...) with the U flag (UNICODE_CHARACTER_CLASS).
const inlineFlag = /\(\?[A-Za-z]*U[A-Za-z]*(?:-[A-Za-z]*)?[):]/;
const flagConstant = /\bUNICODE_CHARACTER_CLASS\b/;
const problems = [];
let scanned = 0;

for (const file of [...new Set(repoFiles(root))].sort()) {
  if (!source.test(file)) continue;
  const parts = file.split('/');
  if (parts.some((part) => skipDir.test(part))) continue;
  if (parts.join('/').includes('/src/test/')) continue;
  const path = join(root, file);
  if (!lstatSync(path).isFile()) continue;
  scanned++;
  const text = readFileSync(path, 'utf8');
  for (const [index, line] of text.split(/\r\n|\n|\r/u).entries()) {
    const match = inlineFlag.exec(line) ?? flagConstant.exec(line);
    if (match) problems.push(`${file}:${index + 1}: Android's regex engine rejects ${JSON.stringify(match[0])}; use an explicit class such as [\\s\\u000B\\u0085\\p{Z}] for Unicode white space`);
  }
  const kotlin = !/\.java$/i.test(file);
  for (const { line, pattern, name } of patternLiterals(text, kotlin)) {
    const where = name ? ` in ${name}, which is built as a pattern in this file` : '';
    for (const problem of braceProblems(pattern)) {
      problems.push(`${file}:${line}: Android's regex engine rejects a bare ${problem}${where}; escape it (\\{ or \\}) unless it is a count such as {2} or {1,3}`);
    }
  }
}

// Receipt for the brace rule: Delay Due 59581a8 on a Pixel, "Syntax error in regexp pattern near index 60", for the bare
// } closing \{pack\.(...)}. ICU takes a brace only as part of a count; desktop Java also takes a bare }.

function lineOf(text, at) {
  return text.slice(0, at).split('\n').length;
}

/** A Kotlin or Java string literal starting at `at` (a quote): its pattern text (escapes undone) and where it ends. */
function readLiteral(text, at, kotlin) {
  if (kotlin && text.startsWith('"""', at)) {
    const end = text.indexOf('"""', at + 3);
    if (end < 0) return null;
    return { body: text.slice(at + 3, end), end: end + 3 };
  }
  let i = at + 1;
  let body = '';
  while (i < text.length && text[i] !== '"' && text[i] !== '\n') {
    if (text[i] === '\\' && i + 1 < text.length) {
      const c = text[i + 1];
      body += c === '\\' ? '\\' : c === '"' ? '"' : c === '$' ? '\0' : c === 'n' ? '\n' : c === 't' ? '\t' : '\\' + c;
      i += 2;
    } else body += text[i++];
  }
  return text[i] === '"' ? { body, end: i + 1 } : null;
}

/** Each literal passed straight to Regex(, Pattern.compile( or put before .toRegex(, with the line it starts on. */
function patternLiterals(text, kotlin) {
  const out = [];
  const add = (at, literal) => {
    // A Kotlin template (${x} or $x) is not part of the pattern: its braces are the language's.
    const body = kotlin ? literal.body.replace(/\$\{[^}]*\}/g, '\0').replace(/\$[A-Za-z_]\w*/g, '\0') : literal.body;
    out.push({ line: lineOf(text, at), pattern: body, name: literal.name });
  };
  for (const m of text.matchAll(/\b(?:Regex|Pattern\.compile)\(\s*(?=")/g)) {
    const at = m.index + m[0].length;
    const literal = readLiteral(text, at, kotlin);
    if (literal) add(at, literal);
  }
  if (kotlin) {
    for (const m of text.matchAll(/("""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*")\s*\.toRegex\(/g)) {
      const literal = readLiteral(text, m.index, kotlin);
      if (literal) add(m.index, literal);
    }
  }
  // A string constant (Kotlin val or const val, Java final String) that reaches a pattern call by name in the same file.
  const declaration = kotlin
    ? /\b(?:const\s+)?val\s+([A-Za-z_]\w*)\s*(?::\s*String\s*)?=\s*(?=")/g
    : /\bfinal\s+String\s+([A-Za-z_]\w*)\s*=\s*(?=")/g;
  for (const m of text.matchAll(declaration)) {
    const name = m[1];
    const used = new RegExp(`\\b(?:Regex|Pattern\\.compile)\\(\\s*${name}\\b|\\b${name}\\s*\\.toRegex\\(`).test(text);
    if (!used) continue;
    const at = m.index + m[0].length;
    const literal = readLiteral(text, at, kotlin);
    if (literal) add(at, { ...literal, name });
  }
  return out;
}

/** Each brace ICU refuses: a { that does not start a count, a } that does not end one. Escapes, classes and \p{..} are skipped. */
function braceProblems(pattern) {
  const out = [];
  let inClass = false;
  for (let i = 0; i < pattern.length; i++) {
    const c = pattern[i];
    if (c === '\\') {
      if ('pPxN'.includes(pattern[i + 1] ?? '') && pattern[i + 2] === '{') {
        const close = pattern.indexOf('}', i + 2);
        i = close < 0 ? pattern.length : close;
      } else i++;
    } else if (inClass) {
      if (c === ']') inClass = false;
    } else if (c === '[') inClass = true;
    else if (c === '{') {
      const count = /^\{\d+(?:,\d*)?\}/.exec(pattern.slice(i));
      if (count) i += count[0].length - 1;
      else out.push(`{ (at ${i})`);
    } else if (c === '}') out.push(`} (at ${i})`);
  }
  return out;
}

finish('android_regex_gate', problems, `${scanned} Kotlin and Java files`);
