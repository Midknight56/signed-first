// Spec 3.8, Error, quota: when the first cloud model answers 429, the card says "Trying another cloud model." while
// the router steps down the list, and the next model's answer is used.
import { it, expect, afterEach, vi } from 'vitest';

afterEach(() => vi.resetModules());

const GOOD = { lines: [{ work: 'Move the outlet by the door', source: 'move the outlet by the door', trade: 'electrical', qty: 1, unit: 'each', credit: false, materials: [] }] };

function busy(): Error {
  const e = new Error('AI: Resource exhausted (AI/resource-exhausted)') as Error & { code: string; customErrorData?: unknown };
  e.name = 'FirebaseError';
  e.code = 'resource-exhausted';
  e.customErrorData = { status: 429, statusText: '', errorDetails: [{ '@type': 'type.googleapis.com/google.rpc.QuotaFailure', violations: [{ quotaId: 'GenerateRequestsPerMinutePerProjectPerModel-FreeTier' }] }] };
  return e;
}

it('a 429 on the first cloud model tells the card once, then the next model drafts', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  await fetchConfig(w);
  let calls = 0;
  const answer = async () => {
    calls++;
    if (calls === 1) throw busy();
    return { text: JSON.stringify(GOOD), source: 'cloud' as const };
  };
  (w.backend as unknown as { model: unknown }).model = () => ({ generate: answer, stream: async (_i: unknown, onChunk: (t: string) => void) => { const r = await answer(); onChunk(r.text); return r; } });
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send', always: true }) });
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  let steps = 0;
  await ai.draft(o.orderKey, { onStepDown: () => steps++ });
  expect(calls).toBe(2);
  expect(steps).toBe(1);
  expect(w.db.order(o.orderKey)!.lines.map((l) => l.work)).toEqual(['Move the outlet by the door']);
});
