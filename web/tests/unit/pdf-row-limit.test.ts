// @vitest-environment jsdom
// V55, "(continued)" (spec Pages, line 2427): no app splits a row taller than a page, because the text limits make one
// impossible. This proves it: the tallest possible item of each kind at the schema limits (work 120, material name 80,
// note 400, signer name 80, business name 80, site address 120), written in the widest letter, is shorter than one page
// body. SCALE above 1 raises the limits; at 20 it fails (the red check). Android: PdfRowLimitTest.
import { readFileSync } from 'node:fs';
import { it, expect, vi, beforeAll, afterAll } from 'vitest';
import type { PdfItem, PdfPlaced } from '../../src/app/files';

const SCALE = Number(process.env.PDF_LIMIT_SCALE ?? 1);

beforeAll(() => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1', hash: '' };
  vi.stubGlobal('fetch', async (url: string) => {
    const bytes = readFileSync(`${process.cwd()}/public${String(url)}`);
    return { arrayBuffer: async () => bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) };
  });
});
afterAll(() => vi.unstubAllGlobals());

/** n characters of the widest letter with a space after each, so wrapping makes the most lines. */
const widest = (n: number) => 'W '.repeat(n * SCALE).slice(0, n * SCALE);

it('V55: the tallest possible row, note and signer block each fit on one page', async () => {
  const { renderPdfRun } = await import('../../src/app/files');
  const strokes = [{ p: [0, 0, 0, 1000, 1000, 10] }];
  const cases: Record<string, PdfItem[]> = {
    'work row': [{ k: 'row', cells: [widest(120), '1,000.000 each', '999.75 h', '-$999,999.99'] }],
    'material row': [{ k: 'row', cells: [`${widest(80)} x 1,000.000 each, client supplies`, '', '', '$999,999.99'], indent: true }],
    note: [{ k: 'text', text: widest(400), size: 11 }],
    'business name': [{ k: 'text', text: widest(80), size: 18, bold: true }],
    'site address': [{ k: 'text', text: widest(120), size: 10 }],
    'signer block': [
      { k: 'text', text: 'I approve the work, supplies, price change and days shown here.', size: 11, keep: 'sign' },
      { k: 'text', text: 'Declared: the work has not started.', size: 10, keep: 'sign' },
      { k: 'signature', strokes, keep: 'sign' },
      { k: 'text', text: `Signed by ${widest(80)}`, size: 11, keep: 'sign' },
      { k: 'text', text: 'Signed 12:59 PM, 30 Sep 2026 (UTC -12:00)', size: 10, keep: 'sign' },
    ] as PdfItem[],
  };
  const tooTall: string[] = [];
  for (const currency of ['CAD', 'GBP'] as const) {
    for (const [name, items] of Object.entries(cases)) {
      const trace: PdfPlaced[] = [];
      await renderPdfRun(items, { label: 'Extra 1', orderKey: 'k', hash: 'a'.repeat(64) }, currency, 'limit', trace);
      const height = trace.reduce((s, t) => s + (t.bottom - t.top), 0);
      const body = trace[0]!.limit - 48;
      if (!(height < body)) tooTall.push(`${currency} ${name}: ${height} of ${body}`);
    }
  }
  expect(tooTall).toEqual([]);
});
