// R40 parity (SF-IOS-GAPS I22): an answer whose SDK reply names no side (the kit says cloud with sourceReported false)
// keeps that fact. The draft, the clause cards and the job summary store the source UNKNOWN, and the chip says "Source
// not reported", never "In the cloud" or "On this device". Records saved before this change (ON_DEVICE, IN_CLOUD) read
// as they were: UNKNOWN is only added to the enums.
import { it, expect } from 'vitest';
import type { PreviewAsk } from '../../src/app/ai';

async function world(unreported: boolean) {
  (globalThis as { location?: unknown }).location = { search: `?fake=1&seed=ready&device=unavailable&net=0${unreported ? '&unreported=1' : ''}`, hash: '' };
  const { makeWorld, fetchConfig } = await import('../../src/app/world');
  const { Ai } = await import('../../src/app/ai');
  const w = await makeWorld();
  const net = w.signal as unknown as { set(v: boolean): void };
  net.set(true);
  await fetchConfig(w);
  const ai = new Ai(w, { askAdult: async () => true, preview: async (_a: PreviewAsk) => ({ decision: 'send' as const }) });
  for (const f of ['scope_draft', 'clause_cards', 'job_summary']) await (ai as unknown as { giveConsent(f: string): Promise<void> }).giveConsent(f);
  return { w, ai };
}

async function readAll(unreported: boolean) {
  const { w, ai } = await world(unreported);
  const job = w.db.jobs()[0]!;
  const o = await w.db.newDraft(job.jobKey, 'move the outlet by the door');
  await ai.draft(o.orderKey);
  await w.db.setClause({ text: 'The contractor supplies all fixtures and removes waste daily.' });
  expect(await ai.readClause()).toBe('read');
  await ai.jobSummary(job.jobKey);
  return { w, draft: w.db.order(o.orderKey)!.draftSource, clause: w.db.clause().source, summary: w.db.job(job.jobKey)!.summary?.source };
}

it('a cloud answer with no reported side stores UNKNOWN on the draft, the clause cards and the job summary', async () => {
  const r = await readAll(true);
  expect([r.draft, r.clause, r.summary]).toEqual(['UNKNOWN', 'UNKNOWN', 'UNKNOWN']);
});

it('a reported cloud answer still stores IN_CLOUD', async () => {
  const r = await readAll(false);
  expect([r.draft, r.clause, r.summary]).toEqual(['IN_CLOUD', 'IN_CLOUD', 'IN_CLOUD']);
});

it('the shared schemas take UNKNOWN and still take the old values', async () => {
  const sch = (n: string) => import(`../../../shared/schemas/${n}.schema.json`).then((m) => m.default as { properties: Record<string, any> });
  const order = await sch('order'), clause = await sch('clause'), job = await sch('job');
  for (const list of [order.properties.draftSource.enum, clause.properties.source.enum, job.properties.summary.properties.source.enum]) {
    expect(list).toContain('UNKNOWN');
    expect(list).toContain('ON_DEVICE');
    expect(list).toContain('IN_CLOUD');
  }
});
