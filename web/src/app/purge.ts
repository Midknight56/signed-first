// Spec 4.8 Delete my data, last device step. The Firestore cache (every synced record) and the sign in live in their
// own IndexedDB databases, held open while the page runs. So the delete asks for a purge and reloads; the next start
// deletes every IndexedDB database of this site before anything opens one, then forgets the ask.
const ASK = 'sf.purge';

export function askPurge(storage: Storage = globalThis.localStorage): void {
  storage.setItem(ASK, '1');
}

export async function purgeIfAsked(idb: IDBFactory = globalThis.indexedDB, storage: Storage = globalThis.localStorage): Promise<void> {
  if (storage.getItem(ASK) !== '1') return;
  const names = (await idb.databases()).map((d) => d.name).filter((n): n is string => !!n);
  for (const n of names) {
    await new Promise<void>((res) => {
      const r = idb.deleteDatabase(n);
      r.onsuccess = r.onerror = r.onblocked = () => res();
    });
  }
  storage.clear();
}
