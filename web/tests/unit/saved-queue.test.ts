// A queued cloud job and its yes live in the saved store, so a reload or a closed tab keeps them (spec 16 C2, kit
// INTERFACE JobStore). With its own Send it sends once when the signal is back; with no yes it never sends.
import { it, expect } from 'vitest';
import { createMemoryStore } from '../../kit/store';
import type { KeyValueStore } from '../../kit/interfaces';
import type { PreviewAsk, PreviewAnswer } from '../../src/app/ai';

async function open(store: KeyValueStore, search: string) {
  (globalThis as { location?: unknown }).location = { search, hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld({ store });
  const net = (on: boolean) => (w.signal as unknown as { set(v: boolean): void }).set(on);
  net(true);
  await fetchConfig(w);
  net(false);
  await w.db.setPrefs({ adult: true });
  const asks: PreviewAsk[] = [];
  const answer: PreviewAnswer = { decision: 'send' };
  const ai = new Ai(w, { askAdult: async () => true, preview: async (a: PreviewAsk) => { asks.push(a); return answer; } });
  const job = async () => (await w.jobStore.list()).find((j) => j.feature === 'clause_cards');
  return { w, ai, asks, job, net };
}
/** The queue starts a claimed job after tick returns: give it up to one second to call the handler. */
async function settle(done: () => boolean) {
  for (let i = 0; i < 100 && !done(); i++) await new Promise((r) => setTimeout(r, 10));
}
const first = '?fake=1&seed=ready&device=unavailable&net=0';
const again = '?fake=1&device=unavailable&net=0';

it('a job queued with its own Send is still there after a reload and sends once when the signal is back', async () => {
  const store = createMemoryStore();
  const a = await open(store, first);
  await a.w.db.setClause({ text: 'The contractor supplies all fixtures and removes waste daily.' });
  expect(await a.ai.readClause()).toBe('queued');
  expect(a.asks.length).toBe(1);
  expect((await a.job())?.approved).toBe(true);

  const b = await open(store, again);
  const kept = await b.job();
  expect(kept?.status).toBe('waiting');
  expect(kept?.approved).toBe(true);
  let sends = 0;
  const handler = b.w.handlers.clause_cards!;
  b.w.handlers.clause_cards = async (p) => { sends++; return handler(p); };
  b.net(true);
  await b.w.queue.tick();
  await settle(() => sends > 0);
  expect(sends).toBe(1);
  expect((await b.job())?.status).not.toBe('waiting');
  await b.w.queue.tick();
  await settle(() => sends > 1);
  expect(sends).toBe(1);
});

it('a job with no yes is kept after a reload and never sends', async () => {
  const store = createMemoryStore();
  const a = await open(store, first);
  await a.w.db.setClause({ text: 'The contractor supplies all fixtures and removes waste daily.' });
  await (a.ai as unknown as { giveConsent(f: string): Promise<void> }).giveConsent('clause_cards');
  expect(await a.ai.readClause()).toBe('queued');
  expect((await a.job())?.approved).not.toBe(true);
  await a.w.db.setPrefs({ consent: { ...a.w.db.prefs().consent, clause_cards: false } });

  const b = await open(store, again);
  expect((await b.job())?.status).toBe('waiting');
  let sends = 0;
  const handler = b.w.handlers.clause_cards!;
  b.w.handlers.clause_cards = async (p) => { sends++; return handler(p); };
  b.net(true);
  await b.w.queue.tick();
  await settle(() => sends > 0);
  expect(sends).toBe(0);
  const j = await b.job();
  expect(j?.status).toBe('waiting');
  expect(j?.attempts).toBe(0);
});

it('Delete my data empties the saved queue', async () => {
  const store = createMemoryStore();
  const a = await open(store, first);
  await a.w.db.setClause({ text: 'The contractor supplies all fixtures and removes waste daily.' });
  expect(await a.ai.readClause()).toBe('queued');
  await a.w.wipeDevice();
  const b = await open(store, again);
  expect(await b.w.jobStore.list()).toEqual([]);
});
