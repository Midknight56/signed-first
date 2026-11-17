import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import { priceLine, priceOrder, ratesFromBusiness } from '../../src/domain/pricing';
import type { Rates } from '../../src/domain/types';

type Cases = Record<string, Record<string, any>[]>;
const P = loadShared<Cases>('fixtures/pricing.cases.json');
const W1 = loadShared<{ orders: Record<string, any>[]; [k: string]: any }>('fixtures/workspace.w1.json');
const A = loadShared<{ asks: Record<string, any>[] }>('fixtures/asks.json');

const baseRates = (r: any): Rates => ({ currency: 'CAD', taxLabel: 'Tax', taxBp: r.taxBp, markupBp: r.markupBp, tradeRates: r.tradeRates });
const fullLine = (l: any) => ({ id: 'l1', work: 'w', source: '', unit: 'each', needs: [], ...l });

describe('line pricing (spec 6.2)', () => {
  it.each(P.lines!)('$name', (c: any) => {
    const out = priceLine(fullLine(c.line), baseRates(c.rates), new Set());
    expect(out.calc).toEqual(c.calc);
    expect(out.needs).toEqual(c.needs);
  });
  it('flags an unconfirmed price book item (P19)', () => {
    const line = fullLine({ trade: 'carpentry', qtyMilli: 1000, minutes: 40, credit: false, bundledUnitCents: 600, materials: [], taskItemId: 't-shelf' });
    const out = priceLine(line, baseRates({ taxBp: 0, markupBp: 0, tradeRates: { carpentry: 7200 } }), new Set(['t-shelf']));
    expect(out.needs).toEqual(['confirm']);
  });
});

describe('order totals (spec 6.2)', () => {
  it.each(P.orders!)('$name', (c: any) => {
    const lines = c.lineCents.map((cents: number, i: number) => fullLine({
      id: 'l' + i, trade: 'carpentry', qtyMilli: 1000, credit: false, bundledUnitCents: 0, materials: [],
      calc: { labourCents: cents, materialsCents: 0, markupCents: 0, lineCents: cents },
    }));
    const t = priceOrder(lines, baseRates({ taxBp: c.taxBp, markupBp: 0, tradeRates: { carpentry: 7200 } }), new Set(), { reprice: false });
    expect([t.totals.subtotalCents, t.totals.taxCents, t.totals.totalCents]).toEqual([c.subtotal, c.tax, c.total]);
  });

  const rates = ratesFromBusiness(W1.business);
  it.each(W1.orders)('W1 change order $number', (o: any) => {
    expect(priceOrder(o.lines, rates, new Set()).totals).toEqual(o.expectedTotals);
  });
  it.each(A.asks)('ask $id (P1 to P8)', (a: any) => {
    const out = priceOrder(a.lines, rates, new Set());
    expect(out.totals).toEqual(a.totals);
    if (a.lineNeeds) expect(out.lines.map((l: any) => l.needs)).toEqual(a.lineNeeds);
  });
  it('job stands at $48,626.96 after W1 (signed only)', () => {
    const signed = W1.orders.filter((o: any) => o.status === 'signed');
    const sum = signed.reduce((s: number, o: any) => s + priceOrder(o.lines, rates, new Set()).totals.totalCents, 0);
    expect(W1.job.contractCents + sum).toBe(W1.expectedJobNowCents);
  });
});
