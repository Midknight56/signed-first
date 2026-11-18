// Shared parts of the browser gates (layout_gate, a11y_gate): the memory floor, Playwright from the app's own web
// folder, the app's preview server, and the route steps from layout.routes.json.
import { join, isAbsolute } from 'node:path';
import { createRequire } from 'node:module';
import { spawn, execFileSync } from 'node:child_process';
import { createServer, connect } from 'node:net';
import { freemem } from 'node:os';

/** Waits until free memory is over the floor. Returns null when it is, or the "not run" line when the wait ran out. */
export async function waitForMemory(gate, floorGb, waitMin) {
  const deadline = Date.now() + waitMin * 60_000;
  while (freemem() / 2 ** 30 < floorGb) {
    if (Date.now() >= deadline) return `${gate}: NOT RUN: free memory ${(freemem() / 2 ** 30).toFixed(1)} GB is under the ${floorGb} GB floor`;
    console.log(`${gate}: waiting for memory (${(freemem() / 2 ** 30).toFixed(1)} GB free, need ${floorGb} GB)`);
    await new Promise((r) => setTimeout(r, 15_000));
  }
  return null;
}

/** The folder Playwright (and axe-core) come from: the app's web folder unless the routes file names another. */
export function packagesDir(root, cfg) {
  const from = process.env.LAYOUT_PLAYWRIGHT_FROM ?? cfg.playwrightFrom ?? 'web';
  return isAbsolute(from) ? from : join(root, from);
}

/** Chromium from @playwright/test in that folder, or an error with the fix. */
export function loadChromium(fromDir) {
  try {
    return { chromium: createRequire(join(fromDir, 'package.json'))('@playwright/test').chromium };
  } catch {
    return { error: `@playwright/test not found from ${fromDir} (add "@playwright/test": "1.65.1" to its devDependencies and run npm install; then "npx playwright install --only-shell chromium")` };
  }
}

export async function runStep(page, step) {
  if (step.click) await page.click(step.click);
  else if (step.fill) await page.fill(step.fill[0], step.fill[1]);
  else if (step.press) await page.keyboard.press(step.press);
  else if (step.waitFor) await page.waitForSelector(step.waitFor, { timeout: 15_000 });
  else if (step.wait) await page.waitForTimeout(step.wait);
  else if (step.eval) await page.evaluate(step.eval);
}

// A server that answers 404 at the base URL is up but has nothing to serve (vite preview with no build folder): every
// screen would then wait out its waitFor. It is a setup error once it has said 404 for notFoundMs.
// A gate never tests or stops a program it did not start (18 Nov: one lane's gate hit another lane's server on 4191).
// "{port}" in the command and url gets a free port of this gate's own. A fixed port that already answers is refused.
// The child carries the url it serves on as child.url.
export async function startServer(command, url, cwd, notFoundMs = 15_000) {
  if (url.includes('{port}')) {
    const port = await freePort();
    command = command.replaceAll('{port}', String(port));
    url = url.replaceAll('{port}', String(port));
  } else {
    const u = new URL(url);
    const port = Number(u.port || (u.protocol === 'https:' ? 443 : 80));
    if (await answers(u.hostname, port)) {
      throw new Error(`port ${port} is already in use by another program; the gate will not test or stop it. Use "{port}" in serve.command and serve.url for a free port: ${command}`);
    }
  }
  const child = spawn(command, { cwd, shell: true, windowsHide: true, stdio: 'ignore' });
  child.url = url;
  const until = Date.now() + 90_000;
  let first404 = null;
  while (Date.now() < until) {
    if (child.exitCode !== null) throw new Error(`server command exited with ${child.exitCode}: ${command}`);
    try {
      const r = await fetch(url);
      if (r.status === 404) {
        first404 ??= Date.now();
        if (Date.now() - first404 >= notFoundMs) {
          stopServer(child);
          throw new Error(`server at ${url} answered HTTP 404 for ${Math.round(notFoundMs / 1000)} s: nothing to serve (is the app built? the serve command must build first): ${command}`);
        }
      } else if (r.status < 500) return child;
    } catch (e) {
      if (String(e.message).startsWith('server at ')) throw e;
      /* not up yet */
    }
    await new Promise((r) => setTimeout(r, 500));
  }
  stopServer(child);
  throw new Error(`server did not answer at ${url} within 90 s`);
}

/** A port no program holds now, from the system. */
export function freePort() {
  return new Promise((ok, fail) => {
    const s = createServer();
    s.once('error', fail);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => ok(port)); });
  });
}

/** True when something accepts a connection on host:port. */
function answers(host, port) {
  return new Promise((ok) => {
    const c = connect({ host, port });
    c.setTimeout(1000);
    c.once('connect', () => { c.destroy(); ok(true); });
    c.once('timeout', () => { c.destroy(); ok(false); });
    c.once('error', () => ok(false));
  });
}

/** Rejects with "no answer in N s" when the promise has not settled in ms (a page.evaluate has no time limit of its own). */
export function withDeadline(promise, ms) {
  let timer;
  return Promise.race([
    promise,
    new Promise((_, reject) => { timer = setTimeout(() => reject(new Error(`no answer in ${Math.round(ms / 1000)} s`)), ms); }),
  ]).finally(() => clearTimeout(timer));
}

export function stopServer(child) {
  if (child.exitCode !== null) return;
  if (process.platform === 'win32') {
    try { execFileSync('taskkill', ['/pid', String(child.pid), '/T', '/F'], { stdio: 'ignore' }); } catch { /* already gone */ }
  } else {
    child.kill('SIGTERM');
  }
}

export const slug = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
