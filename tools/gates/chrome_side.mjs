// chrome_side: a real Chrome (for Chrome's built-in model), muted, with its own test profile, that never takes the
// foreground from the owner's game. Start every real Chrome run through this file.
//
// Use from a script (Playwright attaches over CDP):
//   import { startSideChrome, deviceCheck } from '../tools/gates/chrome_side.mjs';
//   const c = await startSideChrome({ profile: 'C:/tmp/my-profile', port: 4185 });   // headless by default
//   const browser = await chromium.connectOverCDP(c.cdp);  ...  await c.stop();
// Never call page.bringToFront() in such a run.
//
// Device read: node tools/gates/chrome_side.mjs --device [--profile dir] [--minutes 20] [--out dir]
//   Headless Chrome, model downloaded once if needed, one prompt with the page's network off, focus log all along.
// Prove: node tools/gates/chrome_side.mjs --prove [--seconds 60] [--method headless|direct|nowindow|cdpwindow|task|all]
//   Logs the foreground window every 250 ms and on every change (focus_log.ps1) for the whole run, while the run
//   opens tabs, navigates, asks for focus from the page and takes screenshots. PASS = 0 log lines with this Chrome in
//   front, the window on the side monitor (windowed ways), and no process left.
// Methods: headless (default) has no window at all: 0 focus changes in 60 s while a game ran (17 Nov), and the
//   built-in model downloads and answers in it. The windowed ways (direct = node spawns chrome.exe, nowindow = from a
//   hidden conhost, cdpwindow = --no-startup-window then a CDP window, task = Task Scheduler) each logged one
//   foreground change when the window was made (under 250 ms, the game back by the next sample), so they FAIL the
//   proof: use one only when no game is up.
// Exit 3: NOT RUN (a game is up without GAME_GUARD_ALLOW=1, or free memory under 8 GB).
import { spawn, spawnSync } from 'node:child_process';
import { mkdtempSync, mkdirSync, readFileSync, writeFileSync, existsSync, rmSync } from 'node:fs';
import { tmpdir, freemem } from 'node:os';
import { join, dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { holdIfGameUp } from './_common.mjs';

const here = dirname(fileURLToPath(import.meta.url));
export const CHROME = process.env.CHROME_PATH ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe';
// The side monitor on this PC starts at x -2048 (the main one is at 0). Change with CHROME_SIDE_X and CHROME_SIDE_Y.
export const SIDE = { x: Number(process.env.CHROME_SIDE_X ?? -2048), y: Number(process.env.CHROME_SIDE_Y ?? 0) };
const CONHOST = 'C:/Windows/System32/conhost.exe';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function waitCdp(port, ms = 30000) {
  const end = Date.now() + ms;
  for (;;) {
    try { return await (await fetch(`http://127.0.0.1:${port}/json/version`)).json(); } catch {
      if (Date.now() > end) throw new Error(`Chrome did not open its debugging port ${port} in ${ms / 1000} s`);
      await sleep(250);
    }
  }
}

/** One CDP call on a target's socket. */
export async function cdpCall(wsUrl, method, params = {}) {
  const ws = new WebSocket(wsUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error(`CDP socket ${wsUrl}`)); });
  try {
    const reply = await new Promise((res, rej) => {
      const t = setTimeout(() => rej(new Error(`CDP ${method} timed out`)), 20000);
      ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id === 1) { clearTimeout(t); res(m); } };
      ws.send(JSON.stringify({ id: 1, method, params }));
    });
    if (reply.error) throw new Error(`CDP ${method}: ${reply.error.message}`);
    return reply.result;
  } finally { ws.close(); }
}

/** Chrome processes started with this profile (by command line), so only ours are ever stopped. */
export function profilePids(profile) {
  const like = resolve(profile).replace(/'/g, "''");
  const r = spawnSync('powershell.exe', ['-NoProfile', '-Command',
    `Get-CimInstance Win32_Process -Filter "Name='chrome.exe'" | Where-Object { $_.CommandLine -and $_.CommandLine.Contains('${like}') } | ForEach-Object { $_.ProcessId }`],
  { encoding: 'utf8', windowsHide: true });
  return String(r.stdout ?? '').split(/\s+/).filter(Boolean).map(Number);
}

/** Starts the side Chrome. Returns { cdp, ws, pids, method, stop }. stop() closes it and returns true when no process of it is left. */
export async function startSideChrome({ profile, port = 9333, url = 'about:blank', width = 480, height = 1000, method = 'headless', name = 'chrome_side' } = {}) {
  if (!profile) throw new Error('startSideChrome: give a profile folder (a test profile, never his own)');
  holdIfGameUp(name);
  const floor = Number(process.env.CHROME_SIDE_MIN_FREE_GB ?? 8);
  const freeGb = freemem() / 2 ** 30;
  if (freeGb < floor) { console.log(`${name}: NOT RUN: free memory ${freeGb.toFixed(1)} GB is under the ${floor} GB floor`); process.exit(3); }
  const dir = resolve(profile);
  mkdirSync(dir, { recursive: true });
  const args = [`--user-data-dir=${dir}`, `--remote-debugging-port=${port}`, `--window-position=${SIDE.x},${SIDE.y}`,
    `--window-size=${width},${height}`, '--mute-audio', '--no-first-run', '--no-default-browser-check'];
  let child;
  if (method === 'headless') child = spawn(CHROME, ['--headless=new', ...args, url], { stdio: 'ignore', windowsHide: true });
  else if (method === 'direct') child = spawn(CHROME, [...args, url], { stdio: 'ignore' });
  else if (method === 'nowindow') child = spawn(CONHOST, ['--headless', CHROME, ...args, url], { stdio: 'ignore', windowsHide: true });
  else if (method === 'cdpwindow') child = spawn(CHROME, [...args, '--no-startup-window'], { stdio: 'ignore' });
  else if (method === 'task') {
    // Task Scheduler starts it: that process has no right to take the foreground. The task is deleted at once.
    const task = `chrome_side_${port}`;
    const q = (x) => `'${String(x).replace(/'/g, "''")}'`;
    const argLine = [...args, url].map((a) => (/\s/.test(a) ? `"${a}"` : a)).join(' ');
    const ps = `$a = New-ScheduledTaskAction -Execute ${q(CHROME)} -Argument ${q(argLine)}; `
      + `Register-ScheduledTask -TaskName ${q(task)} -Action $a -Force | Out-Null; Start-ScheduledTask -TaskName ${q(task)}; `
      + `Start-Sleep -Milliseconds 1500; Unregister-ScheduledTask -TaskName ${q(task)} -Confirm:$false`;
    const r = spawnSync('powershell.exe', ['-NoProfile', '-Command', ps], { encoding: 'utf8', windowsHide: true });
    if (r.status !== 0) throw new Error(`startSideChrome task: ${String(r.stderr).trim().slice(0, 300)}`);
    child = { kill() {} };
  }
  else throw new Error(`startSideChrome: unknown method ${method}`);
  const v = await waitCdp(port);
  if (method === 'cdpwindow') {
    await cdpCall(v.webSocketDebuggerUrl, 'Target.createTarget', { url, newWindow: true, background: true, left: SIDE.x, top: SIDE.y, width, height });
  }
  const pids = profilePids(dir);
  const stop = async () => {
    try { await cdpCall(v.webSocketDebuggerUrl, 'Browser.close'); } catch { /* already closing */ }
    for (let i = 0; i < 20 && profilePids(dir).length; i++) await sleep(250);
    for (const p of profilePids(dir)) { try { process.kill(p); } catch { /* gone */ } }
    try { child.kill(); } catch { /* gone */ }
    await sleep(500);
    return profilePids(dir).length === 0;
  };
  return { cdp: `http://127.0.0.1:${port}`, ws: v.webSocketDebuggerUrl, pids, method, stop, profile: dir };
}

/** A CDP session that stays open (network emulation lasts only as long as its session). */
export async function openSession(wsUrl) {
  const ws = new WebSocket(wsUrl);
  await new Promise((res, rej) => { ws.onopen = res; ws.onerror = () => rej(new Error(`CDP socket ${wsUrl}`)); });
  let id = 0;
  const wait = new Map();
  ws.onmessage = (e) => { const m = JSON.parse(e.data); const w = wait.get(m.id); if (w) { wait.delete(m.id); w(m); } };
  const call = (method, params = {}, ms = 30000) => new Promise((res, rej) => {
    const n = ++id;
    const t = setTimeout(() => { wait.delete(n); rej(new Error(`CDP ${method} timed out`)); }, ms);
    wait.set(n, (m) => { clearTimeout(t); if (m.error) rej(new Error(`CDP ${method}: ${m.error.message}`)); else res(m.result); });
    ws.send(JSON.stringify({ id: n, method, params }));
  });
  const js = async (expression, ms = 30000) => {
    const r = await call('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true, userGesture: true }, ms);
    if (r.exceptionDetails) throw new Error(r.exceptionDetails.exception?.description ?? r.exceptionDetails.text);
    return r.result.value;
  };
  return { call, js, close: () => ws.close() };
}

/** Chrome's built-in model in this Chrome: downloads it once if needed, then asks it one question with the
 *  page's network off. Needs a page on http://127.0.0.1 (a secure context). Returns what happened, step by step. */
export async function deviceCheck(pageWs, { downloadMinutes = 20, log = () => {} } = {}) {
  const s = await openSession(pageWs);
  const out = { steps: [] };
  const step = (t) => { out.steps.push(`${new Date().toLocaleTimeString('en-US')} ${t}`); log(t); };
  try {
    const avail = () => s.js("typeof LanguageModel === 'undefined' ? 'no LanguageModel' : LanguageModel.availability()");
    out.before = await avail();
    step(`availability ${out.before}`);
    if (out.before === 'downloadable' || out.before === 'downloading') {
      await s.js("window.__dl = 0; window.__made = LanguageModel.create({ monitor(m) { m.addEventListener('downloadprogress', (e) => { window.__dl = e.loaded; }); } }).then(() => 'created', (e) => 'error ' + e.message); 'started'");
      step('download started (user gesture over CDP)');
      const end = Date.now() + downloadMinutes * 60000;
      for (let a = out.before; a !== 'available';) {
        if (Date.now() > end) throw new Error(`the model did not download in ${downloadMinutes} minutes (last: ${a})`);
        await new Promise((r) => setTimeout(r, 5000));
        a = await avail();
        const p = await s.js('window.__dl');
        if (Math.round(p * 100) % 10 === 0 || a === 'available') step(`availability ${a}, progress ${Math.round(p * 100)}%`);
      }
    }
    if ((await avail()) !== 'available') throw new Error(`model not available: ${await avail()}`);
    await s.call('Network.enable');
    await s.call('Network.emulateNetworkConditions', { offline: true, latency: 0, downloadThroughput: 0, uploadThroughput: 0 });
    out.netCheck = await s.js("fetch('https://www.gstatic.com/generate_204', { cache: 'no-store' }).then(() => 'REACHED THE NETWORK', () => 'network blocked')");
    out.onLine = await s.js('navigator.onLine');
    step(`network off for the page: ${out.netCheck}, navigator.onLine ${out.onLine}`);
    const t0 = Date.now();
    out.reply = await s.js("LanguageModel.create().then((m) => m.prompt('Reply with one word: ready'))", 180000);
    out.replyMs = Date.now() - t0;
    step(`device reply in ${out.replyMs} ms: ${JSON.stringify(String(out.reply).slice(0, 80))}`);
    out.pass = out.netCheck === 'network blocked' && typeof out.reply === 'string' && out.reply.trim().length > 0;
  } catch (e) {
    out.error = String(e.message ?? e);
    step(`ERROR ${out.error}`);
    out.pass = false;
  } finally {
    s.close();
  }
  return out;
}

async function pageTargets(port) {
  return (await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()).filter((t) => t.type === 'page');
}

async function windowLeft(c, port) {
  const [t] = await pageTargets(port);
  if (!t) return null;
  const w = await cdpCall(c.ws, 'Browser.getWindowForTarget', { targetId: t.id });
  return w.bounds;
}

// ---- the proof ----
async function prove(method, seconds, outDir, port) {
  const profile = mkdtempSync(join(tmpdir(), `chrome-side-${method}-`));
  const log = join(outDir, `focus-${method}.txt`);
  const stopFile = join(outDir, `stop-${method}.txt`);
  rmSync(stopFile, { force: true });
  const logger = spawn('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', join(here, 'focus_log.ps1'),
    '-Out', log, '-Seconds', String(seconds + 30), '-StopFile', stopFile], { stdio: 'ignore', windowsHide: true });
  for (let i = 0; i < 40 && !existsSync(log); i++) await sleep(250); // it compiles its hook first
  await sleep(750);
  const t0 = Date.now();
  const steps = [];
  const step = (s) => steps.push(`${((Date.now() - t0) / 1000).toFixed(1)} s ${s}`);
  let c;
  let bounds = null;
  let stopped = false;
  const pids = new Set();
  try {
    c = await startSideChrome({ profile, port, method, name: `chrome_side ${method}` });
    c.pids.forEach((p) => pids.add(p));
    step(`started, pids ${c.pids.join(',')}`);
    // what a real run does: a new tab, navigations, the page asking for focus, screenshots
    const html = (n) => `data:text/html,<title>side ${n}</title><h1>side ${n}</h1>`;
    await cdpCall(c.ws, 'Target.createTarget', { url: html('tab') });
    step('new tab');
    let n = 0;
    while (Date.now() - t0 < seconds * 1000) {
      const [pg] = await pageTargets(port);
      if (pg) {
        await cdpCall(pg.webSocketDebuggerUrl, 'Page.navigate', { url: html(++n) });
        await sleep(400);
        await cdpCall(pg.webSocketDebuggerUrl, 'Runtime.evaluate', { expression: 'window.focus(); document.title' });
        await cdpCall(pg.webSocketDebuggerUrl, 'Page.captureScreenshot', {});
        if (n % 4 === 0) profilePids(profile).forEach((p) => pids.add(p));
      }
      await sleep(2000);
    }
    step(`${n} navigations, focus asks and screenshots`);
    bounds = await windowLeft(c, port);
    step(`window ${JSON.stringify(bounds)}`);
  } finally {
    if (c) stopped = await c.stop();
    step(stopped ? 'stopped, no process left' : 'STOP FAILED: a process is left');
    await sleep(1000);
    writeFileSync(stopFile, 'stop');
    await new Promise((r) => { logger.once('exit', r); setTimeout(r, 10000); });
    rmSync(profile, { recursive: true, force: true });
  }
  const lines = existsSync(log) ? readFileSync(log, 'utf8').split(/\r?\n/).filter(Boolean).map((l) => l.split('|')) : [];
  const samples = lines.filter((l) => l[1] === 'sample');
  const ours = lines.filter((l) => pids.has(Number(l[2])) || (l[3] === 'chrome' && /side \d|side tab|about:blank/.test(l[5] ?? '')));
  const top = {};
  for (const l of samples) top[l[3]] = (top[l[3]] ?? 0) + 1;
  const onSide = method === 'headless' ? true : bounds ? bounds.left <= SIDE.x + 50 && bounds.left + bounds.width <= 0 : false;
  const pass = samples.length >= seconds * 4 * 0.9 && ours.length === 0 && onSide && stopped;
  return { method, pass, samples: samples.length, events: lines.length - samples.length, oursInFront: ours.length, inFront: top, bounds, onSide, stopped, steps, log, oursLines: ours.slice(0, 5).map((l) => l.join('|')) };
}

const isMain = process.argv[1] && pathToFileURL(resolve(process.argv[1])).href === import.meta.url;
// --device: Chrome's built-in model with the page's network off, in a Chrome with no window (headless), while the
// focus log runs. Keep --profile between runs so the model downloads once.
if (isMain && process.argv.includes('--device')) {
  const arg = (k, d) => { const i = process.argv.indexOf(`--${k}`); return i > 0 ? process.argv[i + 1] : d; };
  const method = arg('method', 'headless');
  const outDir = resolve(arg('out', join(tmpdir(), 'chrome-side-proof')));
  mkdirSync(outDir, { recursive: true });
  const profile = resolve(arg('profile', join(outDir, 'device-profile')));
  const { createServer } = await import('node:http');
  const server = createServer((q, r) => { r.writeHead(200, { 'content-type': 'text/html' }); r.end('<!doctype html><title>device check</title><p>device check</p>'); });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const page = `http://127.0.0.1:${server.address().port}/`;
  const log = join(outDir, `focus-device-${method}.txt`);
  const stopFile = join(outDir, `stop-device-${method}.txt`);
  rmSync(stopFile, { force: true });
  const logger = spawn('powershell.exe', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', join(here, 'focus_log.ps1'),
    '-Out', log, '-Seconds', '3600', '-StopFile', stopFile], { stdio: 'ignore', windowsHide: true });
  for (let i = 0; i < 40 && !existsSync(log); i++) await sleep(250);
  const say = (t) => console.log(`${new Date().toLocaleTimeString('en-US')} ${t}`);
  let c;
  let r = { pass: false };
  const pids = new Set();
  try {
    c = await startSideChrome({ profile, port: Number(arg('port', 9351)), url: page, method, name: `chrome_side device ${method}` });
    c.pids.forEach((p) => pids.add(p));
    const v = await (await fetch(`${c.cdp}/json/version`)).json();
    say(`${v.Browser} ${method}, profile ${profile}`);
    let pg;
    for (let i = 0; i < 40 && !pg; i++) { pg = (await pageTargets(Number(arg('port', 9351)))).find((t) => t.url.startsWith(page)); if (!pg) await sleep(250); }
    if (!pg) throw new Error('the page did not open');
    const flags = existsSync(join(profile, 'Local State')) ? JSON.parse(readFileSync(join(profile, 'Local State'), 'utf8')).browser?.enabled_labs_experiments ?? [] : [];
    say(`chrome://flags set in this profile: ${flags.length ? flags.join(', ') : 'none'}`);
    r = await deviceCheck(pg.webSocketDebuggerUrl, { downloadMinutes: Number(arg('minutes', 20)), log: say });
    profilePids(profile).forEach((p) => pids.add(p));
  } catch (e) {
    say(`ERROR ${e.message}`);
  } finally {
    if (c) say(await c.stop() ? 'Chrome closed, no process left' : 'STOP FAILED: a Chrome process is left');
    server.close();
    writeFileSync(stopFile, 'stop');
    await new Promise((res) => { logger.once('exit', res); setTimeout(res, 10000); });
  }
  const lines = existsSync(log) ? readFileSync(log, 'utf8').split(/\r?\n/).filter(Boolean).map((l) => l.split('|')) : [];
  const ours = lines.filter((l) => pids.has(Number(l[2])) || l[3] === 'chrome');
  const top = {};
  for (const l of lines.filter((x) => x[1] === 'sample')) top[l[3]] = (top[l[3]] ?? 0) + 1;
  const pass = r.pass && ours.length === 0;
  console.log(`chrome_side device ${method}: ${pass ? 'PASS' : 'FAIL'} | model reply with the network off: ${r.pass ? 'yes' : 'no'} | Chrome in front: ${ours.length} of ${lines.length} focus lines | in front by samples: ${JSON.stringify(top)}`);
  for (const l of ours.slice(0, 5)) console.log(`  IN FRONT: ${l.join('|')}`);
  console.log(`  log: ${log}`);
  process.exit(pass ? 0 : 1);
}
if (isMain && process.argv.includes('--prove')) {
  const arg = (k, d) => { const i = process.argv.indexOf(`--${k}`); return i > 0 ? process.argv[i + 1] : d; };
  const seconds = Number(arg('seconds', 60));
  const which = arg('method', 'all');
  const outDir = resolve(arg('out', join(tmpdir(), 'chrome-side-proof')));
  mkdirSync(outDir, { recursive: true });
  const methods = which === 'all' ? ['headless', 'direct', 'nowindow', 'cdpwindow', 'task'] : which.split(',');
  let allPass = true;
  for (const [i, m] of methods.entries()) {
    const r = await prove(m, seconds, outDir, 9341 + i);
    allPass &&= r.pass;
    console.log(`chrome_side ${m}: ${r.pass ? 'PASS' : 'FAIL'} | ${r.samples} samples + ${r.events} focus changes logged | this Chrome in front: ${r.oursInFront} | in front by samples: ${JSON.stringify(r.inFront)} | window left ${r.bounds?.left} top ${r.bounds?.top} (${r.onSide ? 'side monitor' : 'NOT on the side monitor'}) | ${r.stopped ? 'closed' : 'NOT closed'}`);
    for (const s of r.steps) console.log(`  ${s}`);
    for (const l of r.oursLines) console.log(`  IN FRONT: ${l}`);
    console.log(`  log: ${r.log}`);
  }
  process.exit(allPass ? 0 : 1);
}
