// The second reader's model has its own free daily limit. When it is used up, only the reader waits for the cloud;
// cloud drafts on the draft model go on (receipt: gemini-3.8-flash 429 while gemini-3.5-flash-lite answered, 17 Nov).
import { it, expect } from 'vitest';

it('a reader 429 marks only the reader as waiting for the cloud; drafts are not blocked', async () => {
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
  expect((await w.jobStore.list()).some((j) => j.feature === 'second_reader' && j.status === 'waiting_quota')).toBe(true);
  await new Promise((r) => setTimeout(r, 20));
  expect(w.quotaOut.value).toBe(false);
  expect(w.readerQuotaOut.value).toBe(true);
  expect(ai.cloudBlock()).toBe('none');
  const o2 = await w.db.newDraft(job.jobKey, 'move the outlet by the door');
  expect(await ai.draft(o2.orderKey)).toBe('applied');
});
