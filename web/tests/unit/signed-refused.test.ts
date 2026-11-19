// V30 (spec 9.8 line 3291): the server refuses the signed batch. The journal entry is kept as a conflict, the signed
// order stays signed on this device, the record says "The cloud copy needs review." (sign.tsx syncLine), and the entry is
// never marked synced, even when the journal is flushed again. Android: JourneyTest B15.
import { it, expect, vi } from 'vitest';

const s = vi.hoisted(() => ({ commits: 0 }));

vi.mock('firebase/firestore', () => {
  const ref = (...parts: unknown[]) => ({ path: parts.filter((p) => typeof p === 'string').join('/') });
  return {
    collection: ref, doc: ref, query: ref, limit: () => ({}), serverTimestamp: () => ({ server: true }),
    getDocFromCache: async () => ({ exists: () => false, data: () => undefined }),
    getDocFromServer: async () => ({ exists: () => false, data: () => undefined }),
    getDocsFromServer: async () => ({ docs: [] }),
    setDoc: async () => {}, updateDoc: async () => {}, deleteDoc: async () => {}, terminate: async () => {}, clearIndexedDbPersistence: async () => {},
    // The rules refuse the signed write.
    writeBatch: () => ({
      set() {}, update() {}, delete() {},
      commit: async () => { s.commits++; throw Object.assign(new Error('Missing or insufficient permissions.'), { code: 'permission-denied' }); },
    }),
  };
});

it('V30: a refused signed batch keeps the journal as a conflict, never synced, and the order stays signed', async () => {
  (globalThis as { location?: unknown }).location = { search: '?fake=1&seed=ready&net=0', hash: '' };
  const { makeWorld } = await import('../../src/app/world');
  const { createSync } = await import('../../src/app/sync');
  const en = (await import('../../../shared/strings/en.json')).default as Record<string, string>;
  const w = await makeWorld();
  const job = w.db.jobs()[0]!;
  const o = await w.db.newDraft(job.jobKey, 'move the outlet by the door');
  await w.db.addLine(o.orderKey, { work: 'Move the outlet', trade: 'electrical', qtyMilli: 1000, unit: 'each', credit: false, taskItemId: 't-outlet-move' });
  const strokes = [{ p: [0, 0, 0, 60, 40, 10, 120, 0, 20, 180, 40, 30, 240, 0, 40, 300, 40, 50, 360, 0, 60, 420, 40, 70] }];
  const signedOrder = await w.db.sign(o.orderKey, w.db.snapshot(o.orderKey)!, { signerName: 'Dana Whitfield', strokes, aspectMilli: 3000, online: false });
  const signed = signedOrder.orderKey;
  expect(w.db.journal(signed)!.state).toBe('local');

  const states: string[] = [];
  const off = w.db.onChange(() => { const j = w.db.journal(signed); if (j) states.push(j.state); });
  const sync = createSync({ fs: {} as never, user: () => ({ uid: 'u1' }) as never, db: w.db, kv: w.kv });
  await sync.flushJournal();
  const firstRound = s.commits;
  await sync.flushJournal();
  off();

  // One try per signed entry (the seed holds a signed order too); a refused entry is not sent again.
  expect(firstRound).toBe(Object.keys(w.db.state.value.journal).length);
  expect(s.commits).toBe(firstRound);
  expect(Object.values(w.db.state.value.journal).every((j) => j.state === 'conflict')).toBe(true);
  expect(w.db.journal(signed)!.state).toBe('conflict');
  expect(states).not.toContain('synced');
  expect(w.db.order(signed)!.status).toBe('signed');
  expect(en['signed.conflict']).toBe('Saved on this device. The cloud copy needs review.');
});
