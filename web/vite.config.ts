import { defineConfig } from 'vite';
import preact from '@preact/preset-vite';
import pkg from './package.json' with { type: 'json' };
import strings from '../shared/strings/en.json' with { type: 'json' };
import { privacyPlugin } from './privacy-page.mjs';

export default defineConfig({
  plugins: [preact(), privacyPlugin({ policyPath: '../PRIVACY.md', appName: strings['app.name'] })],
  envDir: '..',
  define: { __APP_VERSION__: JSON.stringify(pkg.version) },
  server: { fs: { allow: ['..'] } },
  build: { target: 'es2022', sourcemap: false },
});
