// Ties a line's words to the contractor's price book (spec 6.3). No model sees or sets a price.
import stopwordsJson from '../../../shared/rules/stopwords.json';
import type { Currency, PriceItem, Trade, Unit } from './types';

const STOP = new Set<string>(stopwordsJson as string[]);
const MARKS = /\p{M}/gu;
const NOT_LETTER_OR_DIGIT = /[^\p{L}\p{N}]+/gu;

export function singular(w: string): string {
  if (/(ches|shes|xes|sses|zes)$/.test(w)) return w.slice(0, -2);
  if (w.length > 3 && w.endsWith('s') && !w.endsWith('ss')) return w.slice(0, -1);
  return w;
}

export function tokens(text: string): string[] {
  return text
    .toLowerCase()
    .normalize('NFKD')
    .replace(MARKS, '')
    .replace(NOT_LETTER_OR_DIGIT, ' ')
    .split(' ')
    .filter((t) => t.length > 0 && !STOP.has(t))
    .map(singular);
}

export interface MatchQuery {
  kind: 'task' | 'material';
  currency: Currency;
  trade?: Trade;
  unit?: Unit;
  /** Only for the second reader's covered test: no trade and unit filter, never a price. */
  lookup?: boolean;
}

export interface MatchResult {
  item: PriceItem | null;
  tied: PriceItem[];
  /** Text matches in another trade or unit: offered in the picker, never an automatic price. */
  suggestions: PriceItem[];
}

interface Score {
  matched: number;
  length: number;
}

function scoreItem(item: PriceItem, text: Set<string>): Score | null {
  let best: Score | null = null;
  const consider = (s: Score) => {
    if (!best || s.matched > best.matched || (s.matched === best.matched && s.length > best.length)) best = s;
  };
  const name = tokens(item.name);
  if (name.length > 0) {
    const found = name.filter((t) => text.has(t)).length;
    if (found * 4 >= name.length * 3) consider({ matched: found, length: name.length });
  }
  for (const alias of item.aliases ?? []) {
    const a = tokens(alias);
    if (a.length > 0 && a.every((t) => text.has(t))) consider({ matched: a.length, length: a.length });
  }
  return best;
}

function rankAll(text: Set<string>, items: readonly PriceItem[]): { winner: PriceItem | null; tied: PriceItem[] } {
  let top: Score | null = null;
  let leaders: PriceItem[] = [];
  for (const item of items) {
    const s = scoreItem(item, text);
    if (!s) continue;
    if (!top || s.matched > top.matched || (s.matched === top.matched && s.length > top.length)) {
      top = s;
      leaders = [item];
    } else if (s.matched === top.matched && s.length === top.length) {
      leaders.push(item);
    }
  }
  if (leaders.length === 1) return { winner: leaders[0]!, tied: [] };
  return { winner: null, tied: leaders };
}

export function matchItem(text: string, items: readonly PriceItem[], q: MatchQuery): MatchResult {
  const t = new Set(tokens(text));
  const none: MatchResult = { item: null, tied: [], suggestions: [] };
  if (t.size === 0) return none;
  const sameKind = items.filter((i) => i.kind === q.kind && (i.currency ?? q.currency) === q.currency);
  if (q.lookup) {
    const r = rankAll(t, sameKind);
    return { item: r.winner, tied: r.tied, suggestions: [] };
  }
  const fits = (i: PriceItem) => (q.unit === undefined || i.unit === q.unit) && (q.kind === 'material' || q.trade === undefined || i.trade === q.trade);
  const r = rankAll(t, sameKind.filter(fits));
  const elsewhere = rankAll(t, sameKind.filter((i) => !fits(i)));
  const suggestions = r.winner ? [] : elsewhere.winner ? [elsewhere.winner] : elsewhere.tied;
  return { item: r.winner, tied: r.tied, suggestions };
}
