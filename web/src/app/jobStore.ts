// The cloud queue's jobs in the saved key value store (IndexedDB in the app), so a reload or a closed tab keeps every
// queued job and its yes (spec 16 C2, kit INTERFACE JobStore). The private payloads already live in the same store.
import type { JobStore, KeyValueStore } from '../../kit/interfaces';
import type { Job } from '../../kit/types';

const PREFIX = 'queue_job:';

export function createKvJobStore(kv: KeyValueStore): JobStore {
  const subs = new Set<(jobs: Job[]) => void>();
  const key = (id: string) => PREFIX + id;
  const list = async (): Promise<Job[]> => {
    const out: Job[] = [];
    for (const k of await kv.keys()) {
      if (!k.startsWith(PREFIX)) continue;
      const j = await kv.get<Job>(k);
      if (j) out.push(j);
    }
    return out.sort((a, b) => a.createdAt - b.createdAt);
  };
  const emit = async () => { const l = await list(); subs.forEach((cb) => cb(l)); };
  return {
    async add(job) { await kv.set(key(job.id), job); await emit(); },
    async get(id) { return kv.get<Job>(key(id)); },
    list,
    async claim(id, deviceId, now, leaseMs) {
      const j = await kv.get<Job>(key(id));
      if (!j) return null;
      const free = ((j.status === 'waiting' || j.status === 'waiting_quota') && (j.nextTryAt === null || j.nextTryAt <= now))
        || (j.status === 'running' && (j.claimUntil ?? 0) < now);
      if (!free) return null;
      const next: Job = { ...j, status: 'running', claimedBy: deviceId, claimUntil: now + leaseMs, updatedAt: now };
      await kv.set(key(id), next);
      await emit();
      return next;
    },
    async update(id, patch) {
      const j = await kv.get<Job>(key(id));
      if (!j) return;
      await kv.set(key(id), { ...j, ...patch });
      await emit();
    },
    subscribe(cb) { subs.add(cb); void list().then(cb); return () => { subs.delete(cb); }; },
    // Delete my data: the jobs this device holds (they carry the exact words that would go up).
    async clearLocal() {
      for (const k of await kv.keys()) if (k.startsWith(PREFIX)) await kv.delete(k);
      await emit();
    },
  };
}
