// Plain code checks on every model answer (spec 5.1 to 5.6). The model never sets a price.
import { schemaGuard, withoutModelTime } from './schemas';
import { matchItem, singular } from './matcher';
import { normQuote, quotePasses, escapeRegExp } from './scrub';
import { hasCreditPhrase, statedMinutes } from './hours';
import { parseQtyMilli, roundHalfAway, mul, sum } from './numbers';
import { daysPhrase, fmtDelta, fmtMoney } from './format';
import { introOk } from './signing';
import words from '../../../shared/rules/hours-words.json';
import suppliesOnly from '../../../shared/rules/supplies-only.json';
import noteWords from '../../../shared/rules/client-note-words.json';
import repairs from '../../../shared/rules/read-repairs.json';
import { TIME_FILLER, TIME_WORDS, timeOnlyRow } from './scopeTime';
export { isTimeOnly } from './scopeTime';
import type { Currency, Line, Material, PriceItem, Trade, Unit } from './types';
import { TRADES } from './types';
import { plainAnswer } from '../../kit/plainAnswer';
import { answerJson } from '../../kit/answerJson';

export const MAX_LINES_KEPT = 6;
export const MAX_DAYS = 60;

/** The answer as a value (kit answerJson): a fence anywhere is read, and a bare list goes into [list]. */
function parse(raw: string, list?: string): unknown {
  return answerJson(raw, list ? { type: 'object', properties: { [list]: { type: 'array' } } } : undefined);
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const quoteOk = (hay: string, q: string) => normQuote(q).length >= 3 && quotePasses(hay, q);

const negation = new RegExp(repairs.negation, 'giu');
const negations = (s: string) => [...s.matchAll(negation)].map(([word]) => {
  const lower = word.toLowerCase();
  return lower === 'no' || lower === 'except' ? lower : 'not';
});

function dropsNegation(text: string, source: string): boolean {
  const kept = negations(text);
  for (const word of negations(source)) {
    const at = kept.indexOf(word);
    if (at < 0) return true;
    kept.splice(at, 1);
  }
  return false;
}

// ---------- A1 ----------

export interface ScopeContext {
  askScrubbed: string;
  tradesWithRate: readonly Trade[];
  book: readonly PriceItem[];
  currency: Currency;
}

export interface ScopeResult {
  failed: boolean;
  lines: Line[];
  dropped: number;
  droppedLines: string[];
  /** Lines a content check left out, shown with their own words and the reason (spec 5.2 steps 3b and 6c). */
  leftOut: LeftOut[];
  daysAdded: number;
}

/** time: the work was only a time. repeat: its source is a material of line `line`. supplies: it only says the client supplies something. */
export interface LeftOut { work: string; why: 'time' | 'repeat' | 'supplies'; line?: number }

const CLIENT_WORDS = new Set(suppliesOnly.clientWords);
const SUPPLY_WORDS = new Set(suppliesOnly.supplyWords);
const tokens = (s: string) => s.toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);
const stem = (t: string) => (t.length > 3 && t.endsWith('s') && !t.endsWith('ss') ? t.slice(0, -1) : t);

/** The words of a source that name a thing: no stopwords, numbers, client words or supply words. */
function thingWords(source: string): Set<string> {
  return new Set(tokens(source).filter((t) => !TIME_FILLER.has(t) && !/^\d+$/.test(t) && !CLIENT_WORDS.has(t) && !SUPPLY_WORDS.has(t)).map(stem));
}

/** True when the source says the client supplies something (a client word and a supply word). */
/** A model's words as plain text (kit plainAnswer), never empty because only marks were left. */
const plain = (s: string) => plainAnswer(s).trim() || s;

export function isSuppliesStatement(source: string): boolean {
  // Every part of the source (split at , ; .) must be one: a source that also names other work stays.
  const parts = source.split(/[,;.]/).map(tokens).filter((t) => t.length > 0);
  return parts.length > 0 && parts.every((t) => t.some((x) => CLIENT_WORDS.has(x)) && t.some((x) => SUPPLY_WORDS.has(x)));
}

interface RawLine {
  work: string;
  source: string;
  trade: Trade;
  qty: number;
  unit: Unit;
  credit: boolean;
  materials: Array<{ name: string; qty: number; unit: Unit; clientSupplies: boolean }>;
}

const explicitCredit = new RegExp(repairs.explicitCredit, 'iu');
const negatedCredit = new RegExp(repairs.negatedCredit, 'iu');
const creditClauseBreak = new RegExp(repairs.creditClauseBreak, 'iu');
const labourFollowUp = /^[0-9]{1,4}\s*min(?:ute)?s?\s+(?:of\s+)?labou?r\s+for\s+(?:that|this|it)$/iu;
const creditLabel = new RegExp(repairs.creditLabel, 'iu');
const creditCancellation = new RegExp(repairs.creditCancellation, 'iu');
const creditMoney = new RegExp(repairs.creditMoney, 'iu');
const creditUnits = new Map(Object.entries(repairs.creditUnits));
const creditTradeWords = Object.entries(repairs.creditTradeWords).map(([trade, words]) => [trade, new RegExp(words, 'iu')] as const);
const scopeClauses = /;|[.!?](?!\d)|[\r\n]+/;
const scopeExclusion = new RegExp(repairs.scopeExclusion, 'iu');

function dropsScopeNegation(work: string, source: string, creditedWork?: string): boolean {
  const names = [...thingWords(work)];
  const parts = source.split(creditedWork ? creditClauseBreak : scopeClauses);
  const matches = parts.filter((part) => {
    const terms = thingWords(part);
    return names.every((name) => terms.has(name));
  });
  // A broad quote can contain other work or a separate note about price.
  const relevant = matches.length ? parts.filter((part) => matches.includes(part) || scopeExclusion.test(part)) : parts;
  return dropsNegation(work, relevant.filter((part) => !creditedWork || normQuote(part) !== normQuote(creditedWork)).join('\n'));
}

const NUMBER_WORDS = words.numberWords as Record<string, number>;
const MATERIAL_NUMBERS: ReadonlyMap<string, number> = new Map(Object.entries({
  ...NUMBER_WORDS, thirteen: 13, fourteen: 14, fifteen: 15, sixteen: 16, seventeen: 17, eighteen: 18, nineteen: 19,
  twenty: 20, thirty: 30, forty: 40, fifty: 50, sixty: 60, seventy: 70, eighty: 80, ninety: 90,
}));
const supplyVerbs = new Set([...SUPPLY_WORDS, 'have', 'has', 'own', 'owns', 'got']);
const quantityToken = /\r?\n|\d+(?:\.\d+)?|[\p{L}\p{M}\p{N}]+|[^\s]/gu;
const quantityTokens = (s: string): string[] => s.toLowerCase().match(quantityToken) ?? [];

function smallNumberAt(words: readonly string[], at: number): { value: number; end: number } {
  const n = MATERIAL_NUMBERS.get(words[at] ?? '') ?? 0;
  if (!n) return { value: 0, end: at };
  const next = words[at + 1] === '-' ? at + 2 : at + 1;
  const ones = MATERIAL_NUMBERS.get(words[next] ?? '') ?? 0;
  return n >= 20 && ones >= 1 && ones <= 9
    ? { value: n + ones, end: next + 1 }
    : { value: n, end: at + 1 };
}

function countAt(words: readonly string[], at: number): { qty: number | null; end: number } {
  let { value, end } = smallNumberAt(words, at);
  if (!value) return { qty: parseQtyMilli(words[at] ?? ''), end: at + 1 };
  let total = 0;
  for (const [unit, scale] of [['thousand', 1000], ['hundred', 100]] as const) {
    if (value < 1 || value > 9 || words[end] !== unit) continue;
    total += value * scale;
    end++;
    const next = smallNumberAt(words, end + (words[end] === 'and' ? 1 : 0));
    if (!next.value) return { qty: total * 1000, end };
    ({ value, end } = next);
  }
  return { qty: (total + value) * 1000, end };
}

interface CreditPart {
  work: string;
  wording: string;
}

function scopeCredits(parts: readonly string[]): Map<number, CreditPart> {
  const credits = new Map<number, CreditPart>();
  for (const [index, part] of parts.entries()) {
    const match = explicitCredit.exec(part);
    if (!match || negatedCredit.test(part)) continue;
    const tail = part.slice(match.index + match[0].length).trim();
    const ref = quantityTokens(tail.replace(/^for\s+/i, '').replace(/ of them$/i, ''));
    const { qty, end } = countAt(ref, 0);
    // A count or pronoun on its own refers to the work just before it.
    const pronoun = ref.length === 1 && ['it', 'that', 'them'].includes(ref[0]!);
    const refersBack = match.index === 0 && (pronoun || end === ref.length && qty !== null);
    const at = refersBack && index > 0 ? index - 1 : index;
    credits.set(at, { work: parts[at]!, wording: part });
  }
  return credits;
}

function matchingCredit(work: string, source: string, parts: readonly string[], credits: ReadonlyMap<number, CreditPart>) {
  const names = thingWords(work.replace(/\bcredit\b/gi, ''));
  const matches = parts.map((part) => [...thingWords(part)].filter((word) => names.has(word)).length);
  const best = Math.max(...matches);
  const plausible = best > 0 && [...credits.keys()].some((at) => matches[at] === best);
  const quoted = parts.flatMap((part, at) => matches[at] === best && quotePasses(source, part) ? [at] : []);
  const credit = quoted.length === 1 && best === names.size ? credits.get(quoted[0]!) : undefined;
  if (quoted.length === 1 && !credits.has(quoted[0]!)) return { credit: undefined, unclear: false };
  return { credit, unclear: plausible && !credit };
}

function creditAmounts(text: string): Set<string> {
  const terms = quantityTokens(text);
  const amounts = new Set<string>();
  for (let at = 0; at < terms.length; at++) {
    const { qty: count, end } = countAt(terms, at);
    const amount = count ?? (/^(?:zero|0(?:\.0+)?)$/.test(terms[at]!) ? 0 : null);
    if (amount === null) continue;
    const next = terms[end] ?? '';
    const squareMetres = next === 'square' && creditUnits.get(terms[end + 1] ?? '') === 'm';
    const statedUnit = squareMetres ? 'm2' : creditUnits.get(next) ?? 'each';
    amounts.add(`${amount}:${statedUnit}`);
    at = end - 1;
  }
  return amounts;
}

function creditAmountMatches(credit: CreditPart, qty: number, unit: Unit): boolean {
  if (creditMoney.test(credit.wording) || creditMoney.test(credit.work)) return false;
  const stated = creditAmounts(credit.wording);
  const amounts = stated.size || credit.work === credit.wording ? stated : creditAmounts(credit.work);
  return amounts.size === 0 || amounts.size === 1 && amounts.has(`${qty}:${unit}`);
}

function creditTradeMatches(credit: CreditPart, trade: Trade, ctx: ScopeContext): boolean {
  const named = TRADES.filter((candidate) => tokens(credit.work).includes(candidate));
  if (named.length) return named.length === 1 && named[0] === trade;
  const booked = matchItem(credit.work, ctx.book, { kind: 'task', currency: ctx.currency, lookup: true }).item?.trade;
  if (booked) return booked === trade;
  const hints = creditTradeWords.filter(([, pattern]) => pattern.test(credit.work));
  return hints.length === 0 || hints.length === 1 && hints[0]![0] === trade;
}

const namesAt = (words: readonly string[], at: number, name: readonly string[]) =>
  name.every((word, i) => words[at + i] !== undefined && singular(words[at + i]!) === word);

const materialActions = new Set(['seal', 'sellar', 'paint', 'fix', 'install', 'fit', 'replace', 'remove', 'reparar', 'pintar', 'instalar']);
const nounFollowers = new Set(['and', 'or', 'for', 'is', 'are', 'was', 'were', 'will', 'has', 'have', 'with', 'y', 'o', 'para']);

function materialIsAction(name: string, ask: string): boolean {
  const word = name.trim().toLowerCase();
  if (!materialActions.has(word)) return false;
  const mentions = ask.split(/[,;/!?\r\n]|(?<!\d)\.|\.(?!\d)/).map(quantityTokens).filter((part) => part.includes(word));
  // Keep an ambiguous word when the note also uses it as a thing, as in "Paint the wall with paint".
  return mentions.length > 0 && mentions.every((part) =>
    part[0] === word && part.length > 1 && !nounFollowers.has(part[1]!) && !part.slice(1).includes(word));
}

const unknownCount = /^[ \t]*(?:[:=][ \t]*)?[\[(]?[ \t]*(?:(?:count|qty|quantity)\b[ \t]*[:=]?[ \t]*)?(?:(?:is|are)[ \t]+)?(?:tbc\b|tbd\b|to[ \t]+be[ \t]+confirmed\b|unknown\b|\?)(?=[ \t]*(?:$|[\r\n\]),.;!?/]|(?:and|or)\b))/i;
const unknownCountBefore = /\b(?:count|qty|quantity)[ \t]*(?:(?:is[ \t]+)|[:=][ \t]*)?(?:tbc\b|tbd\b|to[ \t]+be[ \t]+confirmed\b|unknown\b|\?)[ \t]+(?:(?:for|of)[ \t]+)?$/i;

function materialCountUnknown(name: string, ask: string): boolean {
  const nameWords = quantityTokens(name).map(singular);
  if (nameWords.length === 0) return false;
  const matches = [...ask.matchAll(quantityToken)];
  const words = matches.map(([word]) => word.toLowerCase());
  return matches.some((match, at) => {
    if (!namesAt(words, at, nameWords)) return false;
    const last = matches[at + nameWords.length - 1]!;
    const tail = ask.slice(last.index! + last[0].length);
    // An attached question mark can just end a question about the material.
    return (!tail.startsWith('?') && unknownCount.test(tail)) || unknownCountBefore.test(ask.slice(0, match.index));
  });
}

const workCountStops = new Set(repairs.scopeCountStops);
const workCountNonItems = new Set([...repairs.scopeCountNonItems, ...TIME_WORDS].map(singular));
const workCountDateWords = new Set(repairs.scopeCountDateWords);
const workCountWord = /^[\p{L}\p{M}]+$/u;

function scopeQuantity(work: string, source: string, qty: number): number {
  const names = new Set(quantityTokens(work).map(singular));
  for (const part of source.split(/[,;!?+\r\n]|(?<!\d)\.|\.(?!\d)/)) {
    const terms = quantityTokens(part);
    let separate = false;
    for (let i = 0; i < terms.length; i++) {
      const term = terms[i]!;
      if (['and', 'or', 'plus', 'then'].includes(term)) separate = false;
      else if (['with', 'using'].includes(term) || supplyVerbs.has(term)) separate = true;
      if (separate || !MATERIAL_NUMBERS.has(term)) continue;
      const { qty: count, end } = countAt(terms, i);
      const before = terms[i - 1] ?? '';
      const prefix = terms.slice(0, i).filter((word) => word !== '-');
      const followsDimension = ['by', 'x', '×'].includes(prefix.at(-1) ?? '') && countAt(prefix, prefix.length - 2).qty !== null;
      i = end - 1;
      if (count === qty || followsDimension || workCountDateWords.has(before) || /^[$£€]$/u.test(before)) continue;
      const item: string[] = [];
      for (const word of terms.slice(end)) {
        if (workCountStops.has(word) || !workCountWord.test(word)) break;
        item.push(singular(word));
      }
      if (!item.some((word) => workCountNonItems.has(word)) && item.some((word) => names.has(word))) return 0;
    }
  }
  return qty;
}

function materialQuantity(ask: string, line: RawLine, names: readonly string[], modelQty: number): number {
  const candidates = names.map((name) => quantityTokens(name).map(singular)).filter((name) => name.length > 0);
  const source = quantityTokens(line.source);
  const workQty = parseQtyMilli(line.qty);
  const stated = new Set<number>();
  const supplied = new Set<number>();
  const adjacent = new Set<number>();
  for (const part of ask.split(/[,;!?\r\n]|(?<!\d)\.|\.(?!\d)/)) {
    const words = quantityTokens(part);
    for (let at = 0; at < words.length; at++) {
      const { qty, end } = countAt(words, at);
      if (qty === null || qty > 9_999_000) continue;
      for (const name of candidates) {
        const beforeName = namesAt(words, end, name);
        // A trailing number can confirm the answer. Keep it with the next item if one follows.
        const afterName = qty === modelQty && (end === words.length || ['and', 'or', 'for', 'from'].includes(words[end]!)) &&
          namesAt(words, at - name.length, name);
        if (!beforeName && !afterName) continue;
        const prefix = words.slice(0, beforeName ? at : at - name.length);
        const before = prefix.slice(Math.max(prefix.lastIndexOf('and'), prefix.lastIndexOf('then')) + 1);
        const supply = before.some((word) => supplyVerbs.has(word));
        const workCount = !supply && qty === workQty &&
          !before.some((word) => word === 'with' || word === 'using') &&
          source.some((_, i) => {
            const count = countAt(source, i);
            return count.qty === qty && namesAt(source, beforeName ? count.end : i - name.length, name);
          });
        if (!workCount) (supply ? supplied : beforeName ? stated : adjacent).add(qty);
      }
      at = end - 1;
    }
  }
  const counts = supplied.size ? supplied : stated.size ? stated : adjacent;
  return counts.size === 1 ? [...counts][0]! : 0;
}

const DAY_STATEMENT = new RegExp(
  `(?<![\\p{L}\\p{N}])(?:(\\d{1,2})|(${Object.keys(NUMBER_WORDS).join('|')}|a|an))\\s+(?:more\\s+|extra\\s+)?days?(?![\\p{L}\\p{N}])`,
  'giu',
);

/** Sum of the distinct day statements in the ask, at most 60 (spec 5.2 step 9). */
export function daysInAsk(ask: string): number {
  const seen = new Set<number>();
  let total = 0;
  for (const m of ask.matchAll(DAY_STATEMENT)) {
    if (seen.has(m.index!)) continue;
    seen.add(m.index!);
    const n = m[1] !== undefined ? Number(m[1]) : (NUMBER_WORDS[m[2]!.toLowerCase()] ?? 1);
    total += n;
  }
  return Math.min(MAX_DAYS, total);
}

function buildMaterial(m: RawLine['materials'][number], line: RawLine, ctx: ScopeContext): Material | null {
  const qtyMilli = parseQtyMilli(m.qty);
  if (qtyMilli === null) return null;
  const hit = matchItem(m.name, ctx.book, { kind: 'material', unit: m.unit, currency: ctx.currency }).item;
  const out: Material = { name: m.name, qtyMilli, unit: m.unit, clientSupplies: m.clientSupplies, priceFrom: 'none' };
  if (hit) out.itemId = hit.id;
  if (m.clientSupplies) {
    out.priceFrom = 'client';
    out.qtyMilli = materialQuantity(ctx.askScrubbed, line, [m.name, ...(hit?.aliases ?? [])], qtyMilli);
  }
  else if (hit) {
    out.priceFrom = 'book';
    out.unitPriceCents = hit.unitPriceCents;
  }
  return out;
}

export function checkScopeDraft(raw: string, ctx: ScopeContext): ScopeResult {
  const fail: ScopeResult = { failed: true, lines: [], dropped: 0, droppedLines: [], leftOut: [], daysAdded: 0 };
  const obj = parse(raw, 'lines');
  if (!isObj(obj) || !Array.isArray(obj.lines)) return fail;
  // Check all work rows. Report time only rows below, even when they carried an invalid trade or unit.
  const cleaned = withoutModelTime(obj);
  if (!schemaGuard().check('scope-draft.schema.json', cleaned).ok) return fail;
  let dropped = 0;
  const droppedLines: string[] = [];
  const left: Array<LeftOut & { at: number }> = [];
  const at: number[] = [];
  const seen = new Set<string>();
  const lines: Line[] = [];
  const parts = ctx.askScrubbed.split(creditClauseBreak).map((part) => part.trim()).filter(Boolean);
  const credits = scopeCredits(parts);
  const namedCredits = new Set<CreditPart>();
  const usedCredits = new Set<CreditPart>();

  for (const [index, given] of obj.lines.entries()) {
    if (timeOnlyRow(given)) {
      const work = plain(given.work);
      dropped++;
      if (typeof given.source !== 'string' || !quoteOk(ctx.askScrubbed, given.source)) droppedLines.push(work);
      else if (!left.some((x) => x.work === work)) left.push({ work, why: 'time', at: index });
      continue;
    }
    // The model's own words come in as plain text (a phone model writes markdown); the client's quoted words stay.
    const row = given as RawLine;
    const item: RawLine = { ...row, work: plain(row.work), materials: row.materials.map((m) => ({ ...m, name: plain(m.name) })) };
    const { credit, unclear } = credits.size ? matchingCredit(item.work, item.source, parts, credits) : { credit: undefined, unclear: false };
    if (credit) namedCredits.add(credit);
    const creditedWork = credit && item.credit && creditLabel.test(item.work) && creditCancellation.test(credit.work) ? credit.work : undefined;
    if (!quoteOk(ctx.askScrubbed, item.source) || dropsScopeNegation(item.work, item.source, creditedWork)) {
      dropped++;
      droppedLines.push(item.work);
      continue;
    }
    const key = `${normQuote(item.source)}|${normQuote(item.work)}`;
    if (seen.has(key)) continue;
    seen.add(key);
    if (lines.length >= MAX_LINES_KEPT) {
      dropped++;
      continue;
    }
    const proposedQty = parseQtyMilli(item.qty);
    const materials = item.materials.map((m) => buildMaterial(m, item, ctx));
    if (proposedQty === null || materials.some((m) => m === null) || unclear ||
        (credit ? !item.credit || usedCredits.has(credit) || !creditAmountMatches(credit, proposedQty, item.unit) ||
          !creditTradeMatches(credit, item.trade, ctx) : credits.size > 0 && item.credit)) {
      dropped++;
      droppedLines.push(item.work);
      continue;
    }
    let qtyMilli = credit ? proposedQty : scopeQuantity(item.work, item.source, proposedQty);
    let labourSource = item.source;
    let stated = statedMinutes(labourSource, qtyMilli);
    if (item.unit === 'hour' && stated.kind === 'none') {
      const quoteIndex = parts.findIndex((part) => quotePasses(part, item.source));
      if (quoteIndex >= 0 && !parts.slice(quoteIndex + 1).some((part) => quotePasses(part, item.source))) {
        labourSource = parts[quoteIndex]!;
        stated = statedMinutes(labourSource, qtyMilli);
        const next = parts[quoteIndex + 1];
        if (stated.kind === 'none' && next && quotePasses(item.source, labourSource) && labourFollowUp.test(next)) {
          labourSource = next;
          stated = statedMinutes(labourSource, qtyMilli);
        }
      }
    }
    if (item.unit === 'hour' && stated.kind === 'stated' && roundHalfAway(mul(qtyMilli, 60), 1000) !== stated.minutes) {
      qtyMilli = 0;
      stated = statedMinutes(labourSource, qtyMilli);
    }
    const line: Line = {
      id: `l${lines.length + 1}`,
      work: item.work,
      source: item.source,
      trade: item.trade,
      qtyMilli,
      unit: item.unit,
      credit: credit !== undefined || (item.credit && !negatedCredit.test(item.source) && hasCreditPhrase(item.source)),
      bundledUnitCents: 0,
      materials: materials as Material[],
      needs: qtyMilli === 0 ? ['qty'] : [],
    };
    if (item.credit && !line.credit) line.needs.push('credit');
    const task = matchItem(item.work, ctx.book, { kind: 'task', trade: item.trade, unit: item.unit, currency: ctx.currency }).item;
    if (task) {
      line.taskItemId = task.id;
      line.bundledUnitCents = task.unitPriceCents;
    }
    if (stated.kind === 'stated') {
      line.minutes = stated.minutes;
      line.minutesFrom = 'stated';
    } else if (qtyMilli > 0 && stated.kind === 'none' && task?.minutesPerUnit !== undefined) {
      line.minutes = roundHalfAway(mul(task.minutesPerUnit, qtyMilli), 1000);
      line.minutesFrom = 'book';
    }
    if (credit) usedCredits.add(credit);
    lines.push(line);
    at.push(index);
  }
  // Step 6c: a line whose source names only a material another line already holds repeats that line; a line whose
  // source only says the client supplies something names no work. Both are left out and shown.
  const gone = new Set<number>();
  const repeatOf = new Map<number, number>();
  lines.forEach((l, i) => {
    const words = thingWords(l.source);
    const holder = words.size === 0 ? -1 : lines.findIndex((o, j) => j !== i && !gone.has(j) && o.materials.length > 0 &&
      [...words].every((w) => o.materials.some((m) => thingWords(m.name).has(w))));
    if (holder >= 0) { gone.add(i); repeatOf.set(i, holder); }
    else if (isSuppliesStatement(l.source)) gone.add(i);
  });
  const kept = lines.filter((_, i) => !gone.has(i));
  for (const i of gone) {
    dropped++;
    const holder = repeatOf.get(i);
    left.push(holder === undefined ? { work: lines[i]!.work, why: 'supplies', at: at[i]! } : { work: lines[i]!.work, why: 'repeat', line: kept.indexOf(lines[holder]!) + 1, at: at[i]! });
  }
  kept.forEach((l, i) => (l.id = `l${i + 1}`));
  const leftOut = left.sort((a, b) => a.at - b.at).map(({ at: _at, ...x }) => x);
  for (const credit of credits.values()) {
    if (namedCredits.has(credit) || droppedLines.includes(credit.work)) continue;
    droppedLines.push(credit.work);
    dropped++;
  }
  for (const line of kept) {
    line.materials = line.materials.filter(({ name }) => {
      if (materialIsAction(name, ctx.askScrubbed)) return false;
      if (!materialCountUnknown(name, ctx.askScrubbed)) return true;
      if (!droppedLines.includes(name)) droppedLines.push(name);
      return false;
    });
  }
  return { failed: false, lines: kept, dropped, droppedLines, leftOut, daysAdded: daysInAsk(ctx.askScrubbed) };
}

// ---------- A3 ----------

export interface ReaderContext {
  askScrubbed: string;
  lines: ReadonlyArray<{ source: string; taskItemId?: string }>;
  book: readonly PriceItem[];
  currency: Currency;
}

export interface ReaderResult {
  failed: boolean;
  status: 'missed' | 'agrees';
  missed: Array<{ item: string; quote: string }>;
  dropped: number;
}

const bare = (s: string) => normQuote(s).replace(/^[.,;:!?"'\s]+|[.,;:!?"'\s]+$/g, '');

export function checkSecondReader(raw: string, ctx: ReaderContext): ReaderResult {
  const obj = parse(raw, 'missed');
  if (!isObj(obj) || !Array.isArray(obj.missed)) return { failed: true, status: 'missed', missed: [], dropped: 0 };
  if (!schemaGuard().check('second-reader.schema.json', obj).ok) return { failed: true, status: 'missed', missed: [], dropped: 0 };
  let dropped = 0;
  const sources = new Set(ctx.lines.map((l) => bare(l.source)));
  const used = new Set(ctx.lines.map((l) => l.taskItemId).filter(Boolean));
  const missed: ReaderResult['missed'] = [];
  for (const m of obj.missed as ReaderResult['missed']) {
    if (!quoteOk(ctx.askScrubbed, m.quote)) {
      dropped++;
      continue;
    }
    if (sources.has(bare(m.quote))) continue;
    const item = plain(m.item);
    const named = matchItem(item, ctx.book, { kind: 'task', currency: ctx.currency, lookup: true }).item;
    if (named && used.has(named.id)) continue;
    if (missed.length < 5) missed.push({ item, quote: m.quote });
  }
  const status = missed.length > 0 || dropped > 0 ? 'missed' : 'agrees';
  return { failed: false, status, missed, dropped };
}

// ---------- A4 ----------

export interface ClauseCardOut {
  kind: 'written_order' | 'signed_before_work' | 'price_stated' | 'time_stated' | 'notice_within_days' | 'other';
  quote: string;
  days?: number;
}

const clauseRule = {
  notice: new RegExp(repairs.notice, 'iu'),
  writtenOrder: new RegExp(repairs.writtenOrder, 'iu'),
  required: new RegExp(repairs.required, 'iu'),
  price: new RegExp(repairs.price, 'iu'),
  time: new RegExp(repairs.time, 'iu'),
  filing: new RegExp(repairs.filing, 'iu'),
  bareAmount: new RegExp(repairs.bareAmount, 'iu'),
  signature: new RegExp(repairs.signature, 'iu'),
  beforeWork: new RegExp(repairs.beforeWork, 'iu'),
  signatureExemption: new RegExp(repairs.signatureExemption, 'iu'),
  missing: new RegExp(repairs.missingClause, 'iu'),
  obligation: new RegExp(repairs.obligation, 'iu'),
};
const noticePeriod = /\b(?:within|no later than|not later than|at most|no more than)\s+(\d{1,3}|[a-z]+(?:[ -][a-z]+){0,3}?)\s+(?:calendar\s+)?days?\b/gi;
const clauseUnitBreak = /[;!?]|\.(?!\d)|\b(?:but|whereas)\b/iu;
const clauseException = new RegExp(repairs.clauseException, 'iu');
const clauseOptional = new RegExp(repairs.clauseOptional, 'iu');
const clauseDiscussion = new RegExp(repairs.clauseDiscussion, 'iu');
const clauseWords = /[\p{L}\p{M}\p{N}]+(?:['\u2019-][\p{L}\p{M}\p{N}]+)*/gu;
const bareClauseStatus = /^(?:(?:status|approval)\s*:\s*|(?:the )?(?:change(?: order)?|variation|request|order|work) (?:(?:is|was|has been) )?)?(?:not |already |now |still )?(?:approved|accepted|rejected|declined|pending|signed|unsigned|cancelled|canceled|completed|done|in progress|on hold|awaiting approval|no decision)$/iu;

/** Keep the source's actual spacing and take the first copy if it occurs more than once. */
function clauseQuote(clause: string, quote: string): RegExpExecArray | null {
  if (!quoteOk(clause, quote)) return null;
  for (const text of [quote.trim(), quote.trim().replace(/^[.,;:!?"'\s]+|[.,;:!?"'\s]+$/g, '')]) {
    if (text.length < 3) continue;
    const literal = text.split(/\s+/u).map((part) => escapeRegExp(part).replace(/\\-/g, '-')).join('\\s+');
    const found = new RegExp(`(?<![\\p{L}\\p{M}\\p{N}])${literal}(?![\\p{L}\\p{M}\\p{N}])`, 'iu').exec(clause);
    if (found && quoteOk(clause, found[0])) return found;
  }
  return null;
}

function noticeDays(quote: string, before: string): number | undefined {
  // The count comes from the quote itself, and must use the same unit as the card.
  const periods = [...quote.matchAll(noticePeriod)];
  if (periods.length !== 1) return;
  const period = periods[0]!;
  const context = (before + quote.slice(0, period.index)).split(
    /[!?,;]|\.(?!\d)|\b(?:and|then)\s+(?=(?:start|begin|finish|complete|perform|proceed|carry out)\b)/iu,
  ).at(-1)!;
  if (!clauseRule.notice.test(context) || /\b(?:no notice|need not|not required to|must not)\b/i.test(context)) return;
  const words = quantityTokens(period[1]!);
  const { qty, end } = countAt(words, 0);
  const days = (qty ?? 0) / 1000;
  if (end === words.length && Number.isInteger(days) && days >= 1 && days <= 120) return days;
}

export function checkClauseCards(raw: string, clause: string): { failed: boolean; cards: ClauseCardOut[]; dropped: number } {
  const obj = parse(raw, 'cards');
  if (!isObj(obj) || !Array.isArray(obj.cards)) return { failed: true, cards: [], dropped: 0 };
  if (!schemaGuard().check('clause-cards.schema.json', obj).ok) return { failed: true, cards: [], dropped: 0 };
  let dropped = 0;
  const kinds = new Set<string>();
  const cards: ClauseCardOut[] = [];
  for (const c of obj.cards as ClauseCardOut[]) {
    const found = clauseQuote(clause, c.quote);
    if (!found || (c.kind !== 'notice_within_days' && c.days !== undefined)) {
      dropped++;
      continue;
    }
    const quote = found[0];
    const beforeQuote = clause.slice(0, found.index);
    const prefix = beforeQuote.split(clauseUnitBreak).at(-1)!;
    const suffix = /[;.!?]$/u.test(quote) ? '' : clause.slice(found.index + quote.length).split(clauseUnitBreak)[0]!;
    const unit = prefix + quote + suffix;
    if (clauseException.test(unit) && /[\p{L}\p{N}]/u.test(prefix + suffix) ||
        clauseOptional.test(unit) || clauseDiscussion.test(unit) && !clauseRule.obligation.test(unit)) {
      dropped++;
      continue;
    }
    const key = normQuote(quote).replace(/[.,;:!?]+$/u, '');
    if ((key.match(clauseWords)?.length ?? 0) < 2 || bareClauseStatus.test(key)) {
      dropped++;
      continue;
    }
    const days = noticeDays(quote, beforeQuote);
    const proposed: ClauseCardOut[] = [];
    if (c.kind === 'notice_within_days') {
      if (days !== undefined && (c.days === undefined || c.days === days)) proposed.push({ kind: c.kind, quote, days });
    } else if (days !== undefined && c.kind === 'written_order' && !clauseRule.writtenOrder.test(quote)) {
      proposed.push({ kind: 'notice_within_days', quote, days });
    } else if (!clauseRule.bareAmount.test(key) && (!clauseRule.missing.test(key) || clauseRule.obligation.test(key))) {
      if (clauseRule.required.test(quote)) {
        if (clauseRule.price.test(quote)) proposed.push({ kind: 'price_stated', quote });
        if (clauseRule.time.test(quote)) proposed.push({ kind: 'time_stated', quote });
      }
      if (clauseRule.filing.test(quote)) proposed.push({ kind: 'other', quote });
      const wrongWriting = c.kind === 'written_order' && !clauseRule.writtenOrder.test(quote) &&
        (clauseRule.notice.test(quote) || proposed.length > 0);
      const wrongImpact = c.kind === 'price_stated' && proposed.some((card) => card.kind === 'time_stated') && !clauseRule.price.test(quote) ||
        c.kind === 'time_stated' && proposed.some((card) => card.kind === 'price_stated') && !clauseRule.time.test(quote);
      const wrongSignature = c.kind === 'signed_before_work' &&
        (!clauseRule.signature.test(quote) || !clauseRule.beforeWork.test(quote) || clauseRule.signatureExemption.test(quote));
      if (!wrongWriting && !wrongImpact && !wrongSignature && !(c.kind === 'other' && proposed.length > 0)) proposed.push({ kind: c.kind, quote });
    }
    const before = cards.length;
    for (const card of proposed) {
      const unique = card.kind === 'other' ? `other:${key}` : card.kind;
      if (kinds.has(unique) || cards.length >= 8) continue;
      kinds.add(unique);
      cards.push(card);
    }
    if (before === cards.length) dropped++;
  }
  return { failed: false, cards, dropped };
}

// ---------- A0 ----------

export interface ClientFields {
  name: string;
  siteAddress: string;
  phone: string;
  email: string;
}

export const clientFieldKeys = ['name', 'siteAddress', 'phone', 'email'] as const satisfies readonly (keyof ClientFields)[];
export type ClientFieldKey = typeof clientFieldKeys[number];

const PHONE = /^[0-9+() .-]{7,20}$/;
const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/;
const EMAIL_INSIDE = /[^@\s,;<>()]+@[^@\s,;<>()]+\.[^@\s,;<>()]{2,}/g;
// A phone number: ten digits or more in the usual groups, or three digits and four. A ZIP with its four extra digits
// has nine, and a street, unit or road number is shorter.
const PHONE_INSIDE = /(?<![\p{L}\p{N}])(?:(?:\+?\d{1,3}[ .-]?)?(?:\(\d{3}\)|\d{3})[ .-]?\d{3}[ .-]?\d{4}|\+\d[\d .-]{7,}\d|\d{3}[ .-]\d{4})(?![\p{L}\p{N}])/gu;
const CONTACT_LABEL = /(?<![\p{L}])(?:phone|tel|telephone|cell|mobile|email|e-mail)\s*[:.]?\s*(?=[,;|/]|$)/giu;
const ACCESS_NOTE = /\b(?:(?:back|front|rear|side)\s+(?:door|entrance)|(?:ring|use)\s+the\s+(?:bell|door)|just\s+knock)\b/iu;
const BRACKETED_ADDRESS_PART = /(?:[,;]\s*|\s*)(?:\([^()]*\)|\[[^\[\]]*\])/gu;
const DELIMITED_ADDRESS_PART = /[,;][^,;]*/gu;
const placeholder = new RegExp(repairs.placeholder, 'iu');
const contactBreak = /[;|!?\r\n]|\s+\/\s+/u;
const deniedBefore = new RegExp('\\b(?:' + repairs.contactDenial + '\\b' +
  '(?:\\s+(?:to|at|a|al|el|la|this|the|old|number|phone|e-?mail|address|inbox|tel|contact|n\\u00famero|correo))*|no)\\s*[:=(]?\\s*$', 'iu');
const deniedAfter = new RegExp('^[\\s,:(-]*(?:' + repairs.contactDenial +
  '|invalid)\\b(?:\\s+(?:this|the|number|phone|e-?mail|address|inbox))*[\\s).]*(?=,|$)', 'iu');
const addressBreak = /[;|!\r\n]|\s+\/\s+|,(?=\s*(?:bill(?:ing)?|invoice|job|work site|site address)\b)/iu;
const billingAddressLabel = new RegExp(repairs.billingAddressLabel, 'iu');
const jobSiteLabel = new RegExp(repairs.jobSiteLabel, 'iu');
const clientFieldChecks: Record<ClientFieldKey, (value: string) => boolean> = {
  name: (value) => /\p{L}/u.test(value) && !value.includes('@') && value.replace(PHONE_INSIDE, '') === value,
  siteAddress: (value) => /\p{L}/u.test(value) && /\p{N}/u.test(value) && !value.includes('@') && !ACCESS_NOTE.test(value),
  phone: (value) => PHONE.test(value) && (value.match(/[0-9]/g)?.length ?? 0) >= 7,
  email: (value) => EMAIL.test(value),
};

function withoutAccessNote(address: string): string {
  const unbracketed = address.replace(BRACKETED_ADDRESS_PART, (part) => ACCESS_NOTE.test(part) ? '' : part);
  for (const part of unbracketed.matchAll(DELIMITED_ADDRESS_PART)) {
    if (ACCESS_NOTE.test(part[0])) return unbracketed.slice(0, part.index).trim();
  }
  return unbracketed.trim();
}

/** An address with every phone number and email taken out, and the marks and labels they leave behind. */
function addressOnly(address: string): string {
  const cut = address.replace(EMAIL_INSIDE, '').replace(PHONE_INSIDE, '');
  if (cut === address) return address;
  return cut.replace(CONTACT_LABEL, '').split(/[,;|]/).map((part) => part.trim().replace(/^[-/:]+|[-/:]+$/g, '').trim())
    .filter(Boolean).join(', ');
}

function checkedSite(address: string, line: string): string {
  if (!billingAddressLabel.test(line)) return addressOnly(address);
  const sites = line.split(addressBreak).map((part) => part.trim())
    .filter((part) => jobSiteLabel.test(part) && !billingAddressLabel.test(part))
    .map((part) => withoutAccessNote(part.replace(jobSiteLabel, '')));
  if (sites.length !== 1) return '';
  const site = sites[0]!;
  const proposed = address.split(addressBreak).some((part) =>
    normQuote(part.trim().replace(jobSiteLabel, '')) === normQuote(site));
  return proposed ? addressOnly(site) : '';
}

function deniedContact(line: string, contact: string): boolean {
  const value = normQuote(contact);
  return line.split(contactBreak).some((part) => {
    const pieces = normQuote(part).split(value);
    return pieces.slice(1).some((after, at) => deniedBefore.test(pieces[at]!) || deniedAfter.test(after));
  });
}

export function checkClientFields(raw: string, line: string): { fields: ClientFields; dropped: number; leftOut: ClientFieldKey[]; nothingFilled: boolean } {
  const empty: ClientFields = { name: '', siteAddress: '', phone: '', email: '' };
  const obj = parse(raw);
  if (!schemaGuard().check('client-fields.schema.json', obj).ok) return { fields: empty, dropped: 0, leftOut: [], nothingFilled: true };
  const f = { ...(obj as ClientFields) };
  const hay = normQuote(line);
  const leftOut: ClientFieldKey[] = [];
  for (const k of clientFieldKeys) {
    const v = f[k].trim();
    if (!v) {
      f[k] = '';
      continue;
    }
    const stated = k === 'siteAddress' ? withoutAccessNote(v) : v;
    const found = hay.includes(normQuote(v)) || (stated !== v && hay.includes(normQuote(stated)));
    const kept = k === 'siteAddress' ? checkedSite(stated, line) : v;
    if (found && !placeholder.test(normQuote(kept)) && clientFieldChecks[k](kept) &&
        ((k !== 'phone' && k !== 'email') || !deniedContact(line, kept))) f[k] = kept;
    else {
      f[k] = '';
      leftOut.push(k);
    }
  }
  const nothingFilled = !f.name && !f.siteAddress && !f.phone && !f.email;
  return { fields: f, dropped: leftOut.length, leftOut, nothingFilled };
}

// ---------- A2 and A5 ----------

const noteConnecting = new Set(noteWords.connectingWords);
const noteSupply = new Set(noteWords.supplyWords);
const noteInstall = new Set(noteWords.installationWords);
const introWords = (value: string) => value.toLowerCase().match(/[\p{L}\p{M}\p{N}]+/gu) ?? [];
const actionSpelling: Readonly<Record<string, string>> = repairs.actionSpelling;
const actionPosition = (words: readonly string[], i: number) => i === 0 || ['and', 'then'].includes(words[i - 1]!);
const introStart = /^we\s+will\s+/iu;
const introItemBreak = /[,;]|\b(?:and|or|then)\b/iu;
const introExcluded = new RegExp(repairs.introExcluded, 'iu');

function joinIntroWorks(text: string, work: readonly string[][]): string {
  if (work.length < 2 || work.some((words) => words.length === 0)) return text;
  const terms = [...text.matchAll(/[\p{L}\p{M}\p{N}]+/gu)];
  const words = terms.map((term) => term[0].toLowerCase());
  if (words[0] !== 'we' || words[1] !== 'will') return text;
  let at = 2;
  const joins: number[] = [];
  for (const [i, part] of work.entries()) {
    if (i > 0) {
      if (words[at] === 'and') at++;
      else if (terms[at]) joins.push(terms[at]!.index);
    }
    if (!part.every((word, j) => words[at + j] === word)) return text;
    at += part.length;
  }
  if (at !== terms.length) return text;
  for (const index of joins.reverse()) text = text.slice(0, index) + 'and ' + text.slice(index);
  return text;
}

function repeatsIntroWork(text: string): boolean {
  const seen = new Set<string>();
  for (const part of text.replace(introStart, '').split(introItemBreak)) {
    const words = introWords(part).filter((word) => !['a', 'an', 'the'].includes(word))
      .map((word) => noteInstall.has(word) ? 'install' : stem(word));
    if (!words.length) continue;
    const key = words.join(' ');
    if (seen.has(key)) return true;
    seen.add(key);
    for (let size = 2; size * 2 <= words.length; size++) {
      for (let at = 0; at + size * 2 <= words.length; at++) {
        if (words.slice(at, at + size).every((word, i) => word === words[at + size + i])) return true;
      }
    }
  }
  return false;
}

export function checkIntro(raw: string, works: readonly string[]): { ok: boolean; text: string } {
  const workParts = works.flatMap((work) => work.split(/\s+\/\s+|\r?\n/u)).map(introWords);
  const text = joinIntroWorks(plain(raw.trim()), workParts);
  const sentence = text.replace(/[.!?]$/, '').trimEnd();
  const proposedWork = sentence.replace(introStart, '');
  if (!introOk(text) || /[.!?]/.test(sentence) || /(?:,|\b(?:and|or))$/iu.test(sentence) ||
      (introStart.test(sentence) && introExcluded.test(proposedWork)) ||
      proposedWork.split(introItemBreak).some((part) => placeholder.test(normQuote(part))) ||
      dropsNegation(text, works.join('\n')) || repeatsIntroWork(sentence)) return { ok: false, text };
  const words = introWords(text);
  const work = new Set(workParts.flat().map(stem));
  const installation = [...noteInstall].some((word) => work.has(word));
  // Permit known spelling fixes in action positions only, with the same next word.
  const actionFixes = new Set(workParts.flatMap((part) => part.flatMap((word, i) =>
    actionPosition(part, i) && part[i + 1] && Object.hasOwn(actionSpelling, word)
      ? [actionSpelling[word] + ' ' + part[i + 1]] : [])));
  // Content words must come from work labels. A fixture named as the work object can stay.
  const ok = words.some((word) => !noteConnecting.has(word)) && words.every((word, i) =>
    !noteSupply.has(word) && (noteConnecting.has(word) || work.has(stem(word)) || installation && noteInstall.has(word) ||
      (i === 2 && words[0] === 'we' && words[1] === 'will' || actionPosition(words, i)) &&
        actionFixes.has(word + ' ' + words[i + 1])));
  return { ok, text };
}

const summaryStatus = new RegExp(repairs.summaryStatus, 'iu');
const summaryFinal = new RegExp(repairs.summaryFinal, 'iu');
const summaryAgreement = new RegExp(repairs.summaryAgreement, 'iu');
const requesterRole = '(homeowner|contractor|customer|client|owner)s?\\b';
const summaryRequester = new RegExp(
  String.raw`\b(?:requested\s+by|asked\s+by|at\s+(?:the\s+)?request\s+of|per)\s+(?:(?:the|a|an|our|their|this)\s+)?` + requesterRole +
  String.raw`|\b` + requesterRole + String.raw`(?:\s+(?:(?:has|had)\s+)?(?:request(?:ed|s)?|ask(?:ed|s))\b|['\u2019]s\s+request\b)`,
  'giu',
);
const summarySentence = /[\s\S]+?(?:[.!?]+["'\u2019\u201D)\]]*(?=\s|$)|$)/gu;
const uncertainRequest = /\b(?:no|not|never|if|whether)\s+(?:(?:the|a|an|our|their|this)\s+)?$/iu;

export function checkSummaryIntro(raw: string, allSigned = false, signedWorks: readonly string[] = []): { ok: boolean; text: string } {
  const text = raw.trim();
  const n = [...text].length;
  const ok = n >= 1 && n <= 400 && introOk(text.slice(0, 240)) && !/[0-9$£€<>*#_`\r\n]|\[(phone|email|address)\]/.test(text);
  if (!ok || summaryStatus.test(text) || summaryFinal.test(text) || (!allSigned && summaryAgreement.test(text))) {
    return { ok: false, text };
  }
  const supportedRoles = new Set(signedWorks.flatMap((work) => [...work.matchAll(summaryRequester)]
    .filter((match) => !uncertainRequest.test(work.slice(0, match.index)))
    .map((match) => (match[1] ?? match[2]!).toLowerCase())));
  const kept = [...text.matchAll(summarySentence)].map(([sentence]) => sentence)
    .filter((sentence) => [...sentence.matchAll(summaryRequester)]
      .every((match) => supportedRoles.has((match[1] ?? match[2]!).toLowerCase())))
    .join('').trim();
  return { ok: kept.length > 0, text: kept };
}

export const CODE_SUMMARY_INTRO = 'These are the signed changes on this job.';
export const SUMMARY_MAX = 900;
const SUMMARY_TAIL = 'See the ledger export for every change.';

export interface SummaryOrder {
  label: string;
  works: string;
  totalCents: number;
  days: number;
}

export function buildJobSummary(intro: string, orders: readonly SummaryOrder[], currency: Currency): string {
  const total = sum(orders.map((o) => o.totalCents));
  const days = sum(orders.map((o) => o.days));
  const n = orders.length;
  const verb = n === 1 ? 'signed change' : 'signed changes';
  const money =
    total < 0
      ? `${n === 1 ? 'reduces' : 'reduce'} the price by ${fmtMoney(-total, currency)}`
      : `${n === 1 ? 'adds' : 'add'} ${fmtMoney(total, currency)} to the price`;
  let out = `${intro.trim()} ${n} ${verb} ${money} and ${daysPhrase(days)} to the job.`;
  const len = (s: string) => [...s].length;
  for (let i = 0; i < orders.length; i++) {
    const o = orders[i]!;
    const row = ` ${o.label}: ${o.works}, ${fmtDelta(o.totalCents, currency)}.`;
    const last = i === orders.length - 1;
    const room = SUMMARY_MAX - (last ? 0 : SUMMARY_TAIL.length + 1);
    if (len(out + row) > room) {
      return `${out} ${SUMMARY_TAIL}`;
    }
    out += row;
  }
  return out;
}
