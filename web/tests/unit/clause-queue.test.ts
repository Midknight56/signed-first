// A queued clause read sends later with no one there, so its yes is asked on the sheet while the person is here,
// as for a queued draft (spec 3.4): the job is queued only after "Send these words" or a standing yes.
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
  await w.db.setClause({ text: 'The contractor supplies all fixtures and removes waste daily.' });
  const queued = async () => (await w.jobStore.list()).filter((j) => j.feature === 'clause_cards');
  return { w, ai, asks, queued, answer: (a: PreviewAnswer) => { answer = a; } };
}

it('a queued clause read with no standing yes asks on the sheet first; a cancel queues nothing', async () => {
  const { w, ai, asks, queued, answer } = await world();
  answer({ decision: 'cancel' });
  expect(await ai.readClause()).toBe('cancelled');
  expect(asks.map((a) => a.feature)).toEqual(['clause_cards']);
  expect(await queued()).toEqual([]);
  expect(w.db.clause().status).not.toBe('waiting');
});

it('a queued clause read goes in the queue only after Send, with typed words scrubbed', async () => {
  const { w, ai, asks, queued, answer } = await world();
  answer({ decision: 'send', words: 'The contractor supplies all fixtures. Call 902 555 0134.' });
  expect(await ai.readClause()).toBe('queued');
  expect(asks.length).toBe(1);
  const jobs = await queued();
  expect(jobs.length).toBe(1);
  const payload = JSON.stringify(jobs[0]!.payload);
  expect(payload).not.toMatch(phone);
  expect(payload).toContain('[phone]');
  expect(w.db.clause().status).toBe('waiting');
});

it('with a standing yes a queued clause read needs no sheet', async () => {
  const { ai, asks, queued, answer } = await world();
  answer({ decision: 'cancel' });
  await (ai as unknown as { giveConsent(f: string): Promise<void> }).giveConsent('clause_cards');
  expect(await ai.readClause()).toBe('queued');
  expect(asks).toEqual([]);
  expect((await queued()).length).toBe(1);
});
