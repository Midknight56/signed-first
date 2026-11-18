// Kit 882ee5a: a queued cloud job sends later with no one there, so it runs only with its own Send (approved) or a
// standing yes that still exists when it runs. A yes taken back after queueing stops it; no yes never sends.
import { it, expect } from 'vitest';
import type { PreviewAsk, PreviewAnswer } from '../../src/app/ai';

async function world() {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const net = (on: boolean) => (w.signal as unknown as { set(v: boolean): void }).set(on);
  net(true);
  await fetchConfig(w);
  net(false);
  await w.db.setPrefs({ adult: true });
  const asks: PreviewAsk[] = [];
  const answer: PreviewAnswer = { decision: 'send' };
  const ai = new Ai(w, { askAdult: async () => true, preview: async (a: PreviewAsk) => { asks.push(a); return answer; } });
  await w.db.setClause({ text: 'The contractor supplies all fixtures and removes waste daily.' });
  const job = async () => (await w.jobStore.list()).find((j) => j.feature === 'clause_cards')!;
  const give = (f: string) => (ai as unknown as { giveConsent(f: string): Promise<void> }).giveConsent(f);
  const takeBack = (f: string) => w.db.setPrefs({ consent: { ...w.db.prefs().consent, [f]: false } });
  return { w, ai, asks, job, give, takeBack, net };
}

it('a job queued on a standing yes does not run once the yes is taken back', async () => {
  const { w, ai, asks, job, give, takeBack, net } = await world();
  await give('clause_cards');
  expect(await ai.readClause()).toBe('queued');
  expect(asks).toEqual([]);
  expect((await job()).approved).not.toBe(true);
  await takeBack('clause_cards');
  net(true);
  await w.queue.tick();
  const j = await job();
  expect(j.status).toBe('waiting');
  expect(j.attempts).toBe(0);
});

it('a job queued after its own Send is approved and runs with no standing yes', async () => {
  const { w, ai, asks, job, net } = await world();
  expect(await ai.readClause()).toBe('queued');
  expect(asks.length).toBe(1);
  expect((await job()).approved).toBe(true);
  net(true);
  await w.queue.tick();
  // The saved job store answers after tick returns: give the run up to one second to start.
  for (let i = 0; i < 100 && (await job())?.status === 'waiting'; i++) await new Promise((r) => setTimeout(r, 10));
  const j = await job();
  expect(j === undefined || j.status !== 'waiting' || j.attempts > 0).toBe(true);
});
