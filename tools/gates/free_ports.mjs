// free_ports: every test web server an app starts must take a free port of its own, so two apps' gates or browser
// tests can run on this PC at once. A fixed port (4191, 4192) let one app's gate meet another app's server.
//   - layout.routes.json: serve.command and serve.url use "{port}" (the gate fills in a free port)
//   - web/package.json: the preview:e2e script names no port (the gate passes `-- --port {port}`)
//   - web/playwright.config.ts and web/playwright.cloud.config.ts: the vite server's port comes from
//     `process.env.E2E_PORT ||= <a free port>`, so Playwright's worker processes (which load the config again) use the
//     same one; no `--port <number>`
// The human `preview` script may keep its port. The Firebase emulator ports are fixed by firebase.json and not checked.
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

const fixedFlag = /--port[ =]\d/;

export function fixedPorts(root) {
  const faults = [];
  const routesFile = join(root, 'layout.routes.json');
  if (existsSync(routesFile)) {
    const serve = JSON.parse(readFileSync(routesFile, 'utf8')).serve;
    if (serve?.url && !serve.url.includes('{port}')) faults.push(`layout.routes.json: serve.url ${serve.url} is a fixed port; use "{port}" in serve.command and serve.url`);
    else if (serve?.command && !serve.command.includes('{port}')) faults.push(`layout.routes.json: serve.command has no "{port}": ${serve.command}`);
  }
  const pkgFile = join(root, 'web', 'package.json');
  if (existsSync(pkgFile)) {
    const script = JSON.parse(readFileSync(pkgFile, 'utf8')).scripts?.['preview:e2e'];
    if (script && fixedFlag.test(script)) faults.push(`web/package.json: preview:e2e names a fixed port; drop it (the gate passes -- --port {port}): ${script}`);
  }
  for (const name of ['playwright.config.ts', 'playwright.cloud.config.ts']) {
    const file = join(root, 'web', name);
    if (!existsSync(file)) continue;
    const text = readFileSync(file, 'utf8');
    if (!/\bvite\b/.test(text)) continue;
    if (fixedFlag.test(text) || !/process\.env\.E2E_PORT \|\|=/.test(text)) {
      faults.push(`web/${name}: the vite server needs a free port: process.env.E2E_PORT ||= <free port>, then --port \${port}`);
    }
  }
  return faults;
}
