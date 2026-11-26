import { defineConfig } from 'vitest/config';

export default defineConfig({
  server: { fs: { allow: ['.', '../shared'] } },
  test: {
    environment: 'node',
    include: ['tests/**/*.test.ts', 'tests/**/*.test.tsx'],
    // The rules tests need the Firestore emulator: `npm run test:rules` (vitest.rules.config.ts).
    exclude: ['tests/rules/**', 'node_modules/**'],
  },
});
