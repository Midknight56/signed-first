// public_text_gate: public text has no dash between words and no banned word.
// Lets through: code (fenced and inline), web addresses, file names and paths, and the quoted names in
// "publicTextAllow" (another product's own setting name, for example a Chrome flag).
// Usage: node tools/gates/public_text_gate.mjs [file or folder ...]   (default: "publicText" in kit.gates.json)
import { existsSync, statSync } from 'node:fs';
import { join } from 'node:path';
import { loadConfig, walk, read, finish } from './_common.mjs';

const { root, config, files } = loadConfig();
const targets = files.length ? files : config.publicText ?? ['README.md', 'docs'];
const allowQuoted = config.publicTextAllow ?? [];
// Machine logs are proof, not prose: skipped. Ids the app owns (its project id) are names, not dashes.
const skip = config.publicTextSkip ?? ['docs/receipts/'];
// "publicTextIds": [{ "text": "PdfBox-Android", "why": "the library name in the licence notices" }]. An entry with no
// why is a setup problem, so every name let past the dash rule says why.
const idEntries = config.publicTextIds ?? [];
const badIds = idEntries.filter((e) => !e || typeof e !== 'object' || typeof e.text !== 'string' || !e.text.trim() || typeof e.why !== 'string' || !e.why.trim());
const ownIds = [config.projectId, ...idEntries.filter((e) => !badIds.includes(e)).map((e) => e.text)].filter(Boolean);
// A contest entry must quote the judging criteria word for word, and the rules' own words may hold a dash
// ("non-obvious"). "publicTextQuoteSource" names the saved rules file. A quote of five or more words that holds a
// dash is let through only when it is in that file exactly (spaces and curly apostrophes aside). Any other dash fails.
const quoteSource = config.publicTextQuoteSource;
const setupProblems = [];
for (const e of badIds) setupProblems.push(`kit.gates.json: each publicTextIds entry needs "text" and "why": ${JSON.stringify(e)}`);
const squash = (s) => s.replace(/[‘’]/g, "'").replace(/\s+/g, ' ').trim();
let rulesText = null;
if (quoteSource) {
  if (existsSync(join(root, quoteSource))) rulesText = squash(read(root, quoteSource));
  else setupProblems.push(`kit.gates.json: publicTextQuoteSource ${quoteSource} not found`);
}
const DASH_IN_WORDS = /[\p{L}\p{N}]-[\p{L}\p{N}]/u;
function dropExactQuotes(t) {
  if (!rulesText) return t;
  return t.replace(/"([^"]{1,400})"|“([^”]{1,400})”/g, (m, a, b) => {
    const q = squash(a ?? b);
    if (!DASH_IN_WORDS.test(q) || q.split(' ').length < 5 || !rulesText.includes(q)) return m;
    return m.replace(/[^\n]/g, ' ');
  });
}

const BANNED = [
  'sandbox', 'fake', 'fakes', 'faked', 'sample', 'samples', 'simulated', 'simulation', 'for this demo',
  'revolutionary', 'revolutionize', 'game changer', 'cutting edge', 'seamless', 'seamlessly', 'effortless',
  'effortlessly', 'groundbreaking', 'unleash', 'supercharge', 'world class', 'best in class', 'blazing',
  'next generation', 'state of the art', 'magical',
];
const bannedRe = new RegExp(`\\b(${BANNED.map((w) => w.replace(/ /g, '\\s+')).join('|')})\\b`, 'i');
const DASH_WORDS = /[\p{L}\p{N}]-[\p{L}]|[\p{L}]-[\p{N}]/u;
const LONG_DASH = /[‒–—―⸺⸻]/;

function clean(text, file) {
  let t = text;
  if (/\.md$/i.test(file)) {
    t = t.replace(/```[\s\S]*?```/g, (m) => '\n'.repeat(m.split('\n').length - 1));
    t = t.replace(/`[^`\n]*`/g, ' ');
    t = t.replace(/\]\([^)]*\)/g, '] '); // link targets
    t = t.replace(/<!--[\s\S]*?-->/g, ' ');
    t = t.replace(/^\s*\|?\s*:?-{3,}.*$/gm, ' '); // table rule rows
    t = t.replace(/^\s*-{3,}\s*$/gm, ' '); // horizontal rules
    t = t.replace(/^(\s*)[-*+] /gm, '$1  '); // list bullets
  }
  if (/\.(vtt|srt)$/i.test(file)) t = t.split(/\r?\n/).map((l) => (l.includes('-->') ? '' : l)).join('\n');
  t = dropExactQuotes(t);
  for (const q of allowQuoted) t = t.split(`"${q}"`).join(' ').split(`'${q}'`).join(' ').split(`“${q}”`).join(' ');
  for (const id of ownIds) t = t.split(id).join(' ');
  t = t.replace(/\b\d{4}-\d{2}-\d{2}(?:[T ][\d:.]+Z?)?\b/g, ' '); // dates and times
  t = t.replace(/\b(?:gemini|gemma|imagen|veo)-[a-z0-9][a-z0-9.-]*/gi, ' '); // model names
  t = t.replace(/\b[a-z][a-z0-9+.-]*:\/\/\S+/gi, ' '); // web addresses
  t = t.replace(/\b(?:www\.)\S+/gi, ' ');
  t = t.replace(/(?:^|\s)[\w.@-]*[\\/][\w./\\@-]+/g, ' '); // paths
  t = t.replace(/\b[\w-]+\.(?:md|json|ts|tsx|js|mjs|kt|swift|txt|vtt|srt|png|jpg|pdf|html|css|yml|yaml|xml|gradle|plist)\b/gi, ' '); // file names
  return t;
}

function jsonStrings(text) {
  const out = [];
  const visit = (v, path) => {
    if (typeof v === 'string') out.push([path, v]);
    else if (Array.isArray(v)) v.forEach((x, i) => visit(x, `${path}[${i}]`));
    else if (v && typeof v === 'object') for (const [k, x] of Object.entries(v)) visit(x, path ? `${path}.${k}` : k);
  };
  visit(JSON.parse(text), '');
  return out;
}

const list = targets.flatMap((t) => {
  const p = join(root, t);
  if (!existsSync(p)) return [];
  return statSync(p).isDirectory() ? walk(root, t).filter((f) => /\.(md|txt|vtt|srt|json|strings|xml)$/i.test(f)) : [t];
}).filter((f) => !skip.some((d) => f.startsWith(d)));

const problems = [...setupProblems];
for (const f of list) {
  const raw = read(root, f);
  const units = /\.json$/i.test(f)
    ? (() => { try { return jsonStrings(raw).map(([k, v]) => [k, clean(v, f)]); } catch { return [['(file)', 'not valid JSON']]; } })()
    : clean(raw, f).split(/\r?\n/).map((l, i) => [String(i + 1), l]);
  for (const [where, text] of units) {
    const dash = LONG_DASH.test(text) ? 'a long dash' : DASH_WORDS.test(text) ? `a dash between words ("${text.match(/\S*[\p{L}\p{N}]-[\p{L}\p{N}]\S*/u)?.[0]}")` : null;
    if (dash) problems.push(`${f}:${where}: ${dash}`);
    const b = text.match(bannedRe);
    if (b) problems.push(`${f}:${where}: the word "${b[1]}"`);
  }
}
finish('public_text_gate', problems, `${list.length} files`);
