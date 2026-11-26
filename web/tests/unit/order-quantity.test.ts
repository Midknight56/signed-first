// @vitest-environment jsdom
import { execFileSync } from 'node:child_process';
import { describe, expect, it } from 'vitest';
import { h, render } from 'preact';
import { act } from 'preact/test-utils';
import { createSchemaGuard } from '../../kit/schemaGuard';
import { createMemoryStore } from '../../kit/store';
import { Ai } from '../../src/app/ai';
import { Db, type Business, type Job, type Order } from '../../src/app/db';
import { makeWorld } from '../../src/app/world';
import { buildPdfModel, pdfSource } from '../../src/app/files';
import { ledgerCsvOf, ledgerPdfModel } from '../../src/app/ledger';
import { verifyRecord } from '../../src/app/record';
import { priceOrder } from '../../src/domain/pricing';
import type { Line, Totals } from '../../src/domain/types';
import { schemaGuard } from '../../src/domain/schemas';
import { NOT_READY_SENTENCE, signBlocker } from '../../src/domain/signing';
import { app } from '../../src/ui/core';
import { LineEdit, PriceCard } from '../../src/ui/screens/draft';
import { JobView } from '../../src/ui/screens/jobs';
import { Sign } from '../../src/ui/screens/sign';

const old = (path: string) => JSON.parse(execFileSync('git', ['show', `df428da:${path}`], { encoding: 'utf8' }));
const id = 'order.schema.json';
const oldGuard = createSchemaGuard({ [id]: old(`shared/schemas/${id}`) });
const writes = old('shared/fixtures/sync-payloads/web.json').writes;
const records: Order[] = writes.filter((w: { kind: string; op: string }) => w.kind === 'order' && w.op === 'set')
  .map(({ data }: { data: Order }) => ({ ...data, ...(data.signature ? { signedAtServer: data.signature.signedAtDevice } : {}) }));
const draft = records.find((o) => o.status === 'draft' && o.lines.length > 0)!;
const signed = records.find((o) => o.status === 'signed' && o.orderKey === draft.orderKey)!;
const voidFields = old('shared/fixtures/sync-payloads/android.json').writes.find((w: { data?: { status?: string } }) => w.data?.status === 'void').data;
const voided: Order = { ...signed, status: 'void', voidReason: voidFields.voidReason, voidedAtDevice: voidFields.voidedAtDevice };
const waiting: Order = { ...draft, draftSource: 'WAITING' };
const business: Business = writes.find((w: { kind: string }) => w.kind === 'business').data;
const job: Job = writes.find((w: { kind: string }) => w.kind === 'job').data;
const strokes = signed.signature!.strokes;
const clock = { now: () => new Date(signed.signature!.signedAtDevice), offsetMinutes: () => -300 };
const shape = ({ jobKey: _jobKey, ...value }: Order) => value;

async function orderStore(order: Order) {
  const kv = createMemoryStore();
  await kv.set('business', business);
  await kv.set('jobs', { [job.jobKey]: job });
  await kv.set('orders', { [order.orderKey]: order });
  return kv;
}

async function load(order: Order) {
  const db = new Db(await orderStore(order), clock);
  await db.load();
  return db;
}

describe('stored orders before blank quantities', () => {
  it.each([...records, waiting, voided].map((o) => [o.status, o.draftSource, o] as const))(
    'loads and keeps pricing and signed content for %s %s',
    async (_status, _source, o) => {
      expect(oldGuard.check(id, shape(o)).errors).toEqual([]);
      expect(schemaGuard().check(id, shape(o)).errors).toEqual([]);
      const db = await load(o);
      const loaded = db.order(o.orderKey)!;
      expect(loaded.lines).toEqual(o.lines);
      expect(loaded.totals).toEqual(o.totals);
      expect(priceOrder(loaded.lines, loaded.rates, new Set()).totals).toEqual(o.totals);
      if (o.signature) {
        expect(loaded.signedCoreJson).toBe(o.signedCoreJson);
        expect(loaded.signature).toEqual(o.signature);
        expect(await verifyRecord(db.savedRecord(loaded)!)).toBe(true);
      }
    },
  );

  it('still signs the old draft with the same signed facts', async () => {
    const db = await load(draft);
    await db.setDays(draft.orderKey, signed.daysAdded);
    await db.approveDetails(draft.orderKey);
    const ready = db.order(draft.orderKey)!;
    expect(signBlocker({ ...ready, complete: ready.totals.complete, recalcEqual: true, hasNote: !!ready.note?.text })).toBeNull();
    const result = await db.sign(draft.orderKey, db.snapshot(draft.orderKey)!, { signerName: signed.signature!.signerName, strokes, aspectMilli: 3000, online: true });
    expect(schemaGuard().check(id, shape(result)).errors).toEqual([]);
    expect(await verifyRecord(db.savedRecord(result)!)).toBe(true);
    expect(JSON.parse(result.signedCoreJson!)).toEqual({
      ...JSON.parse(signed.signedCoreJson!), revisionKey: JSON.parse(result.signedCoreJson!).revisionKey,
    });
  });

  it('keeps the price and needs of the old fixture with missing hours', async () => {
    const ask = old('shared/fixtures/asks.json').asks.find((a: { id: string }) => a.id === 'E5') as { lines: Line[]; totals: Totals; lineNeeds: string[][] };
    const { currency, taxLabel, taxBp, markupBp, tradeRates } = business;
    const record: Order = { ...draft, lines: ask.lines, totals: ask.totals, rates: { currency, taxLabel, taxBp, markupBp, tradeRates } };
    expect(oldGuard.check(id, shape(record)).errors).toEqual([]);
    expect(schemaGuard().check(id, shape(record)).errors).toEqual([]);
    const db = await load(record);
    const loaded = db.order(record.orderKey)!;
    const priced = priceOrder(loaded.lines, loaded.rates, new Set());
    expect(priced.totals).toEqual(ask.totals);
    expect(priced.lines.map((l) => l.needs)).toEqual(ask.lineNeeds);
  });

  it('extends the old schema only for draft lines with a blank quantity and its flag', () => {
    const legacy = ['hours', 'trade', 'confirm', 'credit', ...Array.from({ length: 8 }, (_, i) => `price:${i}`)];
    for (const o of [draft, waiting, signed, voided, records.find((r) => r.status === 'declined')!]) {
      for (const qtyMilli of [0, 1, 1000, 9999000, 9999001, -1, 0.1]) {
        for (const needs of [[], legacy, ...legacy.map((n) => [n]), ['qty'], ['hours', 'qty'], ['qty', 'qty'], ['qty', 'invalid']]) {
          const candidate = { ...shape(o), lines: [{ ...o.lines[0], qtyMilli, needs }] };
          const baseline = { ...candidate, lines: [{ ...candidate.lines[0], qtyMilli: 1, needs: needs.filter((n) => n !== 'qty') }] };
          const extra = o.status === 'draft' && qtyMilli === 0 && needs.filter((n) => n === 'qty').length === 1 &&
            needs.length <= 12 && oldGuard.check(id, baseline).ok;
          expect(schemaGuard().check(id, candidate).ok, `${o.status} ${qtyMilli} ${needs}`).toBe(oldGuard.check(id, candidate).ok || extra);
        }
      }
    }
  });

  it('keeps blank lines out of signed content', () => {
    const core = JSON.parse(signed.signedCoreJson!);
    expect(schemaGuard().check('signed-core.schema.json', core).ok).toBe(true);
    const lines = [{ ...core.lines[0], qtyMilli: 0, needs: ['qty'] }];
    expect(schemaGuard().check('signed-core.schema.json', { ...core, lines }).ok).toBe(false);
  });
});

const blank: Order = {
  ...draft,
  lines: [{ ...draft.lines[0]!, qtyMilli: 0, needs: ['qty'] }],
  totals: { ...draft.totals, complete: false },
};
const ui = { askAdult: async () => true, preview: async () => ({ decision: 'cancel' as const }) };

async function orderWorld(order: Order) {
  history.replaceState(null, '', '/?fake=1&net=0');
  const w = await makeWorld({ store: await orderStore(order) });
  w.queue.stop();
  return w;
}

describe('blank quantity received as an order record', () => {
  it('keeps the client note, order PDF, ledger PDF and CSV free of partial prices', async () => {
    expect(schemaGuard().check(id, shape(blank)).errors).toEqual([]);
    app.w = await orderWorld(blank);
    const db = app.w.db;
    const order = db.order(blank.orderKey)!;
    expect(order.note!.text).toContain(NOT_READY_SENTENCE);
    expect(order.note!.text).not.toContain('$');
    const layout = buildPdfModel(pdfSource(blank));
    expect(layout.find((row) => row.k === 'row' && row.cells[0] === order.lines[0]!.work)).toMatchObject({ cells: [order.lines[0]!.work, '', expect.any(String), ''] });
    expect(JSON.stringify(layout)).toContain(NOT_READY_SENTENCE);
    expect(JSON.stringify(layout)).not.toContain('$');
    const csv = ledgerCsvOf([order]).split('\r\n')[1]!;
    expect(csv).toContain(NOT_READY_SENTENCE);
    expect(csv).not.toMatch(/,\d+\.\d\d,/);
    expect(JSON.stringify(ledgerPdfModel(business.businessName, job, [order]))).toContain(NOT_READY_SENTENCE);
  });

  it('tells the second reader the price is pending without sending numeric fields', async () => {
    const world = await orderWorld(blank);
    const reader = new Ai(world, ui);
    const prompt = reader.readerPrompt(blank);
    expect(prompt).toContain(NOT_READY_SENTENCE);
    expect(prompt).not.toContain('qtyMilli');
    expect(prompt).not.toContain('12696');
  });

  it('blocks signing from a direct link and keeps the flag through edits and rate changes', async () => {
    const db = await load(blank);
    expect(db.snapshot(blank.orderKey)).toBeNull();
    const revised = await db.setDays(blank.orderKey, 2);
    expect(revised.lines[0]!.needs).toContain('qty');
    await db.saveRates({ ...business, tradeRates: { ...business.tradeRates, electrical: 12000 } });
    const repriced = await db.applyNewRates(blank.orderKey);
    expect(repriced.totals.complete).toBe(false);
    expect(repriced.lines[0]!.needs).toContain('qty');
    const filled = await db.updateLine(blank.orderKey, { ...repriced.lines[0]!, qtyMilli: 1000 });
    expect(filled.lines[0]!.needs).not.toContain('qty');
    expect(filled.totals.complete).toBe(true);
    expect(filled.totals.totalCents).toBe(15456);
    expect(filled.note!.text).not.toContain(NOT_READY_SENTENCE);
  });

  it('shows the pending price on the job, price card and sign screens with a stale total', async () => {
    app.w = await orderWorld({ ...blank, totals: { ...blank.totals, complete: true } });
    app.ai = new Ai(app.w, ui);
    const node = document.createElement('main');
    try {
      await act(() => render(h(JobView, { jobKey: job.jobKey }), node));
      expect(node.querySelector('.listrow')?.textContent).toContain('Total not ready');
      await act(() => render(h(PriceCard, { orderKey: blank.orderKey }), node));
      expect(node.querySelector('[data-testid="total"]')?.textContent).toBe('Total not ready');
      expect(node.textContent).toContain(NOT_READY_SENTENCE);
      expect(node.querySelector('.pricerows')).toBeNull();
      expect(node.querySelector('.lineitem')?.textContent).not.toContain('$');
      await act(() => render(h(LineEdit, { orderKey: blank.orderKey, lineId: blank.lines[0]!.id }), node));
      const quantity = [...node.querySelectorAll('label')].find((label) => label.textContent === 'How many')?.querySelector('input');
      expect(quantity?.value).toBe('');
      await act(() => render(h(Sign, { orderKey: blank.orderKey }), node));
      expect(node.textContent).toContain(NOT_READY_SENTENCE);
      expect(node.querySelector('canvas')).toBeNull();
    } finally {
      await act(() => render(null, node));
    }
  });
});
