import { defineConfig } from 'vite';
import preact from '@preact/preset-vite';
import pkg from './package.json' with { type: 'json' };

export default defineConfig({
  plugins: [preact()],
  envDir: '..',
  define: { __APP_VERSION__: JSON.stringify(pkg.version) },
  server: { fs: { allow: ['..'] } },
  build: { target: 'es2022', sourcemap: false },
});
