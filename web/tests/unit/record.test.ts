import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import { buildSnapshot, signRecord, verifyRecord, localIso } from '../../src/app/record';
import type { Line, Rates, Totals } from '../../src/domain/types';

const X = loadShared<{ e1: any }>('fixtures/hash.cases.json').e1;
const core = X.core;

const snap = () =>
  buildSnapshot({
    job: { jobKey: core.jobKey, name: core.jobName, clientName: core.clientName, siteAddress: core.siteAddress, currency: core.currency },
    order: { orderKey: core.orderKey, displayLabel: core.displayLabel, askedOn: core.askedOn, lines: core.lines as Line[], totals: core.totals as Totals, daysAdded: core.daysAdded, noteText: core.noteText },
    rates: { ...core.rates, tradeRates: { ...core.rates.tradeRates, carpentry: 7200, hvac: 0 } } as Rates,
    businessName: core.businessName,
    revisionKey: core.revisionKey,
  });

describe('signing record (spec 6.8)', () => {
  it('the snapshot keeps only the trades the lines use', () => {
    expect(snap().rates.tradeRates).toEqual({ electrical: 9600 });
  });
  it('E1: the signed core, its canonical text and the record hash match the shared vector', async () => {
    const r = await signRecord(snap(), { signerName: core.signerName, strokes: X.strokes, signedAtDevice: core.signedAtDevice, offsetMinutes: core.signedZoneOffsetMinutes });
    expect(r.strokesDigest).toBe(X.strokesDigest);
    expect(r.core).toEqual(core);
    expect(r.signedCoreJson).toBe(X.canonical);
    expect(r.recordHash).toBe(X.recordHash);
  });
  it('verify: a saved record matches; one changed byte does not', async () => {
    const r = await signRecord(snap(), { signerName: core.signerName, strokes: X.strokes, signedAtDevice: core.signedAtDevice, offsetMinutes: -300 });
    const saved = { signedCoreJson: r.signedCoreJson, recordHash: r.recordHash, strokes: X.strokes, totals: core.totals, signerName: core.signerName, displayLabel: core.displayLabel };
    expect(await verifyRecord(saved)).toBe(true);
    expect(await verifyRecord({ ...saved, signedCoreJson: r.signedCoreJson.replace('37260', '37261') })).toBe(false);
    expect(await verifyRecord({ ...saved, strokes: [{ p: [1, 2, 3] }] })).toBe(false);
    expect(await verifyRecord({ ...saved, signerName: 'Someone Else' })).toBe(false);
  });
  it('local time keeps its offset', () => {
    expect(localIso(new Date(Date.UTC(2026, 10, 17, 19, 14, 9)), -300)).toBe('2026-11-17T14:14:09-05:00');
  });
});
