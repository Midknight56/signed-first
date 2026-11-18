// A queued cloud draft sends later with no one there, so its yes is asked on the sheet while the person is here.
// Words typed on the sheet are scrubbed before they go, so a phone number typed there never leaves the phone.
import { it, expect } from 'vitest';
import type { PreviewAsk, PreviewAnswer } from '../../src/app/ai';

const phone = /902\D?555\D?0134/;

async function world() {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  await fetchConfig(w);
  (w.signal as unknown as { set(v: boolean): void }).set(false);
  const asks: PreviewAsk[] = [];
  let answer: PreviewAnswer = { decision: 'cancel' };
  const ai = new Ai(w, { askAdult: async () => true, preview: async (a: PreviewAsk) => { asks.push(a); return answer; } });
  return { w, ai, asks, answer: (a: PreviewAnswer) => { answer = a; } };
}

it('a queued draft with no standing yes asks on the sheet first; a cancel queues nothing', async () => {
  const { w, ai, asks, answer } = await world();
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  answer({ decision: 'cancel' });
  expect(await ai.queueDraft(o.orderKey)).toBe('cancelled');
  expect(asks.map((a) => a.feature)).toEqual(['scope_draft']);
  expect((await w.jobStore.list()).filter((j) => j.feature === 'scope_draft')).toEqual([]);
  expect(w.db.order(o.orderKey)!.draftSource).not.toBe('WAITING');
});

it('a queued draft goes in the queue only after Send, with typed words scrubbed', async () => {
  const { w, ai, asks, answer } = await world();
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  answer({ decision: 'send', words: 'move the outlet by the door, call 902 555 0134' });
  expect(await ai.queueDraft(o.orderKey)).toBe('queued');
  expect(asks.length).toBe(1);
  const jobs = (await w.jobStore.list()).filter((j) => j.feature === 'scope_draft');
  expect(jobs.length).toBe(1);
  const payload = JSON.stringify(jobs[0]!.payload);
  expect(payload).not.toMatch(phone);
  expect(payload).toContain('[phone]');
  expect(w.db.order(o.orderKey)!.askScrubbed ?? '').not.toMatch(phone);
});

it('with a standing yes a queued draft needs no sheet', async () => {
  const { w, ai, asks, answer } = await world();
  answer({ decision: 'cancel' });
  await (ai as unknown as { giveConsent(f: string): Promise<void> }).giveConsent('scope_draft');
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  expect(await ai.queueDraft(o.orderKey)).toBe('queued');
  expect(asks).toEqual([]);
});

it('words typed on the sheet for a live cloud draft are scrubbed before the send', async () => {
  const { w, ai, answer } = await world();
  (w.signal as unknown as { set(v: boolean): void }).set(true);
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  answer({ decision: 'send', words: 'move the outlet by the door, call 902 555 0134' });
  await ai.draft(o.orderKey);
  const sent = JSON.stringify(w.sentLog.log());
  expect(sent).toContain('scope_draft');
  expect(sent).not.toMatch(phone);
});
