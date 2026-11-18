// Small key value stores: memory (tests), localStorage (small settings) and IndexedDB (photos, private pages).
import type { KeyValueStore } from './interfaces';

const clone = <T>(v: T): T => (v === undefined ? v : structuredClone(v));

export function createMemoryStore(): KeyValueStore {
  const m = new Map<string, unknown>();
  return {
    async get<T>(key: string) { return clone(m.get(key)) as T | undefined; },
    async set(key, value) { m.set(key, clone(value)); },
    async delete(key) { m.delete(key); },
    async keys() { return [...m.keys()]; },
  };
}

export function createLocalStorageStore(prefix: string, storage: Storage = globalThis.localStorage): KeyValueStore {
  const k = (key: string) => `${prefix}:${key}`;
  return {
    async get<T>(key: string) {
      const raw = storage.getItem(k(key));
      if (raw === null) return undefined;
      try {
        return JSON.parse(raw) as T;
      } catch {
        // Damaged (not JSON): keep it as <key>.damaged before anything is written over it, then read as missing.
        if (storage.getItem(`${k(key)}.damaged`) === null) storage.setItem(`${k(key)}.damaged`, raw);
        return undefined;
      }
    },
    async set(key, value) { storage.setItem(k(key), JSON.stringify(value)); },
    async delete(key) { storage.removeItem(k(key)); },
    async keys() {
      const out: string[] = [];
      for (let i = 0; i < storage.length; i++) {
        const name = storage.key(i);
        if (name && name.startsWith(`${prefix}:`)) out.push(name.slice(prefix.length + 1));
      }
      return out;
    },
  };
}

export function createIdbStore(dbName: string, storeName: string, idb: IDBFactory = globalThis.indexedDB): KeyValueStore {
  let dbp: Promise<IDBDatabase> | null = null;
  const open = () =>
    (dbp ??= new Promise<IDBDatabase>((resolve, reject) => {
      const req = idb.open(dbName, 1);
      req.onupgradeneeded = () => { if (!req.result.objectStoreNames.contains(storeName)) req.result.createObjectStore(storeName); };
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    }));
  const run = async <T>(mode: IDBTransactionMode, fn: (s: IDBObjectStore) => IDBRequest<T>): Promise<T> => {
    const db = await open();
    return new Promise<T>((resolve, reject) => {
      const req = fn(db.transaction(storeName, mode).objectStore(storeName));
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
  };
  return {
    async get<T>(key: string) { return (await run('readonly', (s) => s.get(key))) as T | undefined; },
    async set(key, value) { await run('readwrite', (s) => s.put(value, key)); },
    async delete(key) { await run('readwrite', (s) => s.delete(key)); },
    async keys() { return (await run('readonly', (s) => s.getAllKeys())).map(String); },
  };
}
