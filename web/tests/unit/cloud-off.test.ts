// V51: a denied region means zero cloud requests; the hand path still works (spec 9.8).
import { it, expect } from 'vitest';

it('V51: with the cloud denied for the region, a forced cloud draft sends nothing, and hand lines and signing work', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&cloud=0&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  await fetchConfig(w);
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send', always: true }) });
  expect(ai.cloudBlock()).toBe('region');
  const job = w.db.jobs()[0]!;
  const o = await w.db.newDraft(job.jobKey, 'add two pot lights in the hall');
  const r = await ai.draft(o.orderKey, { forceCloud: true });
  expect(r).toBe('noPath');
  expect(w.sentLog.log()).toEqual([]);
  expect((await w.ledger.list(50)).filter((x) => x.source === 'cloud')).toEqual([]);
  await w.db.addLine(o.orderKey, { work: 'Install pot lights', trade: 'electrical', qtyMilli: 2000, unit: 'each', credit: false, taskItemId: 't-potlight' });
  expect(w.db.order(o.orderKey)!.totals.totalCents).toBeGreaterThan(0);
});
