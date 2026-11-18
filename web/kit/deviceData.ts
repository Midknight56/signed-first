// "Delete my data" on this device: empties every store the kit owns. The cloud copy is the app's to delete.
import type { JobStore, KeyValueStore, LedgerStore } from './interfaces';

/** A cache the kit keeps on the device for a cloud service. Kit.clearLocalCache clears Firestore's offline cache. */
export interface LocalCache {
  clearLocalCache(): Promise<void>;
}

/**
 * Empties each key value store (payload log, byte totals, "do not ask" ticks, the device id, every ".damaged"
 * copy), the ledger, the queue's jobs held on this device, and the Firestore offline cache. Every step runs even when
 * one fails; then the first failure is thrown. After it, reload the page: Firestore is stopped and the kit's objects
 * in memory still hold what they read before.
 */
export async function deleteDeviceData(o: {
  stores: KeyValueStore[];
  ledger?: LedgerStore;
  jobs?: JobStore;
  cache?: LocalCache;
}): Promise<void> {
  const failures: unknown[] = [];
  const step = async (fn: () => Promise<unknown> | undefined) => {
    try { await fn(); } catch (e) { failures.push(e); }
  };
  await step(() => o.jobs?.clearLocal?.());
  await step(() => o.ledger?.clear());
  for (const s of o.stores) {
    await step(async () => { for (const k of await s.keys()) await s.delete(k); });
  }
  await step(() => o.cache?.clearLocalCache());
  if (failures.length) throw failures[0];
}
