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
  for (const [index, line] of readFileSync(path, 'utf8').split(/\r\n|\n|\r/u).entries()) {
    const match = inlineFlag.exec(line) ?? flagConstant.exec(line);
    if (match) problems.push(`${file}:${index + 1}: Android's regex engine rejects ${JSON.stringify(match[0])}; use an explicit class such as [\\s\\u000B\\u0085\\p{Z}] for Unicode white space`);
  }
}

finish('android_regex_gate', problems, `${scanned} Kotlin and Java files`);
