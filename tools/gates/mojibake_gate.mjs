// Scan the shell or app for known signs of broken text encoding.
// Usage: node tools/gates/mojibake_gate.mjs [--root <shell or app>]
import { lstatSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { finish, loadConfig, repoFiles } from './_common.mjs';

const { root } = loadConfig();
const skipDir = /^(?:configs|node_modules|build(?:-.+)?|dist(?:-.+)?|out|coverage|test-results|playwright-report|Pods|DerivedData|\.git|\.gradle|\.kotlin|\.cxx|\.build|\.vite|\.firebase)$/i;
const skipFile = /(?:^\.env(?!\.example$)|^google-services\.json$|^local\.properties$|(?:^|[-.])lock(?:\.[^.]+)?$)/i;
const broken = /\u00c3\u0192\u00e2\u20ac\u0161|\u00c3\u00a2\u00e2\u201a\u00ac|\u00c3\u201a\u00c2\u00b7|\u00c3\u0192|\u00e2\u20ac[\u0153\u009d]|\ufffd/u;
const decoder = new TextDecoder('utf-8', { fatal: true });
const problems = [];
let scanned = 0;

for (const file of [...new Set(repoFiles(root))].sort()) {
  const parts = file.split('/');
  if (skipFile.test(parts.pop()) || parts.some((part) => skipDir.test(part))) continue;
  const path = join(root, file);
  if (!lstatSync(path).isFile()) continue;
  const bytes = readFileSync(path);
  if (bytes.includes(0)) continue;
  let text;
  try { text = decoder.decode(bytes); } catch { continue; }
  scanned++;
  for (const [index, line] of text.split(/\r\n|\n|\r/u).entries()) {
    const match = broken.exec(line);
    if (match) problems.push(`${file}:${index + 1}: broken text encoding ${JSON.stringify(match[0])}`);
  }
}

finish('mojibake_gate', problems, `${scanned} text files`);
