import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';

const here = dirname(fileURLToPath(import.meta.url));
export const sharedDir = join(here, '..', '..', '..', 'shared');

export function loadShared<T = any>(rel: string): T {
  return JSON.parse(readFileSync(join(sharedDir, rel), 'utf8')) as T;
}

export function readShared(rel: string): string {
  return readFileSync(join(sharedDir, rel), 'utf8');
}
