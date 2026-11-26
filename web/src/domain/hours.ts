// Stated hours in a line's source, and credit words (spec 6.2 rule 1). Code reads these words; no model does.
import words from '../../../shared/rules/hours-words.json';
import { mul, roundHalfAway } from './numbers';
import { escapeRegExp } from './scrub';

export type Stated = { kind: 'stated'; minutes: number } | { kind: 'none' } | { kind: 'ambiguous' };

const alt = (list: readonly string[]) => list.map(escapeRegExp).sort((a, b) => b.length - a.length).join('|');
const NUMBER_WORDS = words.numberWords as Record<string, number>;
const HOUR = `(?:${alt(words.hourWords)})`;
const MIN = `(?:${alt(words.minuteWords)})`;
const PER = `(?:${alt(words.perUnit)})`;
const HOUR_AMOUNT = `(?:(?<whole>\\d{1,3})\\s+)?(?<top>\\d{1,3})/(?<bottom>\\d{1,3})|(?<hd>\\d{1,4}(?:\\.\\d{1,3})?)|(?<hw>${alt(Object.keys(NUMBER_WORDS))})|(?<half>${alt(words.half)})`;
const EXPR = new RegExp(
  `(?<![\\p{L}\\p{N}./])(?:(?:${HOUR_AMOUNT})\\s*${HOUR}(?:\\s+(?<hm>\\d{1,4})\\s*${MIN})?|(?<md>\\d{1,4})\\s*${MIN})(?![\\p{L}\\p{N}])(?<per>\\s+${PER}(?![\\p{L}\\p{N}]))?`,
  'giu',
);
const BARE = /(?<![\p{L}\p{N}.])\d+(?:\.\d+)?\s*(?:$|[,.;])/u;
const SPOKEN_POINT = new RegExp(`(?<![\\p{L}\\p{N}])(?:\\d+|${alt(Object.keys(NUMBER_WORDS))})\\s+point\\s`, 'iu');

function hoursMilli(g: Record<string, string | undefined>): number {
  if (g.half) return 500;
  if (g.hw) return (NUMBER_WORDS[g.hw.toLowerCase()] ?? 0) * 1000;
  const [whole, frac = ''] = (g.hd ?? '0').split('.');
  return Number(whole) * 1000 + Number((frac + '000').slice(0, 3));
}

export function statedMinutes(source: string, qtyMilli: number): Stated {
  const found = [...source.matchAll(EXPR)];
  const rest = source.replace(EXPR, ' ');
  if (found.length > 1 || BARE.test(rest) || SPOKEN_POINT.test(source)) return { kind: 'ambiguous' };
  if (found.length === 0) return { kind: 'none' };
  const g = found[0]!.groups ?? {};
  let minutes: number;
  if (g.md !== undefined) {
    minutes = Number(g.md);
  } else {
    if (g.top !== undefined) {
      const top = Number(g.top), bottom = Number(g.bottom);
      if (bottom === 0 || top >= bottom) return { kind: 'ambiguous' };
      minutes = Number(g.whole ?? 0) * 60 + roundHalfAway(top * 60, bottom);
    } else {
      minutes = roundHalfAway(mul(hoursMilli(g), 60), 1000);
    }
    minutes += Number(g.hm ?? 0);
  }
  if (g.per) minutes = roundHalfAway(mul(minutes, qtyMilli), 1000);
  if (minutes <= 0) return { kind: 'ambiguous' };
  return { kind: 'stated', minutes };
}

const CREDIT = new RegExp(`(?<![\\p{L}\\p{N}])(?:${alt(words.creditPhrases)})(?![\\p{L}\\p{N}])`, 'iu');

export function hasCreditPhrase(source: string): boolean {
  return CREDIT.test(source.replace(/’/g, "'"));
}
