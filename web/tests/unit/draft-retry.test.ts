// The on-device draft flake (device proof 3 of 6 on the dev build, 18 Nov): Chrome's model sometimes wrote a line with
// "hours": 0 or "qty": 0, the router refused the whole answer, and an offline judge saw "The draft did not work".
// Spec Signed First, plain code check step 2: the model's hours and days are removed before the schema check, and an
// answer that breaks the schema gets one retry on the same side with retryLine, then fails.
import { it, expect, afterEach, vi } from 'vitest';
import { answerJson } from '../../kit/answerJson';
import { loadShared } from './fixtures';

const GOOD = { work: 'add two pot lights in the hall', source: 'add two pot lights in the hall', trade: 'electrical', qty: 2, unit: 'each', credit: false, materials: [{ name: 'fixtures', qty: 2, unit: 'each', clientSupplies: true }] };
const ASK = 'add two pot lights in the hall, client supplies fixtures, adds one day';

afterEach(() => vi.resetModules());

async function offlineWorld(answers: Array<object | string>, ask = ASK) {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&device=available&net=0', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const prompts: string[] = [];
  const queue = [...answers];
  const answer = async (input: { prompt: string }) => {
    prompts.push(input.prompt);
    const next = queue.shift() ?? '{"lines":[]}';
    // Chrome's model running past its output budget (seen on the device proof, 18 Nov).
    if (next === 'SLOW') { const e = new Error('no answer'); e.name = 'TimeoutError'; throw e; }
    if (next === 'RUNAWAY') { const e = new Error('The response exceeded output limits and was truncated.'); e.name = 'QuotaExceededError'; throw e; }
    return { text: typeof next === 'string' ? next : JSON.stringify(next), source: 'device' as const };
  };
  (w.backend as unknown as { model: unknown }).model = () => ({ generate: answer, stream: async (input: { prompt: string }, onChunk: (t: string) => void) => { const r = await answer(input); onChunk(r.text); return r; } });
  const ai = new Ai(w, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  const o = await w.db.newDraft(w.db.jobs()[0]!.jobKey, ask);
  return { w, ai, o, prompts };
}

const phone = loadShared<{
  scope: { id: string; input: string; raw: string }[];
  note: { id: string; raw: string; works: string[]; check: string | null }[];
}>('fixtures/client-scope-phone-replies.json');

it.each(phone.note)('shows the checked summary for $id', async ({ raw, works, check }) => {
  const { w, ai, o } = await offlineWorld([raw]);
  for (const work of works) await w.db.addLine(o.orderKey, { work, trade: 'carpentry', qtyMilli: 1000, unit: 'each', credit: false });
  await ai.writeIntro(o.orderKey);
  expect(w.db.order(o.orderKey)!.note).toMatchObject({
    intro: check ?? 'The work below is the agreed change.',
    introSource: check === null ? 'APP' : 'ON_DEVICE',
  });
});

it('saves a blank outlet count and clears the request after entry', async () => {
  const row = phone.scope.find(({ id }) => id === 'scope_draft-01')!;
  const { w, ai, o } = await offlineWorld([row.raw], row.input);
  expect(await ai.draft(o.orderKey)).toBe('applied');
  const order = w.db.order(o.orderKey)!;
  const outlets = order.lines[0]!;
  expect(order.lines.map(({ qtyMilli }) => qtyMilli)).toEqual([0, 1000]);
  expect(outlets.needs[0]).toBe('qty');
  expect(order.totals.complete).toBe(false);
  await w.db.updateLine(o.orderKey, { ...outlets, qtyMilli: 2000 });
  expect(w.db.order(o.orderKey)!.lines[0]).toMatchObject({ qtyMilli: 2000, needs: ['hours'] });
});

it('names the only refused scope line', async () => {
  const source = 'Remove old fan, not the vent';
  const reply = { lines: [{ ...GOOD, work: 'Remove old fan and vent', source, materials: [] }] };
  const { w, ai, o } = await offlineWorld([reply], source);
  expect(await ai.draft(o.orderKey)).toBe('nothing');
  expect(w.db.order(o.orderKey)!.droppedLines).toEqual(['Remove old fan and vent']);
});

it('a scope reply with only time does not replace work already on the draft', async () => {
  const row = phone.scope.find(({ id }) => id === 'scope_draft-10')!;
  const { w, ai, o, prompts } = await offlineWorld([answerJson(row.raw) as object], row.input);
  await w.db.addLine(o.orderKey, { work: 'Fit a shelf', trade: 'carpentry', qtyMilli: 1000, unit: 'each', credit: false });
  expect(await ai.draft(o.orderKey)).toBe('nothing');
  expect(prompts).toHaveLength(1);
  expect(w.db.order(o.orderKey)!.lines.map(({ work }) => work)).toEqual(['Fit a shelf']);
  expect(w.db.order(o.orderKey)!.daysAdded).toBe(0);
});

it('a device answer with "hours": 0 drafts: the model\'s hours are never used, so they cannot cost the answer', async () => {
  const { w, ai, o, prompts } = await offlineWorld([{ lines: [{ ...GOOD, hours: 0 }] }]);
  expect(await ai.draft(o.orderKey)).toBe('applied');
  expect(prompts).toHaveLength(1);
  expect(w.db.order(o.orderKey)!.lines.length).toBe(1);
});

it('a device answer with "qty": 0 is refused, and one retry on the device names the broken rule; the good retry drafts', async () => {
  const { w, ai, o, prompts } = await offlineWorld([{ lines: [GOOD, { ...GOOD, work: 'patch the ceiling', qty: 0 }] }, { lines: [GOOD] }]);
  expect(await ai.draft(o.orderKey)).toBe('applied');
  expect(prompts).toHaveLength(2);
  expect(prompts[1]!.startsWith('Your last answer broke this rule:')).toBe(true);
  expect(prompts[1]).toContain('qty');
  expect(w.db.order(o.orderKey)!.lines.length).toBe(1);
});

it('two refused device answers: the draft fails after exactly one retry, and nothing went to the cloud', async () => {
  const bad = { lines: [{ ...GOOD, qty: 0 }] };
  const { w, ai, o, prompts } = await offlineWorld([bad, bad, bad]);
  expect(await ai.draft(o.orderKey)).toBe('failed');
  expect(prompts).toHaveLength(2);
  expect(w.sentLog.log()).toEqual([]);
});

it('a device answer that runs past its output budget gets one retry on the device, and the good retry drafts', async () => {
  const { w, ai, o, prompts } = await offlineWorld(['RUNAWAY', { lines: [GOOD] }]);
  expect(await ai.draft(o.orderKey)).toBe('applied');
  expect(prompts).toHaveLength(2);
  expect(prompts[1]!.startsWith('Your last answer broke this rule:')).toBe(true);
  expect(w.db.order(o.orderKey)!.lines.length).toBe(1);
});

it('a device draft that runs past its time gets one retry on the device, says so, and the good retry drafts', async () => {
  const { w, ai, o, prompts } = await offlineWorld(['SLOW', { lines: [GOOD] }]);
  let told = 0;
  expect(await ai.draft(o.orderKey, { onRetry: () => { told++; } })).toBe('applied');
  expect(prompts).toHaveLength(2);
  expect(told).toBe(1);
  expect(w.db.order(o.orderKey)!.lines.length).toBe(1);
});

it('two device timeouts: the draft fails after exactly one retry', async () => {
  const { ai, o, prompts } = await offlineWorld(['SLOW', 'SLOW', 'SLOW']);
  expect(await ai.draft(o.orderKey)).toBe('failed');
  expect(prompts).toHaveLength(2);
});

it('the device time for a draft is 45 seconds, so the worst case with the retry is 90 (lead pick, 18 Nov; judge laptops are slower)', async () => {
  const { w } = await offlineWorld([]);
  expect(w.router.feature('scope_draft').deviceTimeoutMs).toBe(45000);
});
