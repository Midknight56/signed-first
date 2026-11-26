// @vitest-environment jsdom
// Spec 9.2 X1: buildPdfModel for signed E1 (hash.cases.json e1, the signed core both apps hash) gives the text items
// of shared/fixtures/pdf/e1.texts.json, in order. Android runs the same fixture (PdfVectorTest).
import { it, expect } from 'vitest';
import hash from '../../../shared/fixtures/hash.cases.json';
import want from '../../../shared/fixtures/pdf/e1.texts.json';
import type { PdfItem, PdfSource } from '../../src/app/files';

function texts(items: PdfItem[]): string[] {
  const out: string[] = [];
  for (const i of items) {
    if (i.k === 'text' || i.k === 'banner') out.push(i.text);
    else if (i.k === 'row') out.push(...i.cells);
  }
  return out.filter((t) => t !== '');
}

it('X1: the PDF of signed E1 holds the shared text items in order', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1', hash: '' };
  const { buildPdfModel } = await import('../../src/app/files');
  const e1 = hash.e1 as unknown as { core: Record<string, any>; strokes: PdfSource['signer'] extends infer S ? S extends { strokes: infer T } ? T : never : never; recordHash: string };
  const c = e1.core;
  const src: PdfSource = {
    label: c.displayLabel, orderKey: c.orderKey, businessName: c.businessName, jobName: c.jobName, clientName: c.clientName, siteAddress: c.siteAddress,
    currency: c.currency, askedOn: c.askedOn, lines: c.lines, rates: c.rates, totals: c.totals, daysAdded: c.daysAdded, noteText: c.noteText,
    kind: 'signed',
    signer: { name: c.signerName, iso: c.signedAtDevice, offset: c.signedZoneOffsetMinutes, strokes: e1.strokes, hash: e1.recordHash },
  };
  expect(texts(buildPdfModel(src))).toEqual(want.texts);

  const lines = src.lines.map((line) => ({
    ...line, materials: line.materials.map((m) => m.clientSupplies ? { ...m, qtyMilli: 0 } : m),
  }));
  expect(texts(buildPdfModel({ ...src, lines }))).toEqual(
    want.texts.map((text) => text === 'Pot light fixture x 2, client supplies' ? 'Pot light fixture, client supplies' : text),
  );
});
