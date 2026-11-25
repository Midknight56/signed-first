import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { findKit, noKitMessage } from './find-kit.mjs';

const root = resolve(import.meta.dirname, '..');
const kit = findKit(root);
if (!kit) {
  console.error(noKitMessage);
  process.exit(1);
}

const runner = pathToFileURL(join(kit, 'tools', 'gates', 'run-app-gates.mjs'));
const { runAppGates } = await import(runner.href);
for (const { name, pass, output } of runAppGates(root, kit)) {
  const status = `${name}: ${pass ? 'PASS' : 'FAIL'}`;
  const lines = output.split(/\r?\n/);
  // A gate that does not apply says SKIP with its reason; that line is printed in place of a bare PASS.
  const receipt = lines.find((line) => line === status || line.startsWith(`${status} (`) || (pass && line.startsWith(`${name}: SKIP (`)));
  console.log(receipt ?? status);
  if (!pass) {
    for (const line of lines) if (line && line !== receipt) console.log(line);
    process.exitCode = 1;
  }
}
