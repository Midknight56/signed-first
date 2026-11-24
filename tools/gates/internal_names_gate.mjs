// internal_names_gate: no internal planning names in an app repo (plan file names, old working names,
// planning repo names, work stream names, the contest site). Scans every tracked text file, code included.
// Usage: node tools/gates/internal_names_gate.mjs [--root <repo>]
// Config in kit.gates.json: "internalNamesIgnore" lists folders to skip (the private kit skips its docs);
// "internalNamesAllow" lists exact phrases that may stay, each with "text" and "why".
// A street name stays without a config line: a capitalised word, a space, then the name with a capital
// (an address in a made up bill or test).
import { loadConfig, repoFiles, read, isText, finish, decodeList } from './_common.mjs';

const { root, config } = loadConfig();
const ignore = config.internalNamesIgnore ?? [];
const allow = (config.internalNamesAllow ?? []).map((a) => a?.text).filter(Boolean);
const files = repoFiles(root).filter((f) => !ignore.some((p) => f === p || f.startsWith(p.endsWith('/') ? p : `${p}/`)));
// Kept encoded so this file does not carry the names in plain text.
const NAMES = decodeList('W1siXFxiU1BFQy1bQS1aYS16XVtcXHctXSoiLCJnIl0sWyJcXGJoZW1bXFxzXy1dP2xlZGdlclxcYiIsImdpIl0sWyJcXGJMb3NzWyBfLV0/TGlzdFxcYiIsImciXSxbIlxcYkxPU1NbIF8tXUxJU1RcXGIiLCJnIl0sWyJcXGJsb3NzLWxpc3RcXGIiLCJnIl0sWyJcXGJhc3RyYS1yZXZpZXdcXGIiLCJnaSJdLFsiXFxiZmFibGUtcGxhblxcYiIsImdpIl0sWyJcXGJzaGlwYXRvbnYyXFxiIiwiZ2kiXSxbIlxcYmJ1aWxkLW9yY2hlc3RyYXRpb25cXGIiLCJnaSJdLFsiXFxiTEFORS1bQS1aXVtcXHctXSoiLCJnIl0sWyJcXGJmYi0oPzpraXR8YW5kfGlvc3x3ZWJ8Y2hlY2t8bGVhZHxhcHAoPzotW2EtejAtOV0rKT8pXFxiIiwiZ2kiXSxbIig/PCFbXFx3LV0pbGFuZSg/IVtcXHctXSkiLCJnaSJdLFsiKD88IVtcXHctXSlkZXZwb3N0KD8hW1xcdy1dKSIsImdpIl1d').map(([src, flags]) => new RegExp(src, flags));

// A street address: "Copper Lane", "Old Mill Lane". Only the capitalised name after a capitalised word.
const STREET = /(?:^|[^A-Za-z])[A-Z][a-z]+ L[a]ne$/;
const allowed = (line, a, b) => STREET.test(line.slice(0, b)) && line.slice(a, b) === 'L' + 'ane'
  || allow.some((text) => { for (let at = line.indexOf(text); at >= 0; at = line.indexOf(text, at + 1)) if (at <= a && b <= at + text.length) return true; return false; });

const problems = [];
for (const f of files) {
  if (!isText(f)) continue;
  read(root, f).split(/\r?\n/).forEach((line, i) => {
    // One report per name: a match inside a longer match on the same line is the same name.
    const spans = NAMES.flatMap((re) => [...line.matchAll(re)].map((m) => [m.index, m.index + m[0].length, m[0]]))
      .filter(([a, b]) => !allowed(line, a, b));
    const names = new Set(spans.filter(([a, b]) => !spans.some(([c, d]) => c <= a && b <= d && d - c > b - a)).map((x) => x[2]));
    for (const name of names) problems.push(`${f}:${i + 1}: an internal planning name ("${name}")`);
  });
}
finish('internal_names_gate', problems, `${files.length} files`);
