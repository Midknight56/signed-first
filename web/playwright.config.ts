import { execFileSync } from 'node:child_process';
import { defineConfig, devices } from '@playwright/test';

// A free port of this run's own, so two apps' browser tests can run at once. It is kept in E2E_PORT, so Playwright's
// worker processes (which load this file again) use the same port. Set E2E_PORT to choose one.
process.env.E2E_PORT ||= execFileSync(process.execPath, ['-e',
  "const s=require('net').createServer().listen(0,'127.0.0.1',()=>{process.stdout.write(String(s.address().port));s.close()})"],
{ encoding: 'utf8' });
const PORT = Number(process.env.E2E_PORT);

export default defineConfig({
  testDir: 'tests/e2e',
  // Stops a direct `npx playwright test` while a game is up (exit 3 NOT RUN: game up). Kit file, runs once.
  globalSetup: '../tools/gates/playwright_guard.mjs',
  timeout: 60_000,
  workers: 2,
  reporter: [['list']],
  use: {
    baseURL: `http://127.0.0.1:${PORT}`,
    headless: true,
    launchOptions: { args: ['--mute-audio'] },
  },
  projects: [
    { name: 'phone', use: { ...devices['Desktop Chrome'], viewport: { width: 390, height: 844 }, hasTouch: true } },
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 800 } } },
  ],
  webServer: {
    command: `npx vite --port ${PORT} --strictPort --host 127.0.0.1`,
    url: `http://127.0.0.1:${PORT}/?fake=1`,
    reuseExistingServer: true,
    timeout: 60_000,
  },
});
