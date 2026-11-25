// Spec 9.5 B12: Remove in What goes up takes a queued draft off the queue, and its order no longer waits: the chip and
// the Ledger's Waiting count drop it (as the Android app). Another queued draft for the same order keeps it waiting.
import { it, expect } from 'vitest';

async function queuedDraft() {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send', always: true }) });
  const job = w.db.jobs()[0]!;
  const o = await w.db.newDraft(job.jobKey, 'move the outlet by the door');
  expect(await ai.queueDraft(o.orderKey)).toBe('queued');
  expect(w.db.order(o.orderKey)!.draftSource).toBe('WAITING');
  const mine = async () => (await w.jobStore.list()).filter((j) => j.feature === 'scope_draft' && (j.payload as { orderKey?: string }).orderKey === o.orderKey && j.status !== 'removed');
  return { w, ai, o, mine };
}

it('removing a queued draft ends the order\'s wait', async () => {
  const { w, ai, o, mine } = await queuedDraft();
  await ai.removeWaiting((await mine())[0]!);
  expect(await mine()).toEqual([]);
  expect(w.db.order(o.orderKey)!.draftSource).toBe('HAND');
});

it('another queued draft for the order keeps it waiting', async () => {
  const { w, ai, o, mine } = await queuedDraft();
  await ai.queueDraft(o.orderKey);
  const jobs = await mine();
  expect(jobs.map((j) => j.status)).toEqual(['waiting', 'waiting']);
  await ai.removeWaiting(jobs[0]!);
  expect(w.db.order(o.orderKey)!.draftSource).toBe('WAITING');
});
