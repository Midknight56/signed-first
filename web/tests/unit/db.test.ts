import { describe, it, expect, beforeEach } from 'vitest';
import { createMemoryStore } from '../../kit/store';
import { Db } from '../../src/app/db';
import { verifyRecord } from '../../src/app/record';
import { loadShared } from './fixtures';

const W1 = loadShared<{ expectedJobNowCents: number; orders: Array<{ expectedTotals: unknown }> }>('fixtures/workspace.w1.json');
const now = () => new Date(Date.UTC(2026, 10, 17, 19, 14, 9));
let db: Db;
beforeEach(async () => {
  db = new Db(createMemoryStore(), { now, offsetMinutes: () => -300 });
  await db.load();
});

describe('setup and the ready workspace (spec 3.2)', () => {
  it('setup saves the business and, when ticked, 16 starter items not yet confirmed', async () => {
    await db.setup({ businessName: 'Birch Line Builds', currency: 'CAD', tradeRates: { carpentry: 7200 }, markupBp: 0, taxLabel: 'Tax', taxBp: 0 }, true);
    expect(db.business()!.businessName).toBe('Birch Line Builds');
    expect(db.items()).toHaveLength(16);
    expect(db.items().every((i) => i.confirmed === false)).toBe(true);
  });
  it('W1: two orders, the signed one verifies, job now matches the fixture', async () => {
    await db.loadReadyWorkspace();
    const job = db.jobs()[0]!;
    const orders = db.ordersFor(job.jobKey);
    expect(orders.map((o) => o.status).sort()).toEqual(['declined', 'signed']);
    expect(db.jobNowCents(job)).toBe(W1.expectedJobNowCents);
    const signed = orders.find((o) => o.status === 'signed')!;
    expect(signed.totals).toEqual(W1.orders[0]!.expectedTotals);
    expect(await verifyRecord(db.savedRecord(signed)!)).toBe(true);
    expect(db.items().every((i) => i.confirmed)).toBe(true);
  });
  it('a saved state survives a reload from the same store', async () => {
    const kv = createMemoryStore();
    const a = new Db(kv, { now, offsetMinutes: () => -300 });
    await a.load();
    await a.loadReadyWorkspace();
    const b = new Db(kv, { now, offsetMinutes: () => -300 });
    await b.load();
    expect(b.jobs()).toHaveLength(1);
    expect(b.ordersFor(b.jobs()[0]!.jobKey)).toHaveLength(2);
  });
});

describe('drafts (spec 3.7 to 3.9, 6.10)', () => {
  it('a new draft takes the next number, the job currency and a code intro', async () => {
    await db.loadReadyWorkspace();
    const job = db.jobs()[0]!;
    const o = await db.newDraft(job.jobKey, 'add two pot lights in the hall');
    expect(o.number).toBe(3);
    expect(o.displayLabel).toBe('Change order 3');
    expect(o.askedOn).toBe('2026-11-17');
    expect(o.note!.introSource).toBe('APP');
    expect(db.job(job.jobKey)!.nextNumber).toBe(4);
  });
  it('every edit raises the revision and clears the details check; a stale answer is dropped', async () => {
    await db.loadReadyWorkspace();
    const job = db.jobs()[0]!;
    const o = await db.newDraft(job.jobKey, 'move the outlet by the door');
    const rev = o.draftRevision;
    await db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
    const a = db.order(o.orderKey)!;
    expect(a.draftRevision).toBe(rev + 1);
    expect(a.lines[0]!.minutes).toBe(60);
    expect(a.totals.totalCents).toBe(12696);
    await db.approveDetails(o.orderKey);
    expect(db.order(o.orderKey)!.detailsApprovedRevision).toBe(a.draftRevision);
    await db.setDays(o.orderKey, 2);
    expect(db.order(o.orderKey)!.detailsApprovedRevision).not.toBe(db.order(o.orderKey)!.draftRevision);
    const applied = await db.applyDraft(o.orderKey, rev, { lines: [], dropped: 0, droppedLines: [], leftOut: [], daysAdded: 0, failed: false }, 'ON_DEVICE', null);
    expect(applied).toBe(false);
    expect(db.order(o.orderKey)!.lines).toHaveLength(1);
  });
  it('sign: journal first, order signed, job rollup, the record verifies', async () => {
    await db.loadReadyWorkspace();
    const job = db.jobs()[0]!;
    const o = await db.newDraft(job.jobKey, 'move the outlet by the door');
    await db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
    const snap = db.snapshot(o.orderKey)!;
    const strokes = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];
    const signed = await db.sign(o.orderKey, snap, { signerName: 'Dana Whitfield', strokes, aspectMilli: 3000, online: false });
    expect(signed.status).toBe('signed');
    expect(db.journal(o.orderKey)!.state).toBe('local');
    expect(db.job(job.jobKey)!.rollup!.signedCount).toBe(2);
    expect(await verifyRecord(db.savedRecord(signed)!)).toBe(true);
    await expect(db.addLine(o.orderKey, { work: 'x', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false })).rejects.toThrow();
  });
  it('a job with a signed extra cannot be deleted; one with only drafts can', async () => {
    await db.loadReadyWorkspace();
    expect(db.canDeleteJob(db.jobs()[0]!.jobKey)).toBe(false);
    const j = await db.saveJob({ name: 'Kitchen' });
    await db.newDraft(j.jobKey, 'add a shelf');
    expect(db.canDeleteJob(j.jobKey)).toBe(true);
    await db.deleteJob(j.jobKey);
    expect(db.openJobs().map((x) => x.name)).toEqual(['Whitfield basement']);
  });
});

describe('review cases on the device store (spec 9.8)', () => {
  const strokes = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];
  const sign = (key: string) => db.sign(key, db.snapshot(key)!, { signerName: 'Dana Whitfield', strokes, aspectMilli: 3000, online: false });
  const signedOne = async () => {
    await db.loadReadyWorkspace();
    const job = db.jobs()[0]!;
    const o = await db.newDraft(job.jobKey, 'move the outlet by the door');
    await db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
    return { job, a: await sign(o.orderKey) };
  };

  it('V59: two replacements of one order: the first wins; the second is kept as a conflict; the job counts one', async () => {
    const { job, a } = await signedOne();
    const before = db.job(job.jobKey)!.rollup!;
    const b = await db.newDraft(job.jobKey, a.ask, a);
    const c = await db.newDraft(job.jobKey, a.ask, a);
    await sign(b.orderKey);
    await sign(c.orderKey);
    expect(db.order(a.orderKey)!.status).toBe('void');
    expect(db.order(a.orderKey)!.replacedBy).toBe(b.orderKey);
    expect(db.order(c.orderKey)!.status).toBe('signed');
    expect(db.journal(c.orderKey)!.state).toBe('conflict');
    expect(await verifyRecord(db.savedRecord(db.order(c.orderKey)!)!)).toBe(true);
    const after = db.job(job.jobKey)!.rollup!;
    expect(after.signedCount).toBe(before.signedCount);
    expect(after.signedTotalCents).toBe(before.signedTotalCents);
  });

  it('V29: a record signed offline is there after a reload of the same store', async () => {
    const store = createMemoryStore();
    db = new Db(store, { now, offsetMinutes: () => -300 });
    await db.load();
    const { a } = await signedOne();
    const again = new Db(store, { now, offsetMinutes: () => -300 });
    await again.load();
    expect(again.order(a.orderKey)!.status).toBe('signed');
    expect(again.journal(a.orderKey)!.state).toBe('local');
    expect(await verifyRecord(again.savedRecord(again.order(a.orderKey)!)!)).toBe(true);
  });

  it('V31: renaming the job and the business after signing leaves the record and its hash unchanged', async () => {
    const { job, a } = await signedOne();
    const hash = a.signature!.recordHash;
    await db.saveJob({ ...db.job(job.jobKey)!, name: 'New name', siteAddress: '1 Other St' });
    const b = db.business()!;
    await db.saveRates({ ...b, businessName: 'Another Name' } as any);
    const now2 = db.order(a.orderKey)!;
    expect(now2.signature!.recordHash).toBe(hash);
    expect(now2.signedCoreJson).toBe(a.signedCoreJson);
    expect(await verifyRecord(db.savedRecord(now2)!)).toBe(true);
  });

  it('V26: a draft answer that arrives after a hand edit is dropped; the hand edit stays', async () => {
    await db.loadReadyWorkspace();
    const o = await db.newDraft(db.jobs()[0]!.jobKey, 'move the outlet by the door');
    const at = o.draftRevision;
    await db.addLine(o.orderKey, { work: 'Hand line', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false });
    const late = { lines: [{ ...db.order(o.orderKey)!.lines[0]!, work: 'Model line' }], dropped: 0, droppedLines: [], leftOut: [], daysAdded: 0, failed: false };
    expect(await db.applyDraft(o.orderKey, at, late, 'ON_DEVICE', null)).toBe(false);
    expect(db.order(o.orderKey)!.lines.map((l) => l.work)).toEqual(['Hand line']);
  });

  it('V27 and V28: the signing snapshot does not change when the note or the rates change after Sign opens', async () => {
    await db.loadReadyWorkspace();
    const o = await db.newDraft(db.jobs()[0]!.jobKey, 'move the outlet by the door');
    await db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
    const snap = db.snapshot(o.orderKey)!;
    const copy = JSON.parse(JSON.stringify(snap));
    await db.setIntro(o.orderKey, 'We will move the outlet.', 'ON_DEVICE');
    const b = db.business()!;
    await db.saveRates({ currency: b.currency, taxLabel: b.taxLabel, taxBp: b.taxBp, markupBp: b.markupBp, tradeRates: { ...b.tradeRates, electrical: 20000 } });
    expect(snap).toEqual(copy);
    const signed = await db.sign(o.orderKey, snap, { signerName: 'Dana Whitfield', strokes, aspectMilli: 3000, online: false });
    expect(signed.totals).toEqual(copy.totals);
    expect(signed.note!.text).toBe(copy.noteText);
  });
});

describe('V54: storage that fails (spec 9.8)', () => {
  const strokes = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];
  it('a failed write is an error and leaves nothing changed in memory; signing keeps the draft and no journal entry', async () => {
    const inner = createMemoryStore();
    let full = false;
    const store = { ...inner, async set(k: string, v: unknown) { if (full) throw new Error('QuotaExceededError'); return inner.set(k, v); } };
    db = new Db(store, { now, offsetMinutes: () => -300 });
    await db.load();
    await db.loadReadyWorkspace();
    const o = await db.newDraft(db.jobs()[0]!.jobKey, 'move the outlet by the door');
    await db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
    const before = db.order(o.orderKey)!;
    const journalBefore = Object.keys(db.state.value.journal).length;
    full = true;
    await expect(db.addLine(o.orderKey, { work: 'Second', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false })).rejects.toThrow();
    expect(db.order(o.orderKey)).toEqual(before);
    await expect(db.sign(o.orderKey, db.snapshot(o.orderKey)!, { signerName: 'Dana Whitfield', strokes, aspectMilli: 3000, online: false })).rejects.toThrow();
    expect(db.order(o.orderKey)!.status).toBe('draft');
    expect(Object.keys(db.state.value.journal)).toHaveLength(journalBefore);
    expect(db.journal(o.orderKey)).toBeUndefined();
  });
});

describe('the local cache could not be read (spec 3.4 and 3.13 Error)', () => {
  it('load does not throw: it sets loadError, and Try again loads once the cache answers', async () => {
    const good = createMemoryStore();
    let broken = true;
    const kv = { ...good, get: async (k: string) => { if (broken) throw new Error('read failed'); return good.get(k); } } as typeof good;
    const d = new Db(kv, { now, offsetMinutes: () => -300 });
    await d.load();
    expect(d.loaded.value).toBe(false);
    expect(d.loadError.value).toBe(true);
    broken = false;
    await d.load();
    expect(d.loaded.value).toBe(true);
    expect(d.loadError.value).toBe(false);
  });
});
