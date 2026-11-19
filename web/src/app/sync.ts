// The Firestore copy of the device records (spec 4.2, 6.8 steps 7 to 9, 4.8). Real build only.
// Each local change is written at once, one at a time and in order; Firestore keeps the write in its offline cache
// until there is signal. Before a write the record is compared with the cached copy, so a restart writes nothing new.
import {
  collection, deleteDoc, doc, getDocFromCache, getDocFromServer, getDocsFromServer, limit, query, serverTimestamp,
  setDoc, terminate, clearIndexedDbPersistence, updateDoc, writeBatch, type DocumentReference, type Firestore,
} from 'firebase/firestore';
import type { User } from 'firebase/auth';
import type { KeyValueStore } from '../../kit/interfaces';
import type { Db, Order, JournalEntry } from './db';

const READER_KEYS = ['secondReader', 'clauseCheck', 'updatedAt'];
const APPROVAL_KEYS = ['detailsApprovedRevision', 'updatedAt'];
const SKIP_COMPARE = new Set(['signedAtServer']);

/** Plain JSON: no undefined values (Firestore refuses them) and no device only fields. */
function plain<T>(v: T, drop: string[] = []): Record<string, unknown> {
  const o = JSON.parse(JSON.stringify(v)) as Record<string, unknown>;
  for (const k of drop) delete o[k];
  return o;
}

function stable(v: unknown): string {
  if (Array.isArray(v)) return `[${v.map(stable).join(',')}]`;
  if (v && typeof v === 'object') {
    return `{${Object.keys(v as object).filter((k) => !SKIP_COMPARE.has(k)).sort().map((k) => `${JSON.stringify(k)}:${stable((v as Record<string, unknown>)[k])}`).join(',')}}`;
  }
  return JSON.stringify(v ?? null);
}

function changedKeys(a: Record<string, unknown>, b: Record<string, unknown>): string[] {
  const keys = new Set([...Object.keys(a), ...Object.keys(b)].filter((k) => !SKIP_COMPARE.has(k)));
  return [...keys].filter((k) => stable(a[k]) !== stable(b[k]));
}

const only = (keys: string[], allowed: string[]) => keys.length > 0 && keys.every((k) => allowed.includes(k));

export interface Sync {
  start(): Promise<void>;
  stop(): void;
  flushJournal(): Promise<void>;
  erase(): Promise<void>;
  /** Resolves when every queued change has been handed to Firestore. */
  idle(): Promise<void>;
  /**
   * Spec 3.19 (SF-PARITY W4): the records other than signed ones that Firestore still holds as pending writes in its
   * local cache (drafts, jobs, price book, business, clause). Signed and void orders are counted by the journal.
   */
  pendingChanges(): Promise<number>;
}

export function createSync(o: {
  fs: Firestore;
  user: () => User | null;
  db: Db;
  kv: KeyValueStore;
  onError?: (where: string, e: unknown) => void;
  /** Step 5 of 4.8: closes Firestore and clears its offline cache. Tests pass their own. */
  clearLocal?: () => Promise<void>;
}): Sync {
  const { fs, db, kv } = o;
  let chain: Promise<void> = Promise.resolve();
  let off: (() => void) | null = null;
  let jobOf: Record<string, string> = {};
  const err = (where: string) => (e: unknown) => o.onError?.(where, e);
  const uid = () => o.user()?.uid ?? null;
  const ref = (path: string): DocumentReference => doc(fs, `users/${uid()}/${path}`);
  const orderRef = (jobKey: string, orderKey: string) => ref(`jobs/${jobKey}/orders/${orderKey}`);
  const enqueue = (where: string, fn: () => Promise<void>) => { chain = chain.then(fn).catch(err(where)); return chain; };

  async function cached(r: DocumentReference): Promise<Record<string, unknown> | null> {
    try {
      const s = await getDocFromCache(r);
      return s.exists() ? (s.data() as Record<string, unknown>) : null;
    } catch {
      return null;
    }
  }

  /** Writes a record whose rules check only its shape, when it differs from the cached copy. */
  async function put(r: DocumentReference, data: Record<string, unknown>): Promise<void> {
    const c = await cached(r);
    if (c && changedKeys(c, data).length === 0) return;
    void setDoc(r, data).catch(err(`write ${r.path}`));
  }

  async function writeOrder(snap: Order | undefined, orderKey: string): Promise<void> {
    if (!snap) {
      const jobKey = jobOf[orderKey];
      if (jobKey) void deleteDoc(orderRef(jobKey, orderKey)).catch(err('delete draft'));
      delete jobOf[orderKey];
      await kv.set('sync_jobs', jobOf);
      return;
    }
    if (jobOf[orderKey] !== snap.jobKey) { jobOf[orderKey] = snap.jobKey; await kv.set('sync_jobs', jobOf); }
    const r = orderRef(snap.jobKey, orderKey);
    const data = plain(snap, ['_runs']);
    const c = await cached(r);
    if (snap.status === 'signed' || snap.status === 'void') {
      // Signing, replacing and voiding go through the journal. After that only the readers' results may change.
      const j = db.journal(orderKey);
      if (c && c.status === snap.status && j?.state === 'synced') {
        const keys = changedKeys(c, data);
        if (snap.status === 'signed' && only(keys, READER_KEYS)) void updateDoc(r, pick(data, keys)).catch(err('reader on signed'));
      }
      return;
    }
    if (!c) { void setDoc(r, data).catch(err('create order')); return; }
    const keys = changedKeys(c, data);
    if (keys.length === 0) return;
    if (snap.status === 'declined') {
      if (c.status === 'draft') void setDoc(r, data).catch(err('refuse'));
      else if (only(keys, ['secondReader', 'updatedAt'])) void updateDoc(r, pick(data, keys)).catch(err('reader on refused'));
      return;
    }
    const cachedRev = Number(c.draftRevision);
    if (snap.draftRevision === cachedRev + 1) { void setDoc(r, data).catch(err('draft edit')); return; }
    if (snap.draftRevision !== cachedRev) { o.onError?.('draft revision gap', { orderKey, local: snap.draftRevision, cached: cachedRev }); return; }
    // Same revision: the readers' results and the details approval are written alone (rules 4.5). A change to the
    // note's first sentence waits for the next revision, which carries it.
    const reader = keys.filter((k) => READER_KEYS.includes(k) && k !== 'updatedAt');
    if (reader.length) void updateDoc(r, pick(data, [...reader, 'updatedAt'])).catch(err('reader on draft'));
    if (keys.includes('detailsApprovedRevision')) void updateDoc(r, pick(data, APPROVAL_KEYS)).catch(err('approve'));
  }

  function pick(d: Record<string, unknown>, keys: string[]): Record<string, unknown> {
    return Object.fromEntries(keys.filter((k) => k in d).map((k) => [k, d[k]]));
  }

  async function handle(kind: 'job' | 'order' | 'item' | 'business' | 'clause', id: string): Promise<void> {
    if (!uid()) return;
    if (kind === 'business') {
      const b = db.business();
      if (b) await put(ref('config/business'), plain(b));
    } else if (kind === 'clause') {
      const c = db.clause();
      await put(ref('config/clause'), plain({ schemaVersion: 1, text: c.text, cards: c.cards, status: c.status, draftRevision: 0, reviewedRevision: -1, source: c.source }));
    } else if (kind === 'item') {
      const it = db.item(id);
      if (it) await put(ref(`priceBook/${id}`), plain({ ...it, schemaVersion: 1 }));
      else void deleteDoc(ref(`priceBook/${id}`)).catch(err('delete item'));
    } else if (kind === 'job') {
      const j = db.job(id);
      if (j) await put(ref(`jobs/${id}`), plain(j));
    }
  }

  /** Spec 6.8 steps 7 to 9 for every journal entry not yet synced. */
  async function flushJournal(): Promise<void> {
    if (!uid()) return;
    const entries = Object.entries(db.state.value.journal).filter(([, j]) => j.state === 'local' || j.state === 'pending' || j.state === 'failed');
    for (const [key, j] of entries) {
      if (j.kind === 'void' && entries.some(([, x]) => x.kind === 'replace' && db.order(x.orderKey)?.revisionOf === j.orderKey)) continue;
      await syncEntry(key, j);
    }
  }

  async function syncEntry(key: string, j: JournalEntry): Promise<void> {
    const local = db.order(j.orderKey);
    if (!local) return;
    const job = db.job(local.jobKey);
    const r = orderRef(local.jobKey, local.orderKey);
    const b = writeBatch(fs);
    let voidKey: string | null = null;
    if (j.kind === 'void') {
      b.update(r, pick(plain(local), ['status', 'voidReason', 'voidedAtDevice', 'replacedBy', 'updatedAt']));
    } else {
      b.set(r, { ...plain(local, ['_runs']), signedAtServer: serverTimestamp() });
      const old = local.revisionOf ? db.order(local.revisionOf) : undefined;
      if (old && old.status === 'void') {
        b.update(orderRef(old.jobKey, old.orderKey), pick(plain(old), ['status', 'voidReason', 'voidedAtDevice', 'replacedBy', 'updatedAt']));
        voidKey = `${old.orderKey}:void`;
      }
    }
    if (job) b.set(ref(`jobs/${job.jobKey}`), plain(job));
    await db.setJournalState(key, 'pending');
    try {
      await b.commit();
      const s = await getDocFromServer(r);
      const server = s.data() as Order | undefined;
      const ok = j.kind === 'void' ? server?.status === 'void' : server?.signature?.recordHash === local.signature?.recordHash;
      await db.setJournalState(key, ok ? 'synced' : 'conflict');
      if (voidKey && db.journal(voidKey)) await db.setJournalState(voidKey, ok ? 'synced' : 'conflict');
    } catch (e) {
      o.onError?.('journal', e);
      // A refusal (permission) is a conflict; a network failure stays pending and is tried again.
      const code = (e as { code?: string }).code ?? '';
      await db.setJournalState(key, code === 'permission-denied' ? 'conflict' : 'failed');
    }
  }

  async function start(): Promise<void> {
    jobOf = (await kv.get<Record<string, string>>('sync_jobs')) ?? {};
    off?.();
    off = db.onChange((kind, id) => {
      if (kind === 'order') {
        const snap = db.order(id);
        const signedNow = snap && (snap.status === 'signed' || snap.status === 'void') && db.journal(id)?.state === 'local';
        void enqueue('order', () => writeOrder(snap ? structuredClone(snap) : undefined, id));
        if (signedNow) void enqueue('journal', flushJournal);
      } else {
        void enqueue(kind, () => handle(kind, id));
      }
    });
    // A full pass: anything that differs from the cache is written; the rest costs nothing.
    await enqueue('pass', async () => {
      await handle('business', 'config');
      await handle('clause', 'clause');
      for (const it of db.items()) await handle('item', it.id);
      for (const j of Object.values(db.state.value.jobs)) await handle('job', j.jobKey);
      for (const ord of Object.values(db.state.value.orders)) await writeOrder(structuredClone(ord), ord.orderKey);
    });
    await enqueue('journal', flushJournal);
  }

  function stop(): void {
    off?.();
    off = null;
  }

  /** Delete my data, spec 4.8 steps 1 to 5. Throws on a quota or network failure; the marker stays and a retry resumes. */
  async function erase(): Promise<void> {
    stop();
    await chain;
    const u = o.user();
    if (!u) throw new Error('no user');
    const marker = ref('config/erase');
    const m = await getDocFromServer(marker);
    if (!m.exists()) await setDoc(marker, { schemaVersion: 1, startedAt: serverTimestamp() });
    const base = `users/${u.uid}`;
    const delAll = async (path: string) => {
      for (;;) {
        const page = await getDocsFromServer(query(collection(fs, path), limit(100)));
        if (page.empty) return;
        const b = writeBatch(fs);
        page.docs.forEach((d) => b.delete(d.ref));
        await b.commit();
      }
    };
    for (;;) {
      const jobs = await getDocsFromServer(query(collection(fs, `${base}/jobs`), limit(25)));
      if (jobs.empty) break;
      for (const jd of jobs.docs) {
        await delAll(`${base}/jobs/${jd.id}/orders`);
        await deleteDoc(jd.ref);
      }
    }
    for (const c of ['priceBook', 'cloudJobs', 'aiRuns']) await delAll(`${base}/${c}`);
    for (const d of ['business', 'clause']) await deleteDoc(doc(fs, `${base}/config/${d}`));
    // Step 4: read again from the server; only the marker may remain.
    const left = await Promise.all(['jobs', 'priceBook', 'cloudJobs', 'aiRuns'].map((c) => getDocsFromServer(query(collection(fs, `${base}/${c}`), limit(1)))));
    if (left.some((s) => !s.empty)) throw new Error('records remain');
    const cfg = await getDocsFromServer(collection(fs, `${base}/config`));
    if (cfg.docs.some((d) => d.id !== 'erase')) throw new Error('config remains');
    await u.delete();
    // Step 5: only now clear the local copies.
    await (o.clearLocal ?? (async () => { await terminate(fs); await clearIndexedDbPersistence(fs); }))();
    await kv.delete('sync_jobs');
  }

  async function pendingChanges(): Promise<number> {
    if (!uid()) return 0;
    await chain;
    const refs: DocumentReference[] = [ref('config/business'), ref('config/clause')];
    for (const it of db.items()) refs.push(ref(`priceBook/${it.id}`));
    for (const j of db.jobs()) refs.push(ref(`jobs/${j.jobKey}`));
    const orders = db.state.value.orders;
    for (const o of Object.values(orders)) if (o.status !== 'signed' && o.status !== 'void') refs.push(orderRef(o.jobKey, o.orderKey));
    // A draft deleted on the device whose delete has not reached the cloud yet.
    for (const [orderKey, jobKey] of Object.entries(jobOf)) if (!orders[orderKey]) refs.push(orderRef(jobKey, orderKey));
    let n = 0;
    for (const r of refs) {
      try { if ((await getDocFromCache(r)).metadata.hasPendingWrites) n++; } catch { /* not in the cache: nothing waits */ }
    }
    return n;
  }

  return { start, stop, flushJournal, erase, idle: () => chain, pendingChanges };
}
