// Manual check against the real Firebase project (not part of the test runs): the app signs in anonymously by itself.
// Start the dev server first: npx vite --host 127.0.0.1 --port 4182 --strictPort (needs .env.local at the repo root).
// Run from web/: node tests/real/signin.mjs
import { chromium } from '@playwright/test';
import { holdIfGameUp } from '../../../tools/gates/_common.mjs';

holdIfGameUp('signin'); // opens a browser: not while a game is up (exit 3)

const base = process.argv[2] ?? 'http://127.0.0.1:4182/';
const browser = await chromium.launch({ headless: true, args: ['--mute-audio'] });
const page = await browser.newPage({ viewport: { width: 390, height: 844 } });
const errors = [];
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text().slice(0, 200)); });
await page.goto(base);
await page.getByRole('button', { name: /^(Skip|Set up)$/ }).first().click();
await page.getByRole('button', { name: 'Use a ready workspace' }).click();
await page.getByRole('button', { name: 'Continue' }).click();
await page.waitForTimeout(4000);
await page.evaluate(() => { location.hash = '#/account'; });
await page.waitForTimeout(1500);
const text = await page.locator('main').innerText();
const uid = await page.evaluate(() => new Promise((resolve) => {
  const open = indexedDB.open('firebaseLocalStorageDb');
  open.onsuccess = () => {
    const all = open.result.transaction('firebaseLocalStorage').objectStore('firebaseLocalStorage').getAll();
    all.onsuccess = () => {
      const u = all.result.find((r) => String(r.fbase_key).startsWith('firebase:authUser'));
      resolve(u ? { uidLength: u.value.uid.length, isAnonymous: u.value.isAnonymous } : 'no user');
    };
  };
  open.onerror = () => resolve('no store');
}));
console.log('account screen:', text.replace(/\s+/g, ' ').slice(0, 160));
console.log('signed in user:', JSON.stringify(uid));
console.log('console errors:', errors.length ? errors : 'none');
await browser.close();
