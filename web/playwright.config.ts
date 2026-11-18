import { defineConfig, devices } from '@playwright/test';

const PORT = 4181; // lane B uses 4180 to 4189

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
