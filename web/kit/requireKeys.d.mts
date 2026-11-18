export interface RequireKeysOptions {
  /** The VITE_ names a production build must have, each with a value. */
  keys: string[];
  /** Where the .env files are (Vite's envDir). Defaults to the config's envDir, then its root. */
  envDir?: string;
  /** The build modes it checks. Default ['production']. */
  modes?: string[];
}
/** A Vite plugin, typed here without importing vite (the kit does not depend on it). */
export function requireKeys(opts: RequireKeysOptions): {
  name: string;
  config(c: { envDir?: string; root?: string }, env: { command: 'build' | 'serve'; mode: string }): void;
};
