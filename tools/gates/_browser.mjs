// Shared parts of the browser gates (layout_gate, a11y_gate): the memory floor, Playwright from the app's own web
// folder, the app's preview server, and the route steps from layout.routes.json.
import { join, isAbsolute } from 'node:path';
import { createRequire } from 'node:module';
import { spawn, execFileSync } from 'node:child_process';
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

export async function startServer(command, url, cwd) {
  const child = spawn(command, { cwd, shell: true, windowsHide: true, stdio: 'ignore' });
  const until = Date.now() + 90_000;
  while (Date.now() < until) {
    if (child.exitCode !== null) throw new Error(`server command exited with ${child.exitCode}: ${command}`);
    try { const r = await fetch(url); if (r.status < 500) return child; } catch { /* not up yet */ }
    await new Promise((r) => setTimeout(r, 500));
  }
  stopServer(child);
  throw new Error(`server did not answer at ${url} within 90 s`);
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
