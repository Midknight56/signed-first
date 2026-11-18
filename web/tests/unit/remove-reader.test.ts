// Spec 9.5 B12: Remove in What goes up takes a waiting second reader job off the queue, and the draft's chip reads
// "Second reader is off" again (status off), so a tap can send it once more.
import { it, expect } from 'vitest';

it('removing a waiting second reader job sets the reader back to off', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&readerQuota=1&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  await fetchConfig(w);
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send', always: true }) });
  const job = w.db.jobs()[0]!;
  const o = await w.db.newDraft(job.jobKey, 'move the outlet by the door');
  expect(await ai.draft(o.orderKey)).toBe('applied');
  await ai.queueReader(o.orderKey, true);
  for (let i = 0; i < 50 && (await w.jobStore.list()).every((j) => j.status !== 'waiting_quota'); i++) await new Promise((r) => setTimeout(r, 20));
  const waiting = (await w.jobStore.list()).find((j) => j.feature === 'second_reader')!;
  expect(waiting).toBeDefined();
  expect(w.db.order(o.orderKey)!.secondReader?.status).toBe('waiting');
  await ai.removeWaiting(waiting);
  expect((await w.jobStore.list()).find((j) => j.id === waiting.id)?.status ?? 'removed').toBe('removed');
  expect(w.db.order(o.orderKey)!.secondReader?.status).toBe('off');
});
