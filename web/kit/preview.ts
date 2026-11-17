// What goes up: describes a cloud payload, asks the person through the app's own sheet, keeps the
// payload log and the two byte totals, and holds the deny list check for personal values.
import { HybridError } from './errors';
import type { KeyValueStore, Preview } from './interfaces';
import type { CallInput, PayloadDescription, PayloadKind, PreviewDecision } from './types';

const LOG_MAX = 50;
const utf8Bytes = (s: string) => new TextEncoder().encode(s).length;

export function createPreview(o: { store: KeyValueStore; ask: (d: PayloadDescription) => Promise<PreviewDecision> }): Preview {
  let dontAskSet = new Set<string>();
  let log: PayloadDescription[] = [];
  let totals = { sentBytes: 0, keptBytes: 0 };

  return {
    describe(feature: string, kind: PayloadKind, input: CallInput, modelName: string | null): PayloadDescription {
      const attachments = (input.attachments ?? []).map((a) => ({ mimeType: a.mimeType, bytes: a.bytes, ...(a.label ? { label: a.label } : {}) }));
      const bytes = utf8Bytes(input.prompt) + attachments.reduce((n, a) => n + a.bytes, 0);
      return { feature, kind, text: input.prompt, attachments, bytes, modelName };
    },
    async confirm(d) {
      if (d.kind === 'text' && dontAskSet.has(d.feature)) return 'send';
      return o.ask(d);
    },
    async setDontAsk(feature, on) {
      if (on) dontAskSet.add(feature);
      else dontAskSet.delete(feature);
      await o.store.set('preview_dont_ask', [...dontAskSet]);
    },
    dontAsk: (feature) => dontAskSet.has(feature),
    async recordSent(d) {
      log = [d, ...log].slice(0, LOG_MAX);
      totals = { ...totals, sentBytes: totals.sentBytes + d.bytes };
      await o.store.set('preview_log', log);
      await o.store.set('preview_totals', totals);
    },
    async recordKept(bytes) {
      totals = { ...totals, keptBytes: totals.keptBytes + bytes };
      await o.store.set('preview_totals', totals);
    },
    log: () => log.slice(),
    totals: () => ({ ...totals }),
    async load() {
      dontAskSet = new Set((await o.store.get<string[]>('preview_dont_ask')) ?? []);
      log = (await o.store.get<PayloadDescription[]>('preview_log')) ?? [];
      totals = (await o.store.get<typeof totals>('preview_totals')) ?? { sentBytes: 0, keptBytes: 0 };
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
