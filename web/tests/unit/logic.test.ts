import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import { tokens, matchItem } from '../../src/domain/matcher';
import { scrub, normQuote, quotePasses } from '../../src/domain/scrub';
import { statedMinutes, hasCreditPhrase } from '../../src/domain/hours';
import { checkClause, daysApart, validAskedOn } from '../../src/domain/clause';
import { canonicalJson, parseCanonical, sha256Hex } from '../../src/domain/canonical';
import { strokesPass, strokesValid, signOn, orderTitle, buildNote, introOk, csvCell } from '../../src/domain/signing';
import type { PriceItem } from '../../src/domain/types';

type Rows = Record<string, any>[];
const W1 = loadShared<{ priceBook: PriceItem[] }>('fixtures/workspace.w1.json');
const book: PriceItem[] = W1.priceBook.map((p) => ({ ...p, currency: 'CAD', confirmed: true }));

describe('matcher (spec 6.3)', () => {
  const M = loadShared<{ cases: Rows; tokens: Rows }>('fixtures/matcher.cases.json');
  it.each(M.tokens)('tokens "$text"', (c) => expect(tokens(c.text)).toEqual(c.out));
  it.each(M.cases)('$id "$text"', (c) => {
    const items = [...book, ...((c.extraItems ?? []) as PriceItem[]).map((p) => ({ ...p, currency: 'CAD' as const }))];
    const r = matchItem(c.text, items, { kind: c.kind, trade: c.trade, unit: c.unit, currency: 'CAD' });
    expect(r.item?.id ?? null).toBe(c.expect);
    if (c.tied) expect(r.tied.map((i) => i.id).sort()).toEqual(c.tied);
    if (c.suggestions) expect(r.suggestions.map((i) => i.id)).toEqual(c.suggestions);
  });
  it('lookup mode ignores trade and unit', () => {
    const r = matchItem('move the outlet by the door', book, { kind: 'task', currency: 'CAD', lookup: true });
    expect(r.item?.id).toBe('t-outlet-move');
  });
  it('never matches an item in another currency', () => {
    const usd = book.map((p) => ({ ...p, currency: 'USD' as const }));
    expect(matchItem('pot lights', usd, { kind: 'task', trade: 'electrical', unit: 'each', currency: 'CAD' }).item).toBeNull();
  });
});

describe('scrub and quote test (spec 6.4)', () => {
  const S = loadShared<{ cases: Rows; normQuote: Rows }>('fixtures/scrub.cases.json');
  it.each(S.cases)('$id', (c) => expect(scrub(c.text, c.ctx)).toBe(c.out));
  it.each(S.cases)('S13 twice equals once: $id', (c) => expect(scrub(scrub(c.text, c.ctx), c.ctx)).toBe(scrub(c.text, c.ctx)));
  it.each(S.normQuote)('quote "$quote"', (c) => expect(quotePasses(c.haystack, c.quote)).toBe(c.pass));
  it('normQuote folds case, quotes and spaces', () => expect(normQuote('  The’s \n A  ')).toBe("the's a"));
});

describe('stated hours and credit words (spec 6.2 rule 1)', () => {
  const H = loadShared<{ cases: Rows; credit: Rows }>('fixtures/hours.cases.json');
  it.each(H.cases)('"$source"', (c) => expect(statedMinutes(c.source, c.qtyMilli)).toEqual(c.out));
  it.each(H.credit)('credit "$source"', (c) => expect(hasCreditPhrase(c.source)).toBe(c.credit));
});

describe('clause checks (spec 6.5)', () => {
  const C = loadShared<{ cases: Rows; daysApart: Rows; askedOnRefused: Rows; timeDateWords: Rows; labels: Record<string, string> }>('fixtures/clause.cases.json');
  const c1 = loadShared<{ cards: any[] }>('fixtures/clause.c1.json');
  it.each(C.cases)('$id', (c) => {
    const out = checkClause(c1.cards, { status: c.status, askedOn: c.askedOn, signedOn: c.signedOn }, c.today);
    expect(out.results.map((r) => r.met)).toEqual(c.met);
    if (c.shownAs) expect(out.results.map((r) => r.shownAs)).toEqual(c.shownAs);
    expect(out.noticeDaysApart).toBe(c.daysApart);
    expect(JSON.stringify(out)).not.toMatch(/\d+ of \d+/);
  });
  it.each(C.timeDateWords)('date words: "$quote"', (c) => {
    const r = checkClause([{ kind: c.kind, quote: c.quote }], { status: c.status, askedOn: '2026-11-17', signedOn: '2026-11-17' }, '2026-11-17').results[0]!;
    expect([r.met, r.shownAs]).toEqual([c.met, c.shownAs]);
  });
  it('labels the notice card with its days', () => {
    expect(checkClause(c1.cards, { status: 'draft', askedOn: '2026-11-17' }, '2026-11-17').results[4]!.label).toBe('Notice within 5 days');
  });
  it.each(C.daysApart)('$from to $to', (c) => expect(daysApart(c.from, c.to)).toBe(c.n));
  it.each(C.askedOnRefused)('refuses askedOn $askedOn ($why)', (c) => expect(validAskedOn(c.askedOn, c.today)).toBe(false));
  it('accepts today', () => expect(validAskedOn('2026-11-17', '2026-11-17')).toBe(true));
});

describe('canonical JSON and hash (spec 6.8)', () => {
  const X = loadShared<{ vectors: Rows; refused: Rows; e1: any }>('fixtures/hash.cases.json');
  it.each(X.vectors)('$name', async (c) => {
    expect(canonicalJson(c.value)).toBe(c.canonical);
    expect(await sha256Hex(c.canonical)).toBe(c.sha256);
  });
  it.each(X.refused)('refuses $name', (c) => expect(() => canonicalJson(JSON.parse(c.json))).toThrow());
  it('H2: E1 signed core gives the stored text and hash', async () => {
    expect(canonicalJson(X.e1.strokes)).toBeTruthy();
    expect(await sha256Hex(canonicalJson(X.e1.strokes))).toBe(X.e1.strokesDigest);
    expect(canonicalJson(X.e1.core)).toBe(X.e1.canonical);
    expect(await sha256Hex(X.e1.canonical)).toBe(X.e1.recordHash);
  });
  it('parseCanonical rejects text that is not canonical', () => {
    expect(parseCanonical('{"a":"x","b":1}')).toEqual({ a: 'x', b: 1 });
    expect(() => parseCanonical('{"b":1,"a":"x"}')).toThrow();
    expect(() => parseCanonical('{"a": "x"}')).toThrow();
  });
});

describe('sign gate, titles, note, csv (spec 6.7, 6.6, 5.3, 6.9)', () => {
  const G = loadShared<{ strokes: Rows; signOn: Rows; strokeChecks: Rows; titles: Rows; notes: Rows; introCheck: Rows; csvCells: Rows }>('fixtures/gate.cases.json');
  const makeStrokes = (points: number, width: number) =>
    points === 0 ? [] : [{ p: Array.from({ length: points }, (_, i) => [i === points - 1 ? width : 0, 500, i * 10]).flat() }];
  it.each(G.strokes)('$id', (c) => expect(strokesPass(makeStrokes(c.points, c.width))).toBe(c.pass));
  it.each(G.signOn)('Sign on: "$name" $declared $strokesPass', (c) => expect(signOn(c.name, c.declared, c.strokesPass)).toBe(c.on));
  it.each(G.strokeChecks)('stroke check $why', (c) => expect(strokesValid(c.strokes)).toBe(c.ok));
  it.each(G.titles)('title $out', (c) => expect(orderTitle(c as any, c.others)).toBe(c.out));
  it.each(G.notes)('note $totalCents', (c) => expect(buildNote(c.intro, c.totalCents, c.days, c.currency, c.complete ?? true)).toBe(c.out));
  it.each(G.introCheck)('intro ok: $ok', (c) => expect(introOk(c.text)).toBe(c.ok));
  it.each(G.csvCells)('csv "$in"', (c) => expect(csvCell(c.in)).toBe(c.out));
});

describe('can sign gate (spec 6.7)', () => {
  const C = loadShared<{ canSign: Array<Record<string, any>> }>('fixtures/gate.cases.json').canSign;
  it.each(C)('$id', async (c) => {
    const { signBlocker } = await import('../../src/domain/signing');
    expect(signBlocker(c as never)).toBe(c.out);
  });
});
