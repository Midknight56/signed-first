/// <reference types="node" />
// The app's web icons come from the board icon (the kit's tools/app_icon.mjs): one clean SVG at design/app-icon.svg,
// the favicon is that SVG, and the manifest names the 192, 512 and maskable pictures on the icon's background colour.
import { readFileSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, it } from 'vitest';

const root = fileURLToPath(new URL('../../../', import.meta.url));
const read = (p: string) => readFileSync(join(root, p), 'utf8');

it('the favicon is the clean board icon, with no credential block', () => {
  const svg = read('design/app-icon.svg');
  expect(read('web/public/icon.svg')).toBe(svg);
  expect(svg).not.toMatch(/<metadata|xmlns:(?!xlink)\w+=/);
  expect(svg).toMatch(/<rect width="1024" height="1024" fill="#FBF7EE">/);
});

it('the web manifest lists the icon pictures on the board colour, and the page links it', () => {
  const manifest = JSON.parse(read('web/public/manifest.webmanifest'));
  expect(manifest.background_color).toBe('#FBF7EE');
  for (const icon of manifest.icons) expect(existsSync(join(root, 'web', 'public', icon.src))).toBe(true);
  expect(manifest.icons.map((i: { purpose?: string }) => i.purpose ?? 'any')).toEqual(['any', 'any', 'maskable']);
  expect(read('web/index.html')).toContain('<link rel="manifest" href="/manifest.webmanifest" />');
});
