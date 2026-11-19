// @vitest-environment jsdom
// V57 (spec 9.8, line 3315; Fonts, line 2432): é, £, €, m² are kept; control characters are refused; a character the
// embedded Barlow cannot draw is named before signing, never swapped silently. Sign stays off while any is listed
// (sign.tsx: glyphs.length === 0).
import { readFileSync } from 'node:fs';
import { it, expect, vi, beforeAll, afterAll } from 'vitest';

beforeAll(() => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1', hash: '' };
  // The app loads its fonts from /fonts/ (web/public/fonts); here they come from the same files on disk.
  vi.stubGlobal('fetch', async (url: string) => {
    const bytes = readFileSync(`${process.cwd()}/public${String(url)}`);
    return { arrayBuffer: async () => bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) };
  });
});
afterAll(() => vi.unstubAllGlobals());

it('V57: accented names, £, € and m² print; a control character and a character the font lacks are named', async () => {
  const { missingGlyphs } = await import('../../src/app/files');
  expect(await missingGlyphs(['Renée Côté', 'Patch 12 m² of drywall', '£40 and €35'])).toEqual([]);
  expect(await missingGlyphs(['Bell\u0007 wire'])).toEqual(['\u0007']);
  expect(await missingGlyphs(['Null\u0000 here'])).toEqual(['\u0000']);
  expect(await missingGlyphs(['Snow ☃ guard'])).toEqual(['☃']);
});
