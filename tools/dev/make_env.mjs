// Writes .env.local at the repo root from the private Firebase web config (never committed; .env.* is ignored).
// Usage: node tools/dev/make_env.mjs <path to web-config.json> [debug token file] [reCAPTCHA site key]
// The debug token row is found by the web app id. No value is printed.
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const [cfgPath, tokenFile, siteKey = ''] = process.argv.slice(2);
if (!cfgPath) {
  console.error('usage: node tools/dev/make_env.mjs <web-config.json> [debug token file] [site key]');
  process.exit(2);
}
const c = JSON.parse(readFileSync(cfgPath, 'utf8'));
let token = '';
if (tokenFile) {
  const row = readFileSync(tokenFile, 'utf8').split(/\r?\n/).find((l) => l.includes(c.appId));
  token = row ? row.split('|').pop().trim() : '';
}
const lines = [
  `VITE_FIREBASE_API_KEY=${c.apiKey}`,
  `VITE_FIREBASE_AUTH_DOMAIN=${c.authDomain}`,
  `VITE_FIREBASE_PROJECT_ID=${c.projectId}`,
  `VITE_FIREBASE_STORAGE_BUCKET=${c.storageBucket}`,
  `VITE_FIREBASE_MESSAGING_SENDER_ID=${c.messagingSenderId}`,
  `VITE_FIREBASE_APP_ID=${c.appId}`,
  `VITE_RECAPTCHA_ENTERPRISE_SITE_KEY=${siteKey}`,
  `VITE_APP_CHECK_DEBUG_TOKEN=${token}`,
];
const out = fileURLToPath(new URL('../../.env.local', import.meta.url));
writeFileSync(out, lines.join('\n') + '\n');
console.log(`wrote .env.local: ${lines.length} keys, debug token ${token ? 'found' : 'not found'}, site key ${siteKey ? 'set' : 'empty'}`);
