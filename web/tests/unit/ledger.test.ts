import { describe, it, expect } from 'vitest';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { ledgerCsvOf, ledgerPdfModel } from '../../src/app/ledger';
import type { PdfItem } from '../../src/app/files';
import type { Job, Order } from '../../src/app/db';

// The ledger export (spec 6.9) as both apps make it. LEDGER_WRITE=1 writes web's output as the expected values.
const path = resolve(__dirname, '../../../shared/fixtures/ledger.cases.json');
const file = JSON.parse(readFileSync(path, 'utf8')) as {
  cases: Array<{ name: string; businessName: string; job: Job; orders: Order[]; expectedCsv?: string; expectedPdfText?: string[] }>;
};
const texts = (items: PdfItem[]) => items.flatMap((it) => (it.k === 'text' || it.k === 'banner' ? [it.text] : it.k === 'row' ? it.cells : []));

describe('ledger export (shared/fixtures/ledger.cases.json)', () => {
  if (process.env.LEDGER_WRITE) {
    it('writes the expected values', () => {
      for (const c of file.cases) {
        c.expectedCsv = ledgerCsvOf(c.orders);
        c.expectedPdfText = texts(ledgerPdfModel(c.businessName, c.job, c.orders));
      }
      writeFileSync(path, JSON.stringify(file, null, 2) + '\n');
    });
    return;
  }
  for (const c of file.cases) {
    it(`${c.name}: the CSV bytes and the PDF text`, () => {
      expect(ledgerCsvOf(c.orders)).toBe(c.expectedCsv);
      expect(texts(ledgerPdfModel(c.businessName, c.job, c.orders))).toEqual(c.expectedPdfText);
    });
  }
});
