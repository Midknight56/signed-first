// Hybrid ledger: one row per model call or plain code answer; counts per feature and side.
import { newId } from './ids';
import type { KeyValueStore, Ledger, LedgerRow, LedgerStore } from './interfaces';
import type { Job, LedgerCounts, LedgerEntry } from './types';

const empty = (): LedgerCounts => ({ device: 0, cloud: 0, app: 0, waiting: 0, rejected: 0 });

export function createLedger(o: { store: LedgerStore; now?: () => number }): Ledger {
  const now = o.now ?? Date.now;
  return {
    async record(row: LedgerRow) {
      const at = row.at ?? now();
      const entry: LedgerEntry = { ...row, id: newId(at), at };
      await o.store.add(entry);
      return entry;
    },
    async counts(jobs: Job[] = []) {
      const out: Record<string, LedgerCounts> = {};
      const get = (f: string) => (out[f] ??= empty());
      for (const e of await o.store.list()) {
        const c = get(e.feature);
        // A failed check counts as rejected. A failed call (429, offline) is kept in the list but not counted.
        if (e.ok) c[e.source]++;
        else if (e.rejectReason) c.rejected++;
      }
      for (const j of jobs) {
        if (j.status === 'waiting' || j.status === 'running' || j.status === 'waiting_quota') get(j.feature).waiting++;
      }
      return out;
    },
    async bytesUp() {
      return (await o.store.list()).reduce((n, e) => n + e.bytesUp, 0);
    },
    list: (limit) => o.store.list(limit),
  };
}

export function createMemoryLedgerStore(): LedgerStore {
  let rows: LedgerEntry[] = [];
  return {
    async add(e) { rows = [e, ...rows]; },
    async list(limit) { return limit === undefined ? rows.slice() : rows.slice(0, limit); },
    async clear() { rows = []; },
  };
}

/** Device only ledger kept in a key value store (newest first, capped). */
export function createKvLedgerStore(kv: KeyValueStore, cap = 2000): LedgerStore {
  const KEY = 'ledger_rows';
  return {
    async add(e) {
      const rows = (await kv.get<LedgerEntry[]>(KEY)) ?? [];
      await kv.set(KEY, [e, ...rows].slice(0, cap));
    },
    async list(limit) {
      const rows = (await kv.get<LedgerEntry[]>(KEY)) ?? [];
      return limit === undefined ? rows : rows.slice(0, limit);
    },
    async clear() { await kv.delete(KEY); },
  };
}
