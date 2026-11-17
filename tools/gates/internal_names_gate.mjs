// internal_names_gate: no internal planning names in an app repo (plan file names, old working names,
// planning repo and lane names). Scans every tracked text file, code included.
// Usage: node tools/gates/internal_names_gate.mjs [--root <repo>]
// Config: "internalNamesIgnore" in kit.gates.json lists folders to skip (the private kit skips its docs).
import { loadConfig, repoFiles, read, isText, finish, decodeList } from './_common.mjs';

const { root, config } = loadConfig();
const ignore = config.internalNamesIgnore ?? [];
const files = repoFiles(root).filter((f) => !ignore.some((p) => f === p || f.startsWith(p.endsWith('/') ? p : `${p}/`)));
// Kept encoded so this file does not carry the names in plain text.
const NAMES = decodeList('W1siXFxiU1BFQy1bQS1aYS16XVtcXHctXSoiLCAiZyJdLCBbIlxcYmhlbVtcXHNfLV0/bGVkZ2VyXFxiIiwgImdpIl0sIFsiXFxiTG9zc1sgXy1dP0xpc3RcXGIiLCAiZyJdLCBbIlxcYkxPU1NbIF8tXUxJU1RcXGIiLCAiZyJdLCBbIlxcYmxvc3MtbGlzdFxcYiIsICJnIl0sIFsiXFxiYXN0cmEtcmV2aWV3XFxiIiwgImdpIl0sIFsiXFxiZmFibGUtcGxhblxcYiIsICJnaSJdLCBbIlxcYnNoaXBhdG9udjJcXGIiLCAiZ2kiXSwgWyJcXGJidWlsZC1vcmNoZXN0cmF0aW9uXFxiIiwgImdpIl0sIFsiXFxiTEFORS1bQS1aXVtcXHctXSoiLCAiZyJdLCBbIlxcYmZiLSg/OmtpdHxhbmR8aW9zfHdlYnxjaGVja3xsZWFkfGFwcCg/Oi1bYS16MC05XSspPylcXGIiLCAiZ2kiXV0=').map(([src, flags]) => new RegExp(src, flags));

const problems = [];
for (const f of files) {
  if (!isText(f)) continue;
  read(root, f).split(/\r?\n/).forEach((line, i) => {
    // One report per name: a match inside a longer match on the same line is the same name.
    const spans = NAMES.flatMap((re) => [...line.matchAll(re)].map((m) => [m.index, m.index + m[0].length, m[0]]));
    const names = new Set(spans.filter(([a, b]) => !spans.some(([c, d]) => c <= a && b <= d && d - c > b - a)).map((x) => x[2]));
    for (const name of names) problems.push(`${f}:${i + 1}: an internal planning name ("${name}")`);
  });
}
finish('internal_names_gate', problems, `${files.length} files`);
