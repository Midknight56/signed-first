// secrets_gate: no secrets, config files, debug tokens, tool trace files or trace words in the repo,
// no trailer lines of a coding tool in commit messages, and no Blaze only SDK in the code.
// Usage: node tools/gates/secrets_gate.mjs [--tokens-file <path>]
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { homedir } from 'node:os';
import { loadConfig, repoFiles, commitMessages, read, isText, finish, decodeList } from './_common.mjs';

const { root, config, flag } = loadConfig();
const ignore = config.secretsIgnore ?? [];
const all = repoFiles(root);
const files = all.filter((f) => !ignore.some((p) => f === p || f.startsWith(p.endsWith('/') ? p : `${p}/`)));
const problems = [];
const self = new Set(['tools/gates/secrets_gate.mjs', 'tools/gates/_common.mjs']);

// Trace words and file names, kept encoded so this file does not carry them in plain text.
const TRACE_WORDS = decodeList('WyJjbGF1ZGUiLCJhbnRocm9waWMiLCJjb2RleCIsImNoYXRncHQiLCJvcGVuYWkiLCJjb3BpbG90IiwiYW50aWdyYXZpdHkiLCJjby1hdXRob3JlZC1ieSIsImdlbmVyYXRlZCB3aXRoIiwiY2xhdWRlLXNlc3Npb24iXQ==');
const TRACE_FILES = decodeList('WyJjbGF1ZGUubWQiLCJhZ2VudHMubWQiLCJnZW1pbmkubWQiLCIuY2xhdWRlLyIsIi5jb2RleC8iLCIuZ2VtaW5pLyIsIi5jdXJzb3IvIiwiLmFpZGVyIiwiLndpbmRzdXJmIl0=');
const traceRe = new RegExp(`\\b(${TRACE_WORDS.map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/ /g, '\\s+')).join('|')})\\b`, 'i');

const SECRET_FILES = [
  [/(^|\/)\.env($|\.)/i, (f) => !/\.env\.example$/i.test(f), 'an env file'],
  [/\.(keystore|jks|p8|p12|pem|key|mobileprovision)$/i, () => true, 'a key or keystore'],
  [/(^|\/)google-services\.json$/i, () => true, 'an Android Firebase config file'],
  [/(^|\/)GoogleService-Info\.plist$/i, () => true, 'an iPhone Firebase config file'],
  [/(^|\/)\.firebaserc$/i, () => true, 'a .firebaserc (keep only .firebaserc.example)'],
  [/(^|\/)\.dev\.vars$/i, () => true, 'a .dev.vars file'],
];
const CONTENT = [
  [/AIza[0-9A-Za-z_\-]{35}/, 'a Google API key'],
  [/-----BEGIN (RSA |EC |OPENSSH |)PRIVATE KEY-----/, 'a private key'],
  [/"type"\s*:\s*"service_account"/, 'a service account key'],
  [/(?:debug|app_?check|appcheck)[^\n]{0,80}\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/i, 'what looks like an App Check debug token'],
  [/\b(?:ghp|gho|ghs)_[A-Za-z0-9]{30,}/, 'a GitHub token'],
  [/\bsk-[A-Za-z0-9]{20,}/, 'an API secret key'],
];
const FORBIDDEN_IMPORTS = config.forbidImports ?? ['firebase/storage', 'firebase/functions', 'firebase-storage', 'firebase-functions', 'FirebaseStorage', 'FirebaseFunctions'];

// Debug tokens registered for these projects, read from the private file outside every repo.
const tokensFile = flag('tokens-file') ?? process.env.APPCHECK_DEBUG_TOKENS_FILE ?? join(homedir(), '.cloudflare', 'buildhybridai-appcheck-debug.local.txt');
const knownTokens = existsSync(tokensFile)
  ? [...readFileSync(tokensFile, 'utf8').matchAll(/\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi)].map((m) => m[0].toLowerCase())
  : [];

for (const f of files) {
  const lower = f.toLowerCase();
  for (const t of TRACE_FILES) {
    const hit = t.endsWith('/') ? `/${lower}`.includes(`/${t}`) : lower.split('/').pop() === t || lower.split('/').pop().startsWith(t);
    if (hit) problems.push(`${f}: a tool trace file`);
  }
  for (const [re, keep, what] of SECRET_FILES) if (re.test(f) && keep(f)) problems.push(`${f}: ${what}`);
  if (self.has(f) || !isText(f)) continue;
  const text = read(root, f);
  for (const [re, what] of CONTENT) if (re.test(text)) problems.push(`${f}: ${what}`);
  const lowerText = text.toLowerCase();
  for (const tok of knownTokens) if (lowerText.includes(tok)) problems.push(`${f}: a registered App Check debug token`);
  const lines = text.split(/\r?\n/);
  lines.forEach((line, i) => {
    if (traceRe.test(line)) problems.push(`${f}:${i + 1}: a tool trace word`);
    if (/\.(ts|tsx|js|mjs|kt|kts|swift|gradle)$/.test(f)) {
      for (const imp of FORBIDDEN_IMPORTS) if (line.includes(imp)) problems.push(`${f}:${i + 1}: uses ${imp}, which needs the paid plan`);
    }
  });
}

// A Firebase config file holds the project's API key, and an app repo goes public: it fails even in an ignored folder.
// Only the private kit repo, which keeps its configs on purpose, sets allowFirebaseConfigs in kit.gates.json.
if (!config.allowFirebaseConfigs) {
  for (const f of all.filter((f) => !files.includes(f))) {
    if (/(^|\/)(google-services\.json|GoogleService-Info\.plist)$/i.test(f)) problems.push(`${f}: a Firebase config file (an ignored folder does not excuse it)`);
  }
}

const commits = commitMessages(root);
const allowedCommits = new Map();
const allowEntries = config.secretsAllowCommits === undefined ? [] : config.secretsAllowCommits;
if (!Array.isArray(allowEntries)) problems.push('secretsAllowCommits must be a list');
else for (const entry of allowEntries) {
  const hash = typeof entry?.hash === 'string' ? entry.hash.trim().toLowerCase() : '';
  const why = typeof entry?.why === 'string' ? entry.why.trim() : '';
  if (!why) problems.push(`secretsAllowCommits entry ${hash || '(no hash)'} has no why`);
  if (!/^[0-9a-f]{7,40}$/.test(hash)) {
    problems.push(`secretsAllowCommits entry has an invalid commit hash: ${hash || '(empty)'}`);
    continue;
  }
  const matches = commits.filter((commit) => commit.hash.toLowerCase().startsWith(hash));
  if (!matches.length) {
    problems.push(`secretsAllowCommits hash ${hash} is not in the commit history`);
    continue;
  }
  if (matches.length > 1) {
    problems.push(`secretsAllowCommits hash ${hash} matches more than one commit`);
    continue;
  }
  if (why) {
    allowedCommits.set(matches[0].hash, why);
    console.log(`secrets_gate: ALLOWED commit ${matches[0].hash.slice(0, 7)}: ${why}`);
  }
}

for (const { hash, body } of commits) {
  if (!allowedCommits.has(hash) && traceRe.test(body)) problems.push(`commit ${hash.slice(0, 7)}: a tool trace word or trailer in the message`);
}

finish('secrets_gate', problems, `${files.length} files, ${knownTokens.length} known debug tokens checked`);
