// A queued draft that leaves the queue with no lines to show no longer waits (as the Android app): the order moved on, or
// the cloud refused the request. The chip and the Ledger's Waiting count then drop it.
import { readFileSync } from 'node:fs';
import { it, expect, afterEach, vi } from 'vitest';

afterEach(() => vi.resetModules());

async function queuedDraft(reply: () => string) {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const sent: string[] = [];
  const answer = async (i?: { prompt?: string }) => { sent.push(i?.prompt ?? ''); return { text: reply(), source: 'cloud' as const }; };
  (w.backend as unknown as { model: unknown }).model = () => ({ generate: answer, stream: async (i: { prompt?: string }, onChunk: (t: string) => void) => { const r = await answer(i); onChunk(r.text); return r; } });
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send', always: true }) });
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  expect(await ai.queueDraft(o.orderKey)).toBe('queued');
  expect(w.db.order(o.orderKey)!.draftSource).toBe('WAITING');
  /** Signal returns; runs the queue until the draft's job has ended, and gives its status. */
  const signalBack = async () => {
    (w.signal as unknown as { set(v: boolean): void }).set(true);
    await fetchConfig(w);
    let status = 'waiting';
    for (let i = 0; i < 100 && (status === 'waiting' || status === 'running'); i++) {
      await w.queue.tick();
      await new Promise((r) => setTimeout(r, 20));
      status = (await w.jobStore.list()).find((j) => j.feature === 'scope_draft')?.status ?? 'removed';
    }
    await new Promise((r) => setTimeout(r, 100));
    return status;
  };
  return { w, o, signalBack, sent };
}

it('the order moved on: nothing goes to the cloud, and the wait ends', async () => {
  const { w, o, signalBack, sent } = await queuedDraft(() => '{"lines":[]}');
  await w.db.setDays(o.orderKey, 2);
  expect(await signalBack()).toBe('done');
  expect(sent).toEqual([]);
  expect(w.sentLog.log()).toEqual([]);
  expect(w.db.order(o.orderKey)!.draftSource).toBe('HAND');
});

it('the cloud refused the request: the wait ends', async () => {
  const { w, o, signalBack } = await queuedDraft(() => {
    const e = new Error('AI: bad request (AI/fetch-error)') as Error & { code: string; customErrorData: unknown };
    e.name = 'FirebaseError';
    e.code = 'fetch-error';
    e.customErrorData = { status: 400, statusText: '', errorDetails: [] };
    throw e;
  });
  expect(await signalBack()).toBe('failed');
  expect(w.db.order(o.orderKey)!.draftSource).toBe('HAND');
});

it('the order did not move: the words go up once when signal returns', async () => {
  const good = JSON.parse(readFileSync(new URL('../../../shared/fixtures/model/scope_draft/g1.json', import.meta.url), 'utf8')) as { raw: string };
  const { w, o, signalBack, sent } = await queuedDraft(() => good.raw);
  expect(await signalBack()).toBe('done');
  expect(sent.length).toBeGreaterThanOrEqual(1);
  expect(sent[0]).toContain('move the outlet by the door');
  expect(w.db.order(o.orderKey)!.draftSource).toBe('IN_CLOUD');
});
