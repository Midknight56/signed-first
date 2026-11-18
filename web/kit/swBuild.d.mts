export interface SwOptions {
  /** The cache prefix, one per app (for example "highwater"). */
  name: string;
  /** True (the default): a new version waits for the page's apply() (the person's tap). False: it turns on at once. */
  waitForTap?: boolean;
}
export function swSource(files: string[], version: string, opts: SwOptions): string;
/** A Vite plugin, typed here without importing vite (the kit does not depend on it). */
export function swPlugin(opts: SwOptions): {
  name: string;
  apply: 'build';
  configResolved(c: { root: string; build: { outDir: string } }): void;
  closeBundle(): void;
};
