// Every platform's sync writes go through firestore.rules. Part 1 records what the web sync (src/app/sync.ts) sends to
// Firestore, one record of every kind, and checks it against shared/fixtures/sync-payloads/web.json (write it with
// UPDATE_SYNC_PAYLOADS=1). Part 2 replays every saved file (web and Android from the PC, ios.json from the Mac) in
// order on the emulator as a signed in user; every write must be allowed. Run with `npm run rules` at the repo root.
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { initializeTestEnvironment, type RulesTestEnvironment } from '@firebase/rules-unit-testing';
import * as F from 'firebase/firestore';
import type { User } from 'firebase/auth';
import { createMemoryStore } from '../../kit/store';
import { Db } from '../../src/app/db';
import { createSync } from '../../src/app/sync';
import { replaySyncPayloads, refusals, syncPayloadsFile, type FirestoreFns, type SyncOp, type SyncPayloads } from '../../kit/testing';

// Each write the app makes, at the moment it makes it (the SDK sends writes in call order).
const rec = vi.hoisted(() => ({ on: false, writes: [] as { path: string; op: string; data?: unknown }[] }));
vi.mock('firebase/firestore', async (orig) => {
  const m = await orig<typeof import('firebase/firestore')>();
  const log = (path: string, op: string, data?: unknown) => { if (rec.on) rec.writes.push({ path, op, ...(data === undefined ? {} : { data }) }); };
  return {
    ...m,
    setDoc: (r: any, d: any, o?: any) => { log(r.path, o?.merge ? 'merge' : 'set', d); return (m.setDoc as any)(r, d, o); },
    updateDoc: (r: any, d: any) => { log(r.path, 'update', d); return (m.updateDoc as any)(r, d); },
    deleteDoc: (r: any) => { log(r.path, 'delete'); return m.deleteDoc(r); },
    writeBatch: (fs: any) => {
      const b = m.writeBatch(fs);
      const set = b.set.bind(b), update = b.update.bind(b), del = b.delete.bind(b);
      return Object.assign(b, {
        set: (r: any, d: any, o?: any) => { log(r.path, o?.merge ? 'merge' : 'set', d); return set(r, d, o); },
        update: (r: any, d: any) => { log(r.path, 'update', d); return (update as any)(r, d); },
        delete: (r: any) => { log(r.path, 'delete'); return del(r); },
      });
    },
  };
});

const now = () => new Date(Date.UTC(2026, 10, 17, 19, 14, 9));
const STROKES = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];
const dir = new URL('../../../shared/fixtures/sync-payloads/', import.meta.url);
const fns = F as unknown as FirestoreFns;
const UID = 'uid-test';
let env: RulesTestEnvironment;

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: 'demo-signed-first',
    firestore: { host: '127.0.0.1', port: 8082, rules: readFileSync(new URL('../../../firestore.rules', import.meta.url), 'utf8') },
  });
});
afterAll(async () => { await env?.cleanup(); });

function kind(path: string): string {
  const rest = path.slice(`users/${UID}/`.length);
  if (rest.startsWith('config/')) return rest.slice('config/'.length);
  if (rest.startsWith('priceBook/')) return 'price-item';
  return rest.includes('/orders/') ? 'order' : rest.split('/')[0] === 'jobs' ? 'job' : rest.split('/')[0]!;
}

describe('sync payloads pass the real rules', () => {
  it('web: the saved file is what the web sync writes now', async () => {
    await env.clearFirestore();
    const fs = env.authenticatedContext(UID).firestore() as unknown as F.Firestore;
    const kv = createMemoryStore();
    const db = new Db(kv, { now, offsetMinutes: () => -300 });
    const errors: string[] = [];
    const user = { uid: UID, delete: async () => {} } as unknown as User;
    const sync = createSync({ fs, user: () => user, db, kv, onError: (w, e) => errors.push(`${w}: ${(e as Error)?.message ?? JSON.stringify(e)}`), clearLocal: async () => {} });
    const settle = async () => { await sync.idle(); await F.waitForPendingWrites(fs); await sync.idle(); };
    rec.writes = [];
    rec.on = true;
    // Record keys (db.ts key20) come from crypto.getRandomValues: a fixed stream makes the file the same on every run.
    let seed = 1;
    const fill = vi.spyOn(globalThis.crypto, 'getRandomValues').mockImplementation(((a: ArrayBufferView) => {
      const b = new Uint8Array(a.buffer, a.byteOffset, a.byteLength);
      for (let i = 0; i < b.length; i++) { seed = (seed * 1103515245 + 12345) >>> 0; b[i] = seed >>> 16; }
      return a;
    }) as typeof crypto.getRandomValues);
    try {
      // The ready workspace (business, price book, a job, its orders; the signed one with the server stamp) and a clause.
      await db.loadReadyWorkspace();
      await db.setClause({ text: 'All changes must be in writing and signed before work starts.' });
      await sync.start();
      await settle();
      // A draft, its edits, a reader, the approval and the signature.
      const job = db.openJobs()[0]!;
      const o = await db.newDraft(job.jobKey, 'move the outlet by the door');
      await db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
      await db.setDays(o.orderKey, 1);
      await db.setSecondReader(o.orderKey, { status: 'agrees', forRevision: db.order(o.orderKey)!.draftRevision });
      await db.approveDetails(o.orderKey);
      await settle();
      await db.sign(o.orderKey, db.snapshot(o.orderKey)!, { signerName: 'Dana Whitfield', strokes: STROKES, aspectMilli: 3000, online: true });
      await settle();
      // A signed order voided: only its void fields go up.
      await db.voidOrder(o.orderKey, 'Owner changed their mind');
      await settle();
      // Delete my data: the marker first, then every record.
      await sync.erase();
    } finally {
      fill.mockRestore();
      rec.on = false;
      sync.stop();
    }
    expect(errors).toEqual([]);
    const writes = rec.writes.map((w) => ({ kind: kind(w.path), path: w.path, op: w.op as SyncOp, data: w.data }));
    expect(new Set(writes.map((w) => w.kind))).toEqual(new Set(['business', 'clause', 'price-item', 'job', 'order', 'erase']));
    expect(writes.some((w) => w.kind === 'order' && w.op === 'update')).toBe(true);

    const text = syncPayloadsFile('signed-first', 'web', writes, UID, fns);
    const saved = new URL('web.json', dir);
    if (process.env.UPDATE_SYNC_PAYLOADS === '1') {
      mkdirSync(dirname(saved.pathname.replace(/^\/([A-Za-z]:)/, '$1')), { recursive: true });
      writeFileSync(saved, text);
    }
    expect(existsSync(saved), `${saved.pathname} does not exist. Run once with UPDATE_SYNC_PAYLOADS=1.`).toBe(true);
    expect(readFileSync(saved, 'utf8').replace(/\r\n/g, '\n'), 'run with UPDATE_SYNC_PAYLOADS=1, check the replay, and commit').toBe(text);
  });

  for (const platform of ['web', 'android', 'ios'] as const) {
    it.skipIf(!existsSync(new URL(`${platform}.json`, dir)))(`${platform}: every saved write is allowed${platform === 'ios' ? ' (ios.json comes from the Mac)' : ''}`, async () => {
      const p: SyncPayloads = JSON.parse(readFileSync(new URL(`${platform}.json`, dir), 'utf8'));
      expect(p.app).toBe('signed-first');
      expect(p.platform).toBe(platform);
      await env.clearFirestore();
      const uid = `${platform}-user`;
      const db = env.authenticatedContext(uid).firestore();
      const r = await replaySyncPayloads(p, { db, uid, fs: fns });
      expect(refusals(r)).toEqual([]);
      expect(r.length).toBe(p.writes.length);
    });
  }

  it('the old Android Delete my data marker, with startedAt from the phone clock, is refused (found 18 Nov)', async () => {
    const p: SyncPayloads = JSON.parse(readFileSync(new URL('android.json', dir), 'utf8'));
    // As CoreActs.deleteMyData before markErase: startedAt = now() went up as a Timestamp, the rules want request.time.
    const old: SyncPayloads = { ...p, writes: p.writes.map((w) => w.kind === 'erase' ? { ...w, data: { ...w.data, startedAt: { $timestamp: '2026-11-17T20:00:00.005Z' } } } : w) };
    await env.clearFirestore();
    const r = await replaySyncPayloads(old, { db: env.authenticatedContext('old-android').firestore(), uid: 'old-android', fs: fns });
    // The marker is refused first; with no marker the rules then refuse the signed order deletes and their job too.
    const refused = r.filter((x) => !x.ok).map((x) => x.write.kind);
    expect(refused[0]).toBe('erase');
    expect(refused.slice(1).every((k) => k === 'order' || k === 'job')).toBe(true);
  });

  it('android must exist: its file comes from the Android unit test', () => {
    expect(existsSync(new URL('android.json', dir)), 'run SyncPayloadsTest in android with UPDATE_SYNC_PAYLOADS=1').toBe(true);
  });
});
