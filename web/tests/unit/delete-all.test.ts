// Spec 4.8 Delete my data: after the device step nothing the app owns is left on this device. Every key in the app's
// store goes (the preview log of words sent to the cloud, the ledger, left out counts, sync links, the device id), and
// on the next start every other IndexedDB database of this site goes too (the Firestore cache of synced records and
// the sign in), before any of them is opened again.
import { describe, it, expect } from 'vitest';
import { IDBFactory } from 'fake-indexeddb';
import { createIdbStore } from '../../kit/store';
import { Db } from '../../src/app/db';
import { purgeIfAsked, askPurge } from '../../src/app/purge';

function memStorage(): Storage {
  const m = new Map<string, string>();
  return {
    get length() { return m.size; },
    clear: () => m.clear(),
    getItem: (k) => m.get(k) ?? null,
    key: (i) => [...m.keys()][i] ?? null,
    removeItem: (k) => { m.delete(k); },
    setItem: (k, v) => { m.set(k, String(v)); },
  };
}

async function openDb(idb: IDBFactory, name: string) {
  await new Promise<void>((res, rej) => {
    const r = idb.open(name, 1);
    r.onupgradeneeded = () => r.result.createObjectStore('s');
    r.onsuccess = () => { r.result.close(); res(); };
    r.onerror = () => rej(r.error);
  });
}

describe('Delete my data leaves nothing on the device (spec 4.8)', () => {
  it('the wipe removes every key in the store, not only the workspace keys', async () => {
    const idb = new IDBFactory();
    const kv = createIdbStore('signed-first', 'kv', idb);
    const db = new Db(kv);
    await db.load();
    await db.loadReadyWorkspace();
    for (const [k, v] of [['preview_log', [{ words: 'add two pot lights' }]], ['preview_totals', { scope_draft: 1 }], ['preview_dont_ask', ['scope_draft']], ['left_out', 2], ['sync_jobs', { o1: 'j1' }], ['device_id', 'abc'], ['ledger_rows', [{ feature: 'scope_draft' }]]] as const) {
      await kv.set(k, v);
    }
    expect((await kv.keys()).length).toBeGreaterThan(7);
    await db.wipe();
    expect(await kv.keys()).toEqual([]);
  });

  it('the next start deletes only the databases of this app (its store and the Firestore cache of its project), once', async () => {
    const idb = new IDBFactory();
    const storage = memStorage();
    const mine = ['signed-first', 'firestore/[DEFAULT]/sf-proj/main'];
    const others = ['firestore/[DEFAULT]/other-proj/main', 'firebaseLocalStorageDb', 'another-app'];
    for (const n of [...mine, ...others]) await openDb(idb, n);
    storage.setItem('firestore_clients_[DEFAULT]_sf-proj_1', 'x');
    storage.setItem('another-app.key', 'keep');
    await purgeIfAsked('sf-proj', idb, storage);
    expect((await idb.databases()).length).toBe(5);
    askPurge(storage);
    await purgeIfAsked('sf-proj', idb, storage);
    expect((await idb.databases()).map((d) => d.name).sort()).toEqual([...others].sort());
    expect(storage.getItem('firestore_clients_[DEFAULT]_sf-proj_1')).toBeNull();
    expect(storage.getItem('another-app.key')).toBe('keep');
    expect(storage.getItem('sf.purge')).toBeNull();
  });
});
