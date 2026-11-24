// Delete my data on the local emulators (npm run e2e:cloud): the real Firebase code against Auth (9102) and Firestore
// (8082) with firestore.rules, demo project only, so nothing here reaches the live project. Headless, muted.
import { execFileSync } from 'node:child_process';
import { defineConfig, devices } from '@playwright/test';
import { delimiter, join } from 'node:path';

// The Firestore emulator needs Java 21: JAVA21_HOME names it, else the java on PATH is used.
const java = process.env.JAVA21_HOME;
// A free port of this run's own, so two apps' browser tests can run at once. It is kept in E2E_PORT, so Playwright's
// worker processes (which load this file again) use the same port. Set E2E_PORT to choose one.
process.env.E2E_PORT ||= execFileSync(process.execPath, ['-e',
  "const s=require('net').createServer().listen(0,'127.0.0.1',()=>{process.stdout.write(String(s.address().port));s.close()})"],
{ encoding: 'utf8' });
const PORT = Number(process.env.E2E_PORT);

export default defineConfig({
  testDir: 'tests/e2e-cloud',
  globalSetup: '../tools/gates/playwright_guard.mjs',
  timeout: 90_000,
  workers: 1,
  reporter: [['list']],
  use: { baseURL: `http://127.0.0.1:${PORT}`, headless: true, launchOptions: { args: ['--mute-audio'] }, trace: 'retain-on-failure' },
  projects: [
    { name: 'phone', use: { ...devices['Desktop Chrome'], viewport: { width: 390, height: 844 }, hasTouch: true } },
    { name: 'desktop', use: { ...devices['Desktop Chrome'], viewport: { width: 1280, height: 800 } } },
  ],
  webServer: [
    {
      command: 'npx --no-install firebase --config ../firebase.json emulators:start --only auth,firestore --project demo-signed-first',
      url: 'http://127.0.0.1:8082',
      reuseExistingServer: true,
      timeout: 120_000,
      env: java ? { JAVA_HOME: java, PATH: join(java, 'bin') + delimiter + (process.env.PATH ?? process.env.Path ?? '') } : {},
    },
    {
      command: `npx --no-install vite --port ${PORT} --strictPort --host 127.0.0.1`,
      url: `http://127.0.0.1:${PORT}`,
      reuseExistingServer: false,
      timeout: 60_000,
      env: {
        VITE_FIREBASE_API_KEY: 'demo-key', VITE_FIREBASE_PROJECT_ID: 'demo-signed-first', VITE_FIREBASE_APP_ID: '1:1:web:1',
        VITE_FIREBASE_AUTH_DOMAIN: 'demo-signed-first.firebaseapp.com', VITE_APP_CHECK_DEBUG_TOKEN: '', VITE_USE_EMULATORS: '1',
      },
    },
  ],
});
