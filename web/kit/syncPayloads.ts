// Sync payloads: what each platform's sync writes to Cloud Firestore, saved as JSON so a PC test can replay every write
// through the Firestore rules emulator with the app's real firestore.rules. Web and Android write their files on this
// PC; the iPhone writes its file on the Mac. One format for all three (docs/SYNC-PAYLOADS.md).
//
// Ops: "set" (setDoc), "merge" (setDoc with merge), "update" (updateDoc: only the given fields, the document must
// exist), "delete" (deleteDoc).
// A value that is not plain JSON is a tagged object:
//   { "$timestamp": "<ISO time>" }   a Firestore Timestamp
//   { "$serverTimestamp": true }     FieldValue.serverTimestamp()
//   { "$increment": <number> }       FieldValue.increment(n)
// The signed in user's id is written as "{uid}" in paths and strings, and the replay puts the test user's id there.
// Test only: a release build must not import this file.

export const SYNC_PAYLOADS_FORMAT = 'hybrid-sync-payloads/1';
export const UID_TOKEN = '{uid}';

export type SyncOp = 'set' | 'merge' | 'update' | 'delete';
export interface SyncWrite { kind: string; path: string; op: SyncOp; data?: Record<string, unknown> }
export interface SyncPayloads { format: string; app: string; platform: 'web' | 'android' | 'ios'; writes: SyncWrite[] }

/** The firebase/firestore functions the replay needs, passed in so the test and the app share one SDK copy. */
export interface FirestoreFns {
  doc: (db: any, path: string) => any;
  setDoc: (ref: any, data: any, options?: { merge: boolean }) => Promise<unknown>;
  updateDoc: (ref: any, data: any) => Promise<unknown>;
  deleteDoc: (ref: any) => Promise<unknown>;
  Timestamp: { fromDate: (d: Date) => any; new (...a: any[]): any };
  serverTimestamp: () => any;
  increment: (n: number) => any;
}

const TAGS = ['$timestamp', '$serverTimestamp', '$increment'];

/** Checks the file's shape; returns the problems (empty when good). */
export function checkSyncPayloads(p: unknown): string[] {
  const out: string[] = [];
  const f = p as SyncPayloads;
  if (!f || typeof f !== 'object') return ['not an object'];
  if (f.format !== SYNC_PAYLOADS_FORMAT) out.push(`format must be "${SYNC_PAYLOADS_FORMAT}", was ${JSON.stringify(f.format)}`);
  if (!['web', 'android', 'ios'].includes(f.platform)) out.push(`platform must be web, android or ios, was ${JSON.stringify(f.platform)}`);
  if (!Array.isArray(f.writes) || f.writes.length === 0) out.push('writes must be a list with at least one write');
  (f.writes ?? []).forEach((w, i) => {
    if (!w.kind) out.push(`writes[${i}]: no kind`);
    if (typeof w.path !== 'string' || w.path.split('/').length % 2 !== 0) out.push(`writes[${i}]: path must name a document`);
    if (!['set', 'merge', 'update', 'delete'].includes(w.op)) out.push(`writes[${i}]: op must be set, merge, update or delete`);
    if (w.op !== 'delete' && (!w.data || typeof w.data !== 'object')) out.push(`writes[${i}]: no data`);
    walk(w.data, `writes[${i}].data`, out);
  });
  return out;
}

function walk(v: unknown, at: string, out: string[]): void {
  if (Array.isArray(v)) v.forEach((x, i) => walk(x, `${at}[${i}]`, out));
  else if (v && typeof v === 'object') {
    const keys = Object.keys(v);
    const tag = keys.find((k) => k.startsWith('$'));
    if (tag) {
      if (!TAGS.includes(tag) || keys.length !== 1) out.push(`${at}: unknown tagged value ${JSON.stringify(v)}`);
      return;
    }
    for (const k of keys) walk((v as Record<string, unknown>)[k], `${at}.${k}`, out);
  }
}

/** A saved value as the Firestore value the platform sent. */
export function decodeValue(v: unknown, uid: string, fs: FirestoreFns): unknown {
  if (typeof v === 'string') return v.split(UID_TOKEN).join(uid);
  if (Array.isArray(v)) return v.map((x) => decodeValue(x, uid, fs));
  if (v && typeof v === 'object') {
    const o = v as Record<string, unknown>;
    if ('$timestamp' in o) return fs.Timestamp.fromDate(new Date(String(o.$timestamp)));
    if ('$serverTimestamp' in o) return fs.serverTimestamp();
    if ('$increment' in o) return fs.increment(Number(o.$increment));
    return Object.fromEntries(Object.entries(o).map(([k, x]) => [k, decodeValue(x, uid, fs)]));
  }
  return v;
}

/** A value the web sync built (with Firestore classes in it) as its saved form. Fails on anything it cannot name. */
export function encodeValue(v: unknown, uid: string, fs: FirestoreFns): unknown {
  if (v === null || typeof v === 'boolean' || typeof v === 'number') return v;
  if (typeof v === 'string') return uid ? v.split(uid).join(UID_TOKEN) : v;
  if (v === undefined) throw new Error('undefined is not a Firestore value');
  if (Array.isArray(v)) return v.map((x) => encodeValue(x, uid, fs));
  if (v instanceof fs.Timestamp) return { $timestamp: (v as { toDate(): Date }).toDate().toISOString() };
  if (v instanceof Date) return { $timestamp: v.toISOString() };
  const o = v as Record<string, unknown> & { isEqual?: (x: unknown) => boolean; _methodName?: string; _operand?: number };
  if (typeof o.isEqual === 'function' && o._methodName) {
    if (o.isEqual(fs.serverTimestamp())) return { $serverTimestamp: true };
    if (o._methodName === 'increment' && typeof o._operand === 'number') return { $increment: o._operand };
    throw new Error(`a FieldValue this format cannot save: ${o._methodName}`);
  }
  if (Object.getPrototypeOf(o) !== Object.prototype && Object.getPrototypeOf(o) !== null) {
    throw new Error(`a ${o.constructor?.name ?? 'class'} value this format cannot save`);
  }
  return Object.fromEntries(Object.entries(o).map(([k, x]) => [k, encodeValue(x, uid, fs)]));
}

/**
 * Random ids change on every run, so each one becomes a fixed id of the same shape, numbered in order of first use
 * (00000000-0000-4000-8000-000000000001, ...). The same id stays the same everywhere, so a path and its data agree.
 * A ULID (26 characters, Crockford base32) becomes 00000000000000000000000001, ... the same way.
 * Matches the Android kit's SyncPayloads.stableIds.
 */
export function stableIds(text: string): string {
  const seen = new Map<string, string>();
  const uuids = text.replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g, (m) => {
    if (!seen.has(m)) seen.set(m, `00000000-0000-4000-8000-${String(seen.size + 1).padStart(12, '0')}`);
    return seen.get(m)!;
  });
  const ulids = new Map<string, string>();
  return uuids.replace(/(?<![0-9A-Za-z])[0-9A-HJKMNP-TV-Z]{26}(?![0-9A-Za-z])/g, (m) => {
    if (!ulids.has(m)) ulids.set(m, String(ulids.size + 1).padStart(26, '0'));
    return ulids.get(m)!;
  });
}

/** The whole file as text, as the Android kit writes it: two space indent, stable ids, one newline at the end. */
export function syncPayloadsFile(app: string, platform: SyncPayloads['platform'], writes: { kind: string; path: string; op: SyncOp; data?: unknown }[], uid: string, fs: FirestoreFns): string {
  const sort = (v: unknown): unknown => Array.isArray(v) ? v.map(sort)
    : v && typeof v === 'object' ? Object.fromEntries(Object.keys(v).sort().map((k) => [k, sort((v as Record<string, unknown>)[k])])) : v;
  const out = {
    format: SYNC_PAYLOADS_FORMAT, app, platform,
    writes: writes.map((w) => ({ kind: w.kind, path: w.path.split(uid).join(UID_TOKEN), op: w.op, ...(w.op === 'delete' ? {} : { data: sort(encodeValue(w.data ?? {}, uid, fs)) }) })),
  };
  return stableIds(JSON.stringify(out, null, 2) + '\n');
}

export interface ReplayResult { write: SyncWrite; ok: boolean; error?: string }

/**
 * Writes every saved write, in order, as the signed in user `uid` on `db` (a rules emulator context). Returns one
 * result per write; the caller asserts that each is ok, so a refusal names its kind and path.
 */
export async function replaySyncPayloads(p: SyncPayloads, o: { db: unknown; uid: string; fs: FirestoreFns }): Promise<ReplayResult[]> {
  const bad = checkSyncPayloads(p);
  if (bad.length) throw new Error(`sync payloads file is not valid: ${bad.join('; ')}`);
  const out: ReplayResult[] = [];
  for (const w of p.writes) {
    const ref = o.fs.doc(o.db, w.path.split(UID_TOKEN).join(o.uid));
    try {
      if (w.op === 'delete') await o.fs.deleteDoc(ref);
      else if (w.op === 'update') await o.fs.updateDoc(ref, decodeValue(w.data, o.uid, o.fs));
      else await o.fs.setDoc(ref, decodeValue(w.data, o.uid, o.fs), w.op === 'merge' ? { merge: true } : undefined);
      out.push({ write: w, ok: true });
    } catch (e) {
      out.push({ write: w, ok: false, error: String((e as Error)?.message ?? e).split('\n')[0] });
    }
  }
  return out;
}

/** One line per refused write, for an assertion message. */
export function refusals(r: ReplayResult[]): string[] {
  return r.filter((x) => !x.ok).map((x) => `${x.write.kind} ${x.write.op} ${x.write.path}: ${x.error}`);
}
