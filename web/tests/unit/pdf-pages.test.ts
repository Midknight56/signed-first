// @vitest-environment jsdom
// V55 (spec 9.8 line 3313, Pages line 2427): 12 lines, 8 materials each, every text at its longest. A multi page PDF,
// no row running past a page foot, the table header repeated, the totals and the signer block each on one page.
// Android: PdfPagesTest, same order.
import { PDFPage } from 'pdf-lib';
import { readFileSync } from 'node:fs';
import { it, expect, vi, beforeAll, afterAll } from 'vitest';
import hash from '../../../shared/fixtures/hash.cases.json';
import type { PdfItem, PdfPlaced, PdfSource } from '../../src/app/files';

beforeAll(() => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1', hash: '' };
  vi.stubGlobal('fetch', async (url: string) => {
    const bytes = readFileSync(`${process.cwd()}/public${String(url)}`);
    return { arrayBuffer: async () => bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) };
  });
});
afterAll(() => vi.unstubAllGlobals());

const longest = (n: number, seed: string) => `${seed} `.repeat(n).slice(0, n).trimEnd().padEnd(n, 'x');

it('V55: a 12 line order with 8 materials a line breaks onto pages and no row runs past a page', async () => {
  const { buildPdfModel, renderPdfRun } = await import('../../src/app/files');
  const e1 = hash.e1 as unknown as { core: Record<string, any>; strokes: any; recordHash: string };
  const c = e1.core;
  const lines = Array.from({ length: 12 }, (_, i) => ({
    ...c.lines[0],
    id: `l${i}`,
    work: longest(120, `Remove and replace the damaged section of wall ${i}`),
    materials: Array.from({ length: 8 }, (_, j) => ({
      name: longest(80, `Moisture resistant drywall sheet ${i} ${j}`), qtyMilli: 2000, unit: 'each',
      clientSupplies: j % 2 === 0, ...(j % 2 === 0 ? { priceFrom: 'client' } : { unitPriceCents: 1500, priceFrom: 'typed' }),
    })),
  }));
  const src: PdfSource = {
    label: c.displayLabel, orderKey: c.orderKey, businessName: longest(80, c.businessName), jobName: longest(60, c.jobName), clientName: longest(80, c.clientName),
    siteAddress: longest(120, c.siteAddress), currency: c.currency, askedOn: c.askedOn, lines, rates: c.rates, totals: c.totals, daysAdded: c.daysAdded,
    noteText: longest(400, c.noteText), kind: 'signed',
    signer: { name: longest(80, c.signerName), iso: c.signedAtDevice, offset: c.signedZoneOffsetMinutes, strokes: e1.strokes, hash: e1.recordHash },
  };
  const items: PdfItem[] = buildPdfModel(src);
  expect(items.filter((i) => i.k === 'row' && !i.header).length).toBe(12 * 10); // work, 8 materials, "Other materials supplied by contractor"

  const trace: PdfPlaced[] = [];
  const drawText = vi.spyOn(PDFPage.prototype, 'drawText');
  try {
    await renderPdfRun(items, { label: c.displayLabel, orderKey: c.orderKey, hash: e1.recordHash }, c.currency, 'V55', trace);
    const footers = drawText.mock.calls.map(([words]) => words).filter(words => words.includes('Record code') && words.includes('Page'));
    expect(footers.length).toBeGreaterThan(0);
    expect(footers.every(words => !words.includes(c.orderKey))).toBe(true);
  } finally {
    drawText.mockRestore();
  }
  const pages = Math.max(...trace.map((t) => t.page));
  expect(pages).toBeGreaterThanOrEqual(2);

  // No item runs past the page's foot.
  expect(trace.filter((t) => t.bottom > t.limit + 0.01).map((t) => `page ${t.page}: ${t.item.k} ends at ${t.bottom}`)).toEqual([]);
  // Every item is placed once (repeated headers aside).
  expect(trace.filter((t) => !t.repeat).length).toBe(items.length);
  // Each later page that holds table rows starts with the repeated header.
  for (let p = 2; p <= pages; p++) {
    const on = trace.filter((t) => t.page === p);
    if (on.some((t) => t.item.k === 'row' && !t.item.header)) expect(on[0]!.repeat && on[0]!.item.k === 'row' && on[0]!.item.header).toBe(true);
  }
  const pagesOf = (keep: string) => new Set(trace.filter((t) => (t.item as { keep?: string }).keep === keep).map((t) => t.page));
  expect(pagesOf('totals').size).toBe(1);
  expect(pagesOf('sign').size).toBe(1);
});
