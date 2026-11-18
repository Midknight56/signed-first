// V20 (spec 9.8, line 3281): the device model is ready when the preview shows and gone when the call runs.
// Nothing goes to the cloud without the envelope the person approved, and the record names the side that really ran.
import { it, expect, afterEach, vi } from 'vitest';

afterEach(() => vi.resetModules());

type Decision = 'device' | 'send';

async function world(decision: Decision) {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=available&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  await fetchConfig(w);
  const seen: { deviceReady?: boolean } = {};
  const fake = w.backend as unknown as { setDeviceState(s: string): void };
  const ai = new Ai(w, {
    askAdult: async () => true,
    preview: async (p: { deviceReady?: boolean }) => {
      seen.deviceReady = p.deviceReady;
      fake.setDeviceState('unavailable'); // the model goes away while the sheet is open
      return decision === 'send' ? { decision: 'send' } : { decision: 'device' };
    },
  });
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'add two pot lights in the hall, client supplies fixtures, adds one day');
  return { w, ai, o, seen };
}

it('V20: the person picks the device on the preview, the device is gone at the call: no cloud request, the draft fails', async () => {
  const { w, ai, o, seen } = await world('device');
  const r = await ai.draft(o.orderKey, { forceCloud: true });
  expect(seen.deviceReady).toBe(true);
  expect(r).toBe('failed');
  expect(w.sentLog.log()).toEqual([]);
  expect((await w.ledger.list(50)).filter((x) => x.source === 'cloud')).toEqual([]);
  expect(w.db.order(o.orderKey)!.lines).toEqual([]);
});

it('V20: the person approves the cloud envelope, the device is gone at the call: one request, recorded as the cloud', async () => {
  const { w, ai, o, seen } = await world('send');
  const r = await ai.draft(o.orderKey, { forceCloud: true });
  expect(seen.deviceReady).toBe(true);
  expect(r).toBe('applied');
  expect(w.sentLog.log()).toHaveLength(1);
  const rows = (await w.ledger.list(50)).filter((x) => x.feature === 'scope_draft');
  expect(rows.map((x) => x.source)).toEqual(['cloud']);
  expect(w.db.order(o.orderKey)!.draftSource).toBe('IN_CLOUD');
});
