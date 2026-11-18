// Spec 4.8 step 5: "terminate the Firestore client, clear its local cache" after Delete my data (and after "Remove
// local copy and sign out", spec 3.19). That cache is held open while the page runs, so the delete asks for a purge and
// reloads; the next start deletes only this app's own databases before anything opens one: the app store and this
// Firebase project's Firestore cache. Nothing else on the site is touched (another app, another project).
const ASK = 'sf.purge';

export function askPurge(storage: Storage = globalThis.localStorage): void {
  storage.setItem(ASK, '1');
}

/** This app's own IndexedDB databases: the app store and the Firestore cache of [projectId]. */
export function ownDatabase(name: string, projectId: string): boolean {
  return name === 'signed-first' || (projectId !== '' && name.startsWith(`firestore/[DEFAULT]/${projectId}/`));
}

export async function purgeIfAsked(projectId: string, idb: IDBFactory = globalThis.indexedDB, storage: Storage = globalThis.localStorage): Promise<void> {
  if (storage.getItem(ASK) !== '1') return;
  const names = (await idb.databases()).map((d) => d.name).filter((n): n is string => !!n && ownDatabase(n, projectId));
  for (const n of names) {
    await new Promise<void>((res) => {
      const r = idb.deleteDatabase(n);
      r.onsuccess = r.onerror = r.onblocked = () => res();
    });
  }
  // The Firestore client's own small keys for this project (tab and client ids), then the ask itself.
  for (let i = storage.length - 1; i >= 0; i--) {
    const k = storage.key(i);
    if (k && k.startsWith('firestore_') && projectId !== '' && k.includes(projectId)) storage.removeItem(k);
  }
  storage.removeItem(ASK);
}
