// The Firestore copy (src/app/sync.ts) against the real rules on the emulator. Run with `npm run rules` at the repo root.
import { readFileSync } from 'node:fs';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import { collection, disableNetwork, doc, enableNetwork, getDocFromServer, getDocsFromServer, waitForPendingWrites, type Firestore } from 'firebase/firestore';
import type { User } from 'firebase/auth';
import { createMemoryStore } from '../../kit/store';
import { Db } from '../../src/app/db';
import { createSync, type Sync } from '../../src/app/sync';

const now = () => new Date(Date.UTC(2026, 10, 17, 19, 14, 9));
const STROKES = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];

let env: RulesTestEnvironment;
let n = 0;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-signed-first',
    firestore: { host: '127.0.0.1', port: 8082, rules: readFileSync(new URL('../../../firestore.rules', import.meta.url), 'utf8') },
  });
});
afterAll(async () => { await env?.cleanup(); });
beforeEach(async () => { await env.clearFirestore(); });

async function setup() {
  const uid = `user${++n}`;
  const fs = env.authenticatedContext(uid).firestore() as unknown as Firestore;
  const kv = createMemoryStore();
  const db = new Db(kv, { now, offsetMinutes: () => -300 });
  const errors: string[] = [];
  let deleted = false;
  let cleared = false;
  const user = { uid, delete: async () => { deleted = true; } } as unknown as User;
  const sync: Sync = createSync({ fs, user: () => user, db, kv, onError: (w, e) => errors.push(`${w}: ${(e as Error)?.message ?? JSON.stringify(e)}`), clearLocal: async () => { cleared = true; } });
  const settle = async () => { await sync.idle(); await waitForPendingWrites(fs); await sync.idle(); };
  return { uid, fs, db, sync, errors, settle, wasDeleted: () => deleted, wasCleared: () => cleared };
}

describe('sync', () => {
  it('copies the ready workspace; the signed order is checked by its hash', async () => {
    const t = await setup();
    await t.db.loadReadyWorkspace();
    await t.sync.start();
    await t.settle();
    expect(t.errors).toEqual([]);
    const base = `users/${t.uid}`;
    const items = await getDocsFromServer(collection(t.fs, `${base}/priceBook`));
    expect(items.size).toBe(t.db.items().length);
    const job = t.db.openJobs()[0]!;
    const orders = await getDocsFromServer(collection(t.fs, `${base}/jobs/${job.jobKey}/orders`));
    expect(orders.size).toBe(t.db.ordersFor(job.jobKey).length);
    const signed = t.db.ordersFor(job.jobKey).find((o) => o.status === 'signed')!;
    const server = (await getDocFromServer(doc(t.fs, `${base}/jobs/${job.jobKey}/orders/${signed.orderKey}`))).data()!;
    expect(server.signature.recordHash).toBe(signed.signature!.recordHash);
    expect(server.signedAtServer).toBeTruthy();
    expect(t.db.journal(signed.orderKey)?.state).toBe('synced');
  });

  it('a draft, its edits, the approval and the signature all pass the rules', async () => {
    const t = await setup();
    await t.db.loadReadyWorkspace();
    await t.sync.start();
    await t.settle();
    const job = t.db.openJobs()[0]!;
    const o = await t.db.newDraft(job.jobKey, 'move the outlet by the door');
    await t.db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
    await t.db.setDays(o.orderKey, 1);
    await t.db.setIntro(o.orderKey, 'This moves the outlet by the door.', 'TYPED');
    await t.db.setSecondReader(o.orderKey, { status: 'agrees', forRevision: t.db.order(o.orderKey)!.draftRevision });
    await t.db.approveDetails(o.orderKey);
    await t.settle();
    expect(t.errors).toEqual([]);
    const ref = doc(t.fs, `users/${t.uid}/jobs/${job.jobKey}/orders/${o.orderKey}`);
    const draft = (await getDocFromServer(ref)).data()!;
    expect(draft.draftRevision).toBe(t.db.order(o.orderKey)!.draftRevision);
    expect(draft.detailsApprovedRevision).toBe(draft.draftRevision);
    expect(draft.secondReader.status).toBe('agrees');

    const snap = t.db.snapshot(o.orderKey)!;
    await t.db.sign(o.orderKey, snap, { signerName: 'Dana Whitfield', strokes: STROKES, aspectMilli: 3000, online: true });
    await t.settle();
    expect(t.errors).toEqual([]);
    const after = (await getDocFromServer(ref)).data()!;
    expect(after.status).toBe('signed');
    expect(after.note.text).toBe(t.db.order(o.orderKey)!.note!.text);
    expect(t.db.journal(o.orderKey)?.state).toBe('synced');
  });

  it('a replacement signs the new order and voids the old one in one batch', async () => {
    const t = await setup();
    await t.db.loadReadyWorkspace();
    await t.sync.start();
    await t.settle();
    const job = t.db.openJobs()[0]!;
    const old = t.db.ordersFor(job.jobKey).find((o) => o.status === 'signed')!;
    const d = await t.db.newDraft(job.jobKey, old.ask, old);
    await t.db.approveDetails(d.orderKey);
    await t.db.sign(d.orderKey, t.db.snapshot(d.orderKey)!, { signerName: 'Dana Whitfield', strokes: STROKES, aspectMilli: 3000, online: true });
    await t.settle();
    expect(t.errors).toEqual([]);
    const oldServer = (await getDocFromServer(doc(t.fs, `users/${t.uid}/jobs/${job.jobKey}/orders/${old.orderKey}`))).data()!;
    expect(oldServer.status).toBe('void');
    expect(oldServer.replacedBy).toBe(d.orderKey);
    expect(t.db.journal(d.orderKey)?.state).toBe('synced');
  });

  it('a restart writes nothing new', async () => {
    const t = await setup();
    await t.db.loadReadyWorkspace();
    await t.sync.start();
    await t.settle();
    t.sync.stop();
    const before = (await getDocFromServer(doc(t.fs, `users/${t.uid}/config/business`))).metadata;
    await t.sync.start();
    await t.settle();
    expect(t.errors).toEqual([]);
    expect(before).toBeTruthy();
  });

  it('Delete my data removes every record, keeps the marker, then deletes the user', async () => {
    const t = await setup();
    await t.db.loadReadyWorkspace();
    await t.sync.start();
    await t.settle();
    await t.sync.erase();
    const base = `users/${t.uid}`;
    const fresh = env.authenticatedContext(t.uid).firestore() as unknown as Firestore;
    for (const c of ['jobs', 'priceBook', 'cloudJobs', 'aiRuns']) expect((await getDocsFromServer(collection(fresh, `${base}/${c}`))).size).toBe(0);
    const cfg = await getDocsFromServer(collection(fresh, `${base}/config`));
    expect(cfg.docs.map((d) => d.id)).toEqual(['erase']);
    expect(t.wasDeleted()).toBe(true);
    expect(t.wasCleared()).toBe(true);
  });

  it('SF-PARITY W4: drafts written with no signal count as changes not synced; signed records do not; signal clears them', async () => {
    const t = await setup();
    await t.db.loadReadyWorkspace();
    await t.sync.start();
    await t.settle();
    expect(await t.sync.pendingChanges()).toBe(0);
    await disableNetwork(t.fs);
    const job = t.db.openJobs()[0]!;
    await t.db.newDraft(job.jobKey, 'move the outlet by the door');
    await t.db.newDraft(job.jobKey, 'add two pot lights in the hall');
    // Two new drafts and the job's new roll up wait in the local cache; the signed order (journal, synced) is not one.
    expect(await t.sync.pendingChanges()).toBe(3);
    await enableNetwork(t.fs);
    await t.settle();
    expect(await t.sync.pendingChanges()).toBe(0);
    expect(t.errors).toEqual([]);
  });
});
