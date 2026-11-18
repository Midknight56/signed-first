import { defineConfig } from 'vite';
import { swPlugin } from './kit/swBuild.mjs';
import preact from '@preact/preset-vite';
import pkg from './package.json' with { type: 'json' };
import strings from '../shared/strings/en.json' with { type: 'json' };
import { privacyPlugin } from './privacy-page.mjs';

export default defineConfig({
  // The offline shell (spec 2555, 2951): after each build, dist/sw.js saves every built file under a cache named for
  // the build, so later loads come from the device. A new version waits for a tap (it never interrupts a signing).
  plugins: [preact(), privacyPlugin({ policyPath: '../PRIVACY.md', appName: strings['app.name'] }), swPlugin({ name: 'signed-first' })],
  envDir: '..',
  define: { __APP_VERSION__: JSON.stringify(pkg.version) },
  server: { fs: { allow: ['..'] } },
  build: { target: 'es2022', sourcemap: false },
});
