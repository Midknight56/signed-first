// V68: every cloud model answers 429; hand drafting, pricing and signing still work, with no paid fallback (spec 9.8).
import { it, expect } from 'vitest';

it('V68: with the cloud limit used up, the draft says so, nothing is sent, and a hand draft prices and signs', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&quota=1&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const { verifyRecord } = await import('../../src/app/record');
  const w = await makeWorld();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  await fetchConfig(w);
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send', always: true }) });
  expect(ai.cloudBlock()).toBe('quota');
  const job = w.db.jobs()[0]!;
  const before = w.db.job(job.jobKey)!.rollup!.signedTotalCents;
  const o = await w.db.newDraft(job.jobKey, 'move the outlet by the door');
  expect(await ai.draft(o.orderKey)).toBe('quota');
  expect(w.sentLog.log()).toEqual([]);
  await w.db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
  expect(w.db.order(o.orderKey)!.totals.totalCents).toBe(12696);
  const strokes = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];
  const signed = await w.db.sign(o.orderKey, w.db.snapshot(o.orderKey)!, { signerName: 'Dana Whitfield', strokes, aspectMilli: 3000, online: true });
  expect(await verifyRecord(w.db.savedRecord(signed)!)).toBe(true);
  expect(w.db.job(job.jobKey)!.rollup!.signedTotalCents).toBe(before + 12696);
});
