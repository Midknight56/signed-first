// billing_gate: fails unless the Firebase project has no billing linked (billingEnabled is false).
// Reads https://cloudbilling.googleapis.com/v1/projects/<id>/billingInfo with the Firebase CLI's sign in.
// Usage: node tools/gates/billing_gate.mjs [--project <id>] [--response-file <json>] [--receipt <path>]
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { homedir } from 'node:os';
import { execSync } from 'node:child_process';
import { loadConfig, finish, isKitOwnShell, skip } from './_common.mjs';

const { root, config, flag } = loadConfig();
// The kit's own shell names no live project of ours: billingInfo answers 403 for it, which said nothing about billing.
if (isKitOwnShell(root) && !flag('response-file')) {
  skip('billing_gate', `the kit's own shell: ${config.projectId ?? 'its project id'} is the template's name, not a live project; each app checks its own`);
}
const projects = [flag('project') ?? config.projectId].flat().filter(Boolean);
if (projects.length === 0) finish('billing_gate', ['no project id: set "projectId" in kit.gates.json or pass --project']);

function accessToken() {
  if (process.env.GCP_ACCESS_TOKEN) return process.env.GCP_ACCESS_TOKEN;
  const store = join(homedir(), '.config', 'configstore', 'firebase-tools.json');
  const readTok = () => (existsSync(store) ? JSON.parse(readFileSync(store, 'utf8')).tokens ?? {} : {});
  let t = readTok();
  if (!t.access_token || (t.expires_at ?? 0) < Date.now() + 60_000) {
    // Any CLI call refreshes the stored token.
    try { execSync('firebase projects:list --json', { stdio: 'ignore', timeout: 120_000 }); } catch { /* reported below */ }
    t = readTok();
  }
  if (!t.access_token) throw new Error('no sign in: run "firebase login" on this machine, or set GCP_ACCESS_TOKEN');
  return t.access_token;
}

async function billingInfo(id) {
  const file = flag('response-file');
  if (file) return { status: 200, body: JSON.parse(readFileSync(file, 'utf8')) };
  const res = await fetch(`https://cloudbilling.googleapis.com/v1/projects/${encodeURIComponent(id)}/billingInfo`, {
    headers: { Authorization: `Bearer ${accessToken()}` },
  });
  return { status: res.status, body: await res.json().catch(() => ({})) };
}

const problems = [];
const lines = [`billing_gate ${new Date().toISOString()}`];
for (const id of projects) {
  try {
    const { status, body } = await billingInfo(id);
    lines.push(`${id}: HTTP ${status} billingEnabled=${body.billingEnabled === true} billingAccountName=${body.billingAccountName ? 'set' : 'none'}`);
    if (status !== 200) problems.push(`${id}: HTTP ${status} ${body.error?.message ?? ''}`.trim());
    else if (body.billingEnabled !== false && body.billingEnabled !== undefined) problems.push(`${id}: billing is linked (billingEnabled is ${body.billingEnabled})`);
    else if (body.billingAccountName) problems.push(`${id}: a billing account is named (${body.billingAccountName})`);
  } catch (e) {
    problems.push(`${id}: ${e.message}`);
    lines.push(`${id}: ERROR ${e.message}`);
  }
}
const receipt = flag('receipt') ?? (config.receipts ? join(config.receipts, 'billing-gate.txt') : null);
if (receipt) {
  const p = join(root, receipt);
  const text = `${lines.join('\n')}\nresult: ${problems.length ? 'FAIL' : 'PASS'}\n`;
  // Rewrite only when the answer changed. The first line is the time stamp; a rewrite for it alone left every clean
  // clone dirty after the gates ran.
  const body = (t) => t.replace(/\r\n/g, '\n').split('\n').slice(1).join('\n');
  if (!existsSync(p) || body(readFileSync(p, 'utf8')) !== body(text)) {
    mkdirSync(dirname(p), { recursive: true });
    writeFileSync(p, text);
  }
}
finish('billing_gate', problems, `${projects.join(', ')}: no billing linked`, { soft: true });
