// The 18 or older question (spec 3.18, 4.7 "Cloud off", R G13): asked once, before the first cloud send, on every path,
// the ready workspace too. "No" keeps the cloud off: nothing goes up and the question is not asked again. Before
// 18 Nov it was asked only when the "Use the cloud" switch was turned on, and the switch starts on, so a first cloud
// send went with no answer.
import { it, expect } from 'vitest';
import type { PreviewAsk } from '../../src/app/ai';

async function world(opts: { net?: boolean; device?: string; adult?: boolean } = {}) {
  (globalThis as { location?: unknown }).location = { search: `?fake=1&seed=ready&device=${opts.device ?? 'unavailable'}&net=0`, hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const net = w.signal as unknown as { set(v: boolean): void };
  net.set(true);
  await fetchConfig(w);
  net.set(opts.net ?? true);
  const asked: string[] = [];
  let adult = opts.adult ?? true;
  const ai = new Ai(w, {
    askAdult: async () => { asked.push('age'); return adult; },
    preview: async (a: PreviewAsk) => { asked.push(a.feature); return { decision: 'send' }; },
  });
  const sent = () => w.sentLog.log().length;
  return { w, ai, asked, sent, answer: (yes: boolean) => { adult = yes; } };
}

it('a first cloud draft asks the age question before the preview sheet; Yes is kept and not asked again', async () => {
  const { w, ai, asked, sent } = await world({ adult: true });
  expect(w.db.prefs().adult).toBeUndefined();
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  await ai.draft(o.orderKey);
  expect(asked).toEqual(['age', 'scope_draft']);
  expect(sent()).toBeGreaterThan(0);
  expect(w.db.prefs().adult).toBe(true);
  const o2 = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'add a pot light in the hall');
  await ai.draft(o2.orderKey);
  expect(asked.filter((a) => a === 'age')).toEqual(['age']);
});

it('No sends nothing, turns the cloud off, and is not asked again', async () => {
  const { w, ai, asked, sent } = await world({ adult: false });
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  expect(await ai.draft(o.orderKey)).toBe('noPath');
  expect(asked).toEqual(['age']);
  expect(sent()).toBe(0);
  expect(w.db.prefs().adult).toBe(false);
  expect(w.config.userCloudSwitch()).toBe(false);
  expect(ai.cloudBlock()).toBe('offByUser');
  await ai.draft(o.orderKey);
  expect(asked).toEqual(['age']);
});

it('a draft queued for later asks the age question first; No queues nothing', async () => {
  const { w, ai, asked } = await world({ net: false, adult: false });
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  expect(await ai.queueDraft(o.orderKey)).toBe('cancelled');
  expect(asked).toEqual(['age']);
  expect(await w.jobStore.list()).toEqual([]);
});

it('a clause read queued with no signal asks the age question first; No queues nothing', async () => {
  const { w, ai, asked } = await world({ net: false, adult: false });
  await w.db.setClause({ text: 'All changes must be in writing and signed before work starts.' });
  await ai.readClause();
  expect(asked).toEqual(['age']);
  expect(await w.jobStore.list()).toEqual([]);
});

it('a job summary with No is written by the app, nothing goes up', async () => {
  const { w, ai, asked, sent } = await world({ adult: false });
  const job = w.db.jobs().find((j) => w.db.ordersFor(j.jobKey).some((o) => o.status === 'signed'))!;
  await ai.jobSummary(job.jobKey);
  expect(asked).toEqual(['age']);
  expect(sent()).toBe(0);
  expect(w.db.job(job.jobKey)!.summary?.source).toBe('APP');
});

it('a queued cloud job with no age answer is not sent (an old queue, or a standing yes from before the question)', async () => {
  const { w, sent } = await world();
  const job = { prompt: 'Draft the extra: move the outlet by the door' } as never;
  await expect(w.handlers.scope_draft!(job)).rejects.toThrow('18 or older');
  expect(sent()).toBe(0);
  // Control: with Yes saved the same job reaches the model (the test model has no answer scripted for it).
  await w.db.setPrefs({ adult: true });
  const e = await w.handlers.scope_draft!(job).then(() => null, (x: Error) => x);
  expect(String(e?.message)).toContain('fake model');
});

it('a second reader with a standing yes but no age answer stays off when nobody tapped', async () => {
  const { w, ai, asked } = await world();
  await w.db.setPrefs({ consent: { second_reader: true } });
  const d = await w.db.newDraft(w.db.jobs()[0]!.jobKey, 'move the outlet by the door');
  await w.db.addLine(d.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
  await ai.queueReader(d.orderKey);
  expect(w.db.order(d.orderKey)!.secondReader?.status).toBe('off');
  expect(asked).toEqual([]);
  expect((await w.jobStore.list()).filter((j) => j.feature === 'second_reader')).toEqual([]);
});
