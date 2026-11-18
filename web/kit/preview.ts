// What goes up: describes a cloud payload, asks the person through the app's own sheet, keeps the
// payload log and the two byte totals, and holds the deny list check for personal values.
import { HybridError } from './errors';
import type { KeyValueStore, Preview } from './interfaces';
import type { CallInput, PayloadDescription, PayloadKind, PreviewDecision } from './types';

const LOG_MAX = 50;
const utf8Bytes = (s: string) => new TextEncoder().encode(s).length;

async function sha256Hex(s: string): Promise<string> {
  const buf = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

export function createPreview(o: {
  store: KeyValueStore;
  ask: (d: PayloadDescription) => Promise<PreviewDecision>;
  /**
   * Per feature: may the person tick "do not ask again"? False (spec C 16.A7) means the yes is a receipt bound to the
   * exact payload, and no standing yes is ever stored. Missing means true for every feature (today's behaviour).
   */
  canRemember?: (feature: string) => boolean;
  /** The signed in account, part of each receipt: another account is asked again. */
  account?: () => string | null;
}): Preview {
  const canRemember = (feature: string) => o.canRemember?.(feature) ?? true;
  const receipts = new Set<string>();
  const receiptOf = (d: PayloadDescription) =>
    sha256Hex(JSON.stringify([o.account?.() ?? '', d.feature, d.kind, d.text, d.attachments.map((a) => [a.mimeType, a.bytes, a.label ?? ''])]));
  async function hasReceipt(r: string) {
    if (receipts.has(r)) return true;
    try { if ((await o.store.get<boolean>(`preview_receipt:${r}`)) === true) { receipts.add(r); return true; } } catch { /* asked again */ }
    return false;
  }
  let dontAskSet = new Set<string>();
  let log: PayloadDescription[] = [];
  let totals = { sentBytes: 0, keptBytes: 0 };
  // Until a read of the saved log works, nothing is written over it: what happens meanwhile waits here and is
  // added to the saved values at the first read that works.
  let loaded = false;
  let pendingLog: PayloadDescription[] = [];
  let pendingSent = 0;
  let pendingKept = 0;
  let pendingDontAsk: [string, boolean][] = [];
  let sheetQueue: Promise<void> = Promise.resolve();
  async function read() {
    const d = new Set((await o.store.get<string[]>('preview_dont_ask')) ?? []);
    const l = (await o.store.get<PayloadDescription[]>('preview_log')) ?? [];
    const t = (await o.store.get<typeof totals>('preview_totals')) ?? { sentBytes: 0, keptBytes: 0 };
    for (const [f, on] of pendingDontAsk) { if (on) d.add(f); else d.delete(f); }
    for (const f of [...d]) if (!canRemember(f)) d.delete(f);
    dontAskSet = d;
    log = [...pendingLog, ...l].slice(0, LOG_MAX);
    totals = { sentBytes: t.sentBytes + pendingSent, keptBytes: t.keptBytes + pendingKept };
    pendingLog = [];
    pendingSent = 0;
    pendingKept = 0;
    pendingDontAsk = [];
    loaded = true;
  }
  async function canWrite() {
    if (loaded) return true;
    try { await read(); return true; } catch { return false; }
  }

  return {
    describe(feature: string, kind: PayloadKind, input: CallInput, modelName: string | null): PayloadDescription {
      const attachments = (input.attachments ?? []).map((a) => ({ mimeType: a.mimeType, bytes: a.bytes, ...(a.label ? { label: a.label } : {}) }));
      const bytes = utf8Bytes(input.prompt) + attachments.reduce((n, a) => n + a.bytes, 0);
      return { feature, kind, text: input.prompt, attachments, bytes, modelName, ...(canRemember(feature) ? {} : { canRemember: false }) };
    },
    async confirm(d) {
      const remember = canRemember(d.feature);
      if (remember && d.kind === 'text' && dontAskSet.has(d.feature)) return 'send';
      const r = remember ? null : await receiptOf(d);
      if (r && (await hasReceipt(r))) return 'send';
      // One sheet at a time: a second ask at the same moment waits for the first answer (an app sheet holds one ask).
      const shown = remember || d.canRemember === false ? d : { ...d, canRemember: false };
      const turn = sheetQueue.then(() => o.ask(shown));
      sheetQueue = turn.then(() => undefined, () => undefined);
      const decision = await turn;
      if (r && decision === 'send') {
        receipts.add(r);
        try { await o.store.set(`preview_receipt:${r}`, true); } catch { /* kept for this session */ }
      }
      return decision;
    },
    canRemember,
    receipt: receiptOf,
    async setDontAsk(feature, on) {
      // A feature whose yes is given for each payload never stores a standing yes.
      if (on && !canRemember(feature)) on = false;
      if (on) dontAskSet.add(feature);
      else dontAskSet.delete(feature);
      if (!loaded) pendingDontAsk.push([feature, on]);
      if (!(await canWrite())) return;
      await o.store.set('preview_dont_ask', [...dontAskSet]);
    },
    dontAsk: (feature) => dontAskSet.has(feature),
    async recordSent(d) {
      log = [d, ...log].slice(0, LOG_MAX);
      totals = { ...totals, sentBytes: totals.sentBytes + d.bytes };
      if (!loaded) { pendingLog = [d, ...pendingLog]; pendingSent += d.bytes; }
      if (!(await canWrite())) return;
      await o.store.set('preview_log', log);
      await o.store.set('preview_totals', totals);
    },
    async recordKept(bytes) {
      totals = { ...totals, keptBytes: totals.keptBytes + bytes };
      if (!loaded) pendingKept += bytes;
      if (!(await canWrite())) return;
      await o.store.set('preview_totals', totals);
    },
    log: () => log.slice(),
    totals: () => ({ ...totals }),
    async load() {
      await read();
    },
  };
}

const words = (s: string) => ` ${s.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ' ').trim()} `;
const squash = (s: string) => s.toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '');
/** Digit runs in a text, allowing one space, dot, dash or slash between digits. */
const digitRuns = (s: string) => (s.match(/\d(?:[ .\-/]?\d)*/g) ?? []).map((r) => r.replace(/\D/g, ''));

/** Which of the personal values appear in the text. Case, space and punctuation blind; numbers compared as digits. */
export function findPersonal(text: string, values: string[]): string[] {
  const tw = words(text);
  const ts = squash(text);
  const runs = digitRuns(text);
  const hits: string[] = [];
  for (const v of values) {
    const vw = words(v);
    if (vw.trim() === '') continue;
    const vs = squash(v);
    const vd = v.replace(/\D/g, '');
    const hit =
      tw.includes(vw) ||
      (vs.length >= 5 && ts.includes(vs)) ||
      // A number matches as a whole digit run; a long one (7 digits or more) also inside a longer run.
      (vd.length >= 4 && runs.some((r) => r === vd || (vd.length >= 7 && r.includes(vd))));
    if (hit) hits.push(v);
  }
  return hits;
}

/** Throws when a payload text holds any personal value. Use it in every payload builder. */
export function assertNoPersonal(text: string, values: string[]): void {
  const hits = findPersonal(text, values);
  if (hits.length > 0) throw new HybridError('forbidden_mode', `a personal value would go up (${hits.length} found)`);
}
