// The can sign gate, the stroke test, titles, the note and ledger cells (spec 6.7, 6.6, 5.3, 6.9).
import { daysPhrase, fmtMoney, materialName } from './format';
import { add } from './numbers';
import { bundledCents, hasBlankQuantity, materialCents } from './pricing';
import type { Currency, Line } from './types';
import strings from '../../../shared/strings/en.json';

export interface Stroke {
  p: number[];
}

export const STROKE_CAPS = { strokes: 100, pointsPerStroke: 1000, pointsTotal: 10000, maxT: 600000 };

export function strokesValid(strokes: readonly Stroke[]): boolean {
  if (strokes.length < 1 || strokes.length > STROKE_CAPS.strokes) return false;
  let lastT = -1;
  let total = 0;
  for (const s of strokes) {
    const p = s.p;
    if (!Array.isArray(p) || p.length < 3 || p.length % 3 !== 0) return false;
    if (p.length / 3 > STROKE_CAPS.pointsPerStroke) return false;
    total += p.length / 3;
    for (let i = 0; i < p.length; i += 3) {
      const [x, y, t] = [p[i]!, p[i + 1]!, p[i + 2]!];
      if (![x, y, t].every(Number.isSafeInteger)) return false;
      if (x < 0 || x > 1000 || y < 0 || y > 1000 || t < 0 || t > STROKE_CAPS.maxT || t < lastT) return false;
      lastT = t;
    }
  }
  return total <= STROKE_CAPS.pointsTotal;
}

export function strokesPass(strokes: readonly Stroke[]): boolean {
  if (strokes.length < 1) return false;
  let n = 0;
  let minX = Infinity;
  let maxX = -Infinity;
  for (const s of strokes) {
    for (let i = 0; i + 2 < s.p.length; i += 3) {
      n++;
      minX = Math.min(minX, s.p[i]!);
      maxX = Math.max(maxX, s.p[i]!);
    }
  }
  return n >= 8 && maxX - minX >= 100;
}

export function signOn(name: string, declared: boolean, strokesOk: boolean): boolean {
  return name.trim().length > 0 && declared && strokesOk;
}

export interface TitleFacts {
  number: number;
  orderKey: string;
  status?: string;
  displayLabel?: string;
}

export function draftLabel(number: number, orderKey: string, clash: boolean): string {
  return clash ? `Change order ${number} (${orderKey.slice(-6).toUpperCase()})` : `Change order ${number}`;
}

export function orderTitle(o: TitleFacts, others: readonly TitleFacts[]): string {
  if (o.status && o.status !== 'draft' && o.displayLabel) return o.displayLabel;
  const clash = others.some((x) => x.number === o.number && x.orderKey !== o.orderKey);
  return draftLabel(o.number, o.orderKey, clash);
}

export const CODE_INTRO = 'The work below is the agreed change.';

/** While any line still needs something, the note says this instead of a price (spec 5.3, lead pick 17 Nov). */
export const NOT_READY_SENTENCE = 'The price is not ready yet.';

export function moneySentence(totalCents: number, currency: Currency, complete = true): string {
  if (!complete) return NOT_READY_SENTENCE;
  if (totalCents > 0) return `This change adds ${fmtMoney(totalCents, currency)} to the price.`;
  if (totalCents < 0) return `This change reduces the price by ${fmtMoney(-totalCents, currency)}.`;
  return 'This change does not change the price.';
}

function supplyText(lines: readonly Line[], currency: Currency, showPrices: boolean): string {
  const labels = ['You supply', 'We supply', 'You no longer supply', 'We no longer supply'];
  const groups = labels.map(() => new Map<string, { name: string; cents: number | null }>());
  function include(group: number, name: string, cents: number | null) {
    const items = groups[group]!;
    const key = name.toLowerCase();
    const previous = items.get(key);
    items.set(key, {
      name: previous?.name ?? name,
      cents: cents === null || previous?.cents === null ? null : add(previous?.cents ?? 0, cents),
    });
  }
  for (const line of lines) {
    const group = line.credit ? 2 : 0;
    for (const material of line.materials) {
      const name = material.name.trim().replace(/\s+/gu, ' ');
      include(group + (material.clientSupplies ? 0 : 1),
        material.clientSupplies ? materialName({ ...material, name }) : name, materialCents(material));
    }
    if (line.bundledUnitCents > 0) include(group + 1, 'other materials', bundledCents(line));
  }
  return groups.flatMap((items, i) => {
    if (!items.size) return [];
    const entries = [...items.values()].map(({ name, cents }) =>
      i % 2 === 0 || !showPrices ? name : `${name}, ${cents === null ? 'price pending' : fmtMoney(cents, currency)}`);
    return [`${labels[i]}: ${entries.join('; ')}.`];
  }).join(' ');
}

export function noteParts(intro: string, totalCents: number, days: number, currency: Currency, complete: boolean, lines: readonly Line[]) {
  const blankQuantity = hasBlankQuantity(lines);
  const price = moneySentence(totalCents, currency, complete && !blankQuantity);
  const timing = `Days added: ${daysPhrase(days)}.`;
  let supplies = supplyText(lines, currency, !blankQuantity);
  // The signed work lines still list every item when the note has no room for the list.
  if (supplies && [...`${intro} ${supplies} ${price} ${timing}`].length > 400) {
    supplies = 'See the work lines for who supplies each item.';
  }
  return { supplies, price, timing };
}

export function buildNote(intro: string, totalCents: number, days: number, currency: Currency, complete = true, lines: readonly Line[] = []): string {
  const work = intro.trim() ? intro : CODE_INTRO;
  const { supplies, price, timing } = noteParts(work, totalCents, days, currency, complete, lines);
  return [work, supplies, price, timing].filter(Boolean).join(' ');
}

const INTRO_BAD = /[0-9$£€<>*#_`\r\n]|\[phone\]|\[email\]|\[address\]|\p{Cc}/u;

export function introOk(text: string): boolean {
  const t = text.trim();
  const n = [...t].length;
  return n >= 1 && n <= 240 && !INTRO_BAD.test(t);
}

/** RFC 4180 quoting with a guard against formula cells (V56). */
export function csvCell(value: string): string {
  let v = value;
  const first = v.trimStart()[0];
  if (first === '=' || first === '+' || first === '-' || first === '@') v = `'${v}`;
  return /[",\r\n]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v;
}

export interface GateFacts {
  status: string;
  lines: ReadonlyArray<{ needs: readonly string[]; minutes?: number | null }>;
  complete: boolean;
  recalcEqual: boolean;
  draftRevision: number;
  detailsApprovedRevision: number;
  hasNote: boolean;
}

/** The first reason "Get it signed" is off, or null when it is on (spec 6.7). */
export function signBlocker(o: GateFacts): string | null {
  if (o.lines.length === 0) return 'Add a line.';
  const find = (test: (l: GateFacts['lines'][number]) => boolean) => o.lines.findIndex(test) + 1;
  const quantity = find((l) => l.needs.includes('qty'));
  if (quantity) return strings['block.qty'].replace('{n}', String(quantity));
  const hours = find((l) => l.needs.includes('hours') && !(typeof l.minutes === 'number' && l.minutes > 6000));
  if (hours) return `Add hours on line ${hours}.`;
  if (find((l) => l.needs.includes('hours'))) return 'Hours must be 100 or less.';
  const steps: Array<[(n: string) => boolean, string]> = [
    [(n) => n === 'trade', 'Pick a trade on line {n}.'],
    [(n) => n === 'credit', 'Check add or take off on line {n}.'],
    [(n) => n.startsWith('price:'), 'Add a price on line {n}.'],
    [(n) => n === 'confirm', 'Check the price on line {n}.'],
  ];
  for (const [test, msg] of steps) {
    const i = find((l) => l.needs.some(test));
    if (i) return msg.replace('{n}', String(i));
  }
  if (o.status !== 'draft' || !o.complete || !o.recalcEqual || o.detailsApprovedRevision !== o.draftRevision) return 'Check the details first.';
  if (!o.hasNote) return 'The note is not ready yet.';
  return null;
}
