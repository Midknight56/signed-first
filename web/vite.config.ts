import { defineConfig, loadEnv, type Plugin } from 'vite';
import { swPlugin } from './kit/swBuild.mjs';
import preact from '@preact/preset-vite';
import pkg from './package.json' with { type: 'json' };
import strings from '../shared/strings/en.json' with { type: 'json' };
import { privacyPlugin } from './privacy-page.mjs';

/**
 * A production build (the one deployed for judges) must carry the Firebase keys. With one missing it stops here, so
 * it can never ship a page that cannot start. The test model is reachable only in dev and in a build made with
 * --mode test (src/app/world.ts); tools/dev/prod_guard.mjs proves both.
 */
const REQUIRED_KEYS = ['VITE_FIREBASE_API_KEY', 'VITE_FIREBASE_APP_ID', 'VITE_FIREBASE_AUTH_DOMAIN', 'VITE_FIREBASE_PROJECT_ID', 'VITE_RECAPTCHA_ENTERPRISE_SITE_KEY'];
function requireKeys(): Plugin {
  return {
    name: 'require-firebase-keys',
    config(_c, env) {
      if (env.command !== 'build' || env.mode !== 'production') return;
      const vars = loadEnv(env.mode, '..', 'VITE_');
      const missing = REQUIRED_KEYS.filter((k) => !vars[k]);
      if (missing.length) throw new Error(`production build stopped: missing ${missing.join(', ')} (set them in ../.env.production)`);
    },
  };
}

export default defineConfig({
  // The offline shell (spec 2555, 2951): after each build, dist/sw.js saves every built file under a cache named for
  // the build, so later loads come from the device. A new version waits for a tap (it never interrupts a signing).
  plugins: [requireKeys(), preact(), privacyPlugin({ policyPath: '../PRIVACY.md', appName: strings['app.name'] }), swPlugin({ name: 'signed-first' })],
  envDir: '..',
  define: { __APP_VERSION__: JSON.stringify(pkg.version) },
  server: { fs: { allow: ['..'] } },
  build: { target: 'es2022', sourcemap: false },
});
