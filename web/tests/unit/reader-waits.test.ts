// V25 (spec 9.8, line 3286): A1 is queued when the queue runs, so A3 waits for the accepted draft. A second reader
// that waited for the signal on the old lines never reaches the cloud while a newer A1 for its order is still to run.
import { it, expect } from 'vitest';

it('V25: a waiting second reader and a queued A1 for the same order: the reader runs only on the accepted draft', { timeout: 20_000 }, async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=unavailable&net=0', hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const net = (on: boolean) => (w.signal as unknown as { set(v: boolean): void }).set(on);
  net(true);
  await fetchConfig(w);
  net(false);
  await w.db.setPrefs({ adult: true });
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'send' }) });
  const give = (ai as unknown as { giveConsent(f: string): Promise<void> }).giveConsent.bind(ai);
  await give('scope_draft');
  await give('second_reader');

  // An earlier draft by hand, whose second reader waits for the signal.
  const job = w.db.jobs()[0]!;
  const o = await w.db.newDraft(job.jobKey, 'add two pot lights in the hall, client supplies fixtures, adds one day');
  await w.db.addLine(o.orderKey, { work: 'Patch the wall', trade: 'drywall', qtyMilli: 1000, unit: 'each', credit: false });
  await ai.queueReader(o.orderKey);
  expect(w.db.order(o.orderKey)!.secondReader?.status).toBe('waiting');
  // The person asks again with no signal: A1 is queued for the same order.
  expect(await ai.queueDraft(o.orderKey)).toBe('queued');
  const oldRevision = w.db.order(o.orderKey)!.draftRevision;

  // Every second reader call that reaches the router (the cloud), with what was still queued at that moment.
  const readerSaw: Array<{ oldLines: boolean; a1Pending: boolean }> = [];
  const run = w.router.run.bind(w.router);
  (w.router as { run: typeof run }).run = (async (feature, input, opts) => {
    if (feature === 'second_reader') {
      const a1Pending = (await w.jobStore.list()).some((j) => j.feature === 'scope_draft' && j.status !== 'done' && j.status !== 'removed');
      readerSaw.push({ oldLines: input.prompt.includes('Patch the wall'), a1Pending });
    }
    return run(feature, input, opts);
  }) as typeof run;

  net(true);
  // The queue keeps 2 s between calls (world.ts minGapMs) and starts a claimed job after tick returns: keep ticking until the accepted draft has its reader answer.
  for (let i = 0; i < 160 && w.db.order(o.orderKey)!.secondReader?.status === 'waiting'; i++) {
    await w.queue.tick();
    await new Promise((r) => setTimeout(r, 50));
  }
  const now = w.db.order(o.orderKey)!;
  expect(now.draftRevision).not.toBe(oldRevision);
  expect(now.lines.map((l) => l.work)).not.toContain('Patch the wall');
  // No reader call ran while A1 was still to run, none read the old lines, and one read the accepted draft.
  expect(readerSaw.filter((r) => r.a1Pending)).toEqual([]);
  expect(readerSaw.filter((r) => r.oldLines)).toEqual([]);
  expect(readerSaw.length).toBe(1);
  expect(now.secondReader?.forRevision).toBe(now.draftRevision);
});
