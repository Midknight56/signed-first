// A Vite plugin: a production build (the one made for judges) stops when a Firebase key is missing, so it can never
// ship a page that cannot start or falls back to a test path. Reads the same places Vite does: .env, .env.local,
// .env.production, .env.production.local in envDir, then the shell. An empty value counts as missing.
// tools/gates/prod_guard.mjs proves it (check 1). The kit does not depend on vite, so this file imports nothing from it.
import { existsSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';

function readEnvFile(file) {
  const out = {};
  if (!existsSync(file)) return out;
  for (const line of readFileSync(file, 'utf8').split(/\r?\n/)) {
    const m = /^\s*(?:export\s+)?([A-Za-z_][\w]*)\s*=\s*(.*)\s*$/.exec(line);
    if (!m) continue;
    let v = m[2].trim();
    if ((v.startsWith('"') && v.endsWith('"')) || (v.startsWith("'") && v.endsWith("'"))) v = v.slice(1, -1);
    out[m[1]] = v;
  }
  return out;
}

/** @param {{ keys: string[], envDir?: string, modes?: string[] }} opts */
export function requireKeys(opts) {
  const modes = opts.modes ?? ['production'];
  return {
    name: 'kit-require-keys',
    config(c, env) {
      if (env.command !== 'build' || !modes.includes(env.mode)) return;
      // The config's envDir (where Vite itself reads) wins, so a build given another envDir (prod_guard's empty one)
      // is checked against the same files Vite loads.
      const dir = c?.envDir ? resolve(c.root ?? process.cwd(), c.envDir) : resolve(opts.envDir ?? c?.root ?? process.cwd());
      const vars = {};
      for (const f of ['.env', '.env.local', `.env.${env.mode}`, `.env.${env.mode}.local`]) Object.assign(vars, readEnvFile(join(dir, f)));
      for (const k of opts.keys) if (process.env[k] !== undefined) vars[k] = process.env[k];
      const missing = opts.keys.filter((k) => !vars[k]);
      if (missing.length) throw new Error(`production build stopped: missing ${missing.join(', ')} (set them in ${join(dir, `.env.${env.mode}`)})`);
    },
  };
}
