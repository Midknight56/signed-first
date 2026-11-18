// Spec 4.9 and V62: each main action logs one start and one end with its outcome, and nothing else.
// The whole app runs here on its test model (fake=1), with no browser.
import { describe, it, expect, beforeAll } from 'vitest';
import type { World } from '../../src/app/world';
import type { Ai } from '../../src/app/ai';

let w: World;
let ai: Ai;
const E1 = 'add two pot lights in the hall, client supplies fixtures, adds one day';

beforeAll(async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&net=0&device=available', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const { Ai: AiClass } = await import('../../src/app/ai');
  w = await makeWorld();
  ai = new AiClass(w, { askAdult: async () => true, preview: async () => ({ decision: 'cancel' }) });
  await w.gate.refresh?.();
});

const names = () => w.events.map((e) => e.name).reverse();
const pairsClosed = () => {
  const open = new Map<string, number>();
  for (const n of names()) {
    if (n.endsWith('_start')) open.set(n.slice(0, -6), (open.get(n.slice(0, -6)) ?? 0) + 1);
    if (n.endsWith('_done')) open.set(n.slice(0, -5), (open.get(n.slice(0, -5)) ?? 0) - 1);
  }
  return [...open.entries()].filter(([, v]) => v !== 0);
};

describe('events from the app (spec 4.9, V62)', () => {
  it('a device draft logs draft_start and one draft_done with its source, lines and outcome', async () => {
    w.events.length = 0;
    const job = w.db.jobs()[0]!;
    const o = await w.db.newDraft(job.jobKey, E1);
    const r = await ai.draft(o.orderKey);
    expect(r).toBe('applied');
    const done = w.events.find((e) => e.name === 'draft_done')!;
    expect(names().filter((n) => n.startsWith('draft_'))).toEqual(['draft_start', 'draft_done']);
    expect(done.params).toMatchObject({ source: 'ON_DEVICE', lines: 1, outcome: 'success', reason: 'none' });
    expect(pairsClosed()).toEqual([]);
  });

  it('a draft with no path ends failed with a reason', async () => {
    const before = w.events.length;
    const job = w.db.jobs()[0]!;
    const o = await w.db.newDraft(job.jobKey, 'paint the ceiling');
    const r = await ai.draft(o.orderKey, { forceCloud: true });
    expect(['failed', 'noPath']).toContain(r);
    const mine = w.events.slice(0, w.events.length - before).reverse().filter((e) => e.name.startsWith('draft_'));
    expect(mine.map((e) => e.name)).toEqual(['draft_start', 'draft_done']);
    expect(mine[1]!.params).toMatchObject({ outcome: 'failed', reason: 'error' });
  });

  it('the clause, the job summary and the client line each log one start and one end', async () => {
    await w.db.setClause({ text: 'All changes must be in writing and signed before work starts.' });
    await ai.readClause();
    await ai.jobSummary(w.db.jobs()[0]!.jobKey);
    await ai.splitClient('Al Wu, 12 Oak St, 902 555 0101');
    const n = names();
    for (const ev of ['clause', 'job_summary', 'client_line']) {
      expect(n.filter((x) => x === `${ev}_start`).length, ev).toBe(n.filter((x) => x === `${ev}_done`).length);
      expect(n, ev).toContain(`${ev}_done`);
    }
    expect(w.events.find((e) => e.name === 'job_summary_done')!.params).toMatchObject({ outcome: 'success', source: 'ON_DEVICE' });
    expect(pairsClosed()).toEqual([]);
  });

  it('no event carries typed text, an amount or an id', () => {
    for (const e of w.events) {
      for (const v of Object.values(e.params)) {
        expect(typeof v === 'number' ? v <= 999 : /^[a-z_A-Z0-9]{1,20}$/.test(v), `${e.name} ${v}`).toBe(true);
      }
    }
  });
});
