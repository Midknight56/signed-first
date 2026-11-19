import { defineConfig } from 'vite';
import { swPlugin } from './kit/swBuild.mjs';
import { requireKeys } from './kit/requireKeys.mjs';
import preact from '@preact/preset-vite';
import pkg from './package.json' with { type: 'json' };
import strings from '../shared/strings/en.json' with { type: 'json' };
import { privacyPlugin } from './privacy-page.mjs';

/**
 * A production build (the one deployed for judges) must carry the Firebase keys. With one missing it stops here, so
 * it can never ship a page that cannot start. The test model is reachable only in dev and in a build made with
 * --mode test (src/app/world.ts); tools/gates/prod_guard.mjs proves both (release_gate runs it).
 */
const REQUIRED_KEYS = ['VITE_FIREBASE_API_KEY', 'VITE_FIREBASE_APP_ID', 'VITE_FIREBASE_AUTH_DOMAIN', 'VITE_FIREBASE_PROJECT_ID', 'VITE_RECAPTCHA_ENTERPRISE_SITE_KEY'];

export default defineConfig({
  // The offline shell (spec 2555, 2951): after each build, dist/sw.js saves every built file under a cache named for
  // the build, so later loads come from the device. A new version waits for a tap (it never interrupts a signing).
  plugins: [requireKeys({ keys: REQUIRED_KEYS, envDir: '..' }), preact(), privacyPlugin({ policyPath: '../PRIVACY.md', appName: strings['app.name'] }), swPlugin({ name: 'signed-first' })],
  envDir: '..',
  define: { __APP_VERSION__: JSON.stringify(pkg.version) },
  server: { fs: { allow: ['..'] } },
  build: { target: 'es2022', sourcemap: false },
});
