import { spawnSync } from 'node:child_process';
import { existsSync, readdirSync } from 'node:fs';
import { join, resolve } from 'node:path';

const gateNames = [
  'secrets', 'kit_copy', 'internal_names', 'public_text', 'model', 'billing', 'wiring',
  'mojibake', 'personal_codes', 'android_regex', 'layout', 'a11y', 'tap_keyboard', 'device_prompt',
];

function reachCommand() {
  const args = ['--prefix', 'web', 'run', 'reach320'];
  if (process.env.npm_execpath) return [process.execPath, process.env.npm_execpath, ...args];
  return process.platform === 'win32' ? ['cmd.exe', '/d', '/c', 'npm', ...args] : ['npm', ...args];
}

export function* runAppGates(root, kit = resolve(import.meta.dirname, '..', '..')) {
  const gates = join(kit, 'tools', 'gates');
  const local = join(root, 'tools', 'gates');
  const options = { cwd: root, env: { ...process.env, HYBRID_KIT: kit }, encoding: 'utf8', windowsHide: true };
  function run(name, [command, ...args]) {
    const result = spawnSync(command, args, options);
    const output = [result.stdout, result.stderr, result.error?.message].filter(Boolean).join('\n').trim();
    return { name, pass: result.status === 0, output };
  }

  for (const gate of gateNames) {
    const name = `${gate}_gate`;
    yield run(name, [process.execPath, join(gates, `${name}.mjs`), '--root', '.']);
  }
  yield run('reach_320', reachCommand());

  if (!existsSync(local)) return;
  // Copies installed by the kit do not replace or repeat its checks.
  const files = readdirSync(local, { withFileTypes: true })
    .filter((entry) => entry.isFile() && entry.name.endsWith('_gate.mjs'))
    .map((entry) => entry.name).sort();
  for (const file of files) {
    if (existsSync(join(gates, file))) continue;
    yield run(file.slice(0, -4), [process.execPath, join(local, file)]);
  }
}
