// The review's test cases (spec 9.8) that code alone can prove, each under its V number.
import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import { checkScopeDraft, checkSecondReader, checkClauseCards, checkClientFields, buildJobSummary, CODE_SUMMARY_INTRO } from '../../src/domain/checks';
import { statedMinutes } from '../../src/domain/hours';
import { matchItem } from '../../src/domain/matcher';
import { daysApart, validAskedOn } from '../../src/domain/clause';
import { scrub } from '../../src/domain/scrub';
import { buildNote, introOk, CODE_INTRO, csvCell, signBlocker, strokesValid, orderTitle, type GateFacts } from '../../src/domain/signing';
import { buildPrompt, jobSummaryWorks, readerModelPlan } from '../../src/domain/prompts';
import { schemaGuard } from '../../src/domain/schemas';
import type { PriceItem, Trade } from '../../src/domain/types';

type Rows = Record<string, any>[];
const G = loadShared<{ trades: Trade[]; drafts: Rows }>('fixtures/guard.cases.json');
const W1 = loadShared<{ priceBook: PriceItem[] }>('fixtures/workspace.w1.json');
const book: PriceItem[] = W1.priceBook.map((p) => ({ ...p, currency: 'CAD', confirmed: true }));
const raw = (path: string) => loadShared<{ raw: string }>(`fixtures/${path}`).raw;
const ctx = (ask: string) => ({ askScrubbed: ask, tradesWithRate: G.trades, book, currency: 'CAD' as const });
const E1 = G.drafts.find((d) => d.id === 'E1')!;

describe('spec 9.8 review cases', () => {
  it('V01: the model hours are ignored; the line keeps the book time', () => {
    const reply = JSON.parse(raw(E1.reply));
    reply.lines = reply.lines.map((l: any) => ({ ...l, hours: 99 }));
    const out = checkScopeDraft(JSON.stringify(reply), ctx(E1.ask));
    expect(out.failed).toBe(false);
    expect(out.lines).toEqual(E1.lines);
    expect(out.lines[0]!.minutes).toBe(180);
    expect(out.lines[0]!.minutesFrom).toBe('book');
  });

  it('V02: "1.5 hours total" on two outlets is 90 minutes for the line', () => {
    expect(statedMinutes('two outlets, 1.5 hours total', 2000)).toEqual({ kind: 'stated', minutes: 90 });
  });

  it('V03: "1.5 hours each" on two outlets is 180 minutes', () => {
    expect(statedMinutes('two outlets, 1.5 hours each', 2000)).toEqual({ kind: 'stated', minutes: 180 });
  });

  it('V06: electrical work never matches a plumbing item by its alias', () => {
    const items: PriceItem[] = [{ id: 'p1', kind: 'task', name: 'Move a drain', aliases: ['move the outlet'], trade: 'plumbing', unit: 'each', unitPriceCents: 9000, currency: 'CAD', confirmed: true }];
    expect(matchItem('move the outlet', items, { kind: 'task', trade: 'electrical', unit: 'each', currency: 'CAD' }).item).toBeNull();
  });

  it('V11: a CAD job never takes a USD item', () => {
    const items: PriceItem[] = book.map((p) => ({ ...p, currency: 'USD' }));
    expect(matchItem('install pot lights', items, { kind: 'task', trade: 'electrical', unit: 'each', currency: 'CAD' }).item).toBeNull();
  });

  it('V12: a model note with numbers is refused; the fixed sentences give the money and days', () => {
    expect(introOk('This change removes work and takes 11 days off.')).toBe(false);
    expect(buildNote(CODE_INTRO, 37260, 1, 'CAD')).toBe('The work below is the agreed change. This change adds $372.60 to the price. Days added: 1 day.');
  });

  it('V13: an introduction with "$999.00" is refused; a zero total says the price does not change', () => {
    expect(introOk('This adds $999.00 to the job.')).toBe(false);
    expect(buildNote(CODE_INTRO, 0, 0, 'CAD')).toContain('This change does not change the price.');
  });

  it('V14: one false quote and nothing valid never reads as agreement', () => {
    const out = checkSecondReader(JSON.stringify({ missed: [{ item: 'Fan', quote: 'add a ceiling fan' }] }), { askScrubbed: 'add two pot lights in the hall', lines: [], book, currency: 'CAD' });
    expect(out.status).toBe('missed');
    expect(out.missed).toEqual([]);
    expect(out.dropped).toBe(1);
  });

  it('V15: a line whose source spans the whole ask still lets the missed outlet show', () => {
    const ask = 'add two pot lights in the hall, client supplies fixtures. also move the outlet by the door';
    const out = checkSecondReader(raw('model/second_reader/g13.json'), { askScrubbed: ask, lines: [{ source: ask }], book, currency: 'CAD' });
    expect(out.missed.map((m) => m.quote)).toEqual(['also move the outlet by the door']);
  });

  it('V16: the second reader never uses the cloud model that answered the draft', () => {
    expect(readerModelPlan(['gemini-3.8-flash'], 'gemini-3.8-flash')).toBeNull();
    expect(readerModelPlan(['gemini-3.8-flash'], 'gemini-3.5-flash-lite')).toEqual({ modelIndex: 0, stepDown: true });
    expect(readerModelPlan(['gemini-3.8-flash'], null)).toEqual({ modelIndex: 0, stepDown: true });
    expect(readerModelPlan(['a', 'b', 'c'], 'a')).toEqual({ modelIndex: 1, stepDown: true });
    expect(readerModelPlan(['a', 'b', 'c'], 'b')).toEqual({ modelIndex: 0, stepDown: false });
    expect(readerModelPlan(['a', 'b', 'c'], 'c')).toEqual({ modelIndex: 0, stepDown: false });
  });

  it('V18: a notice card with days 50 whose quote says 5 is dropped', () => {
    const clause = loadShared<{ text: string }>('fixtures/clause.c1.json').text;
    const quote = clause.match(/[^.]*\b(?:5|five)\b[^.]*days?[^.]*/i)?.[0]?.trim();
    expect(quote).toBeTruthy();
    const out = checkClauseCards(JSON.stringify({ cards: [{ kind: 'notice_within_days', quote, days: 50 }] }), clause);
    expect([out.failed, out.cards.length, out.dropped]).toEqual([false, 0, 1]);
  });

  it('V19: a future or bad askedOn is refused; a daylight saving weekend counts whole days', () => {
    expect(validAskedOn('2026-11-18', '2026-11-17')).toBe(false);
    expect(validAskedOn('2026-02-30', '2026-11-17')).toBe(false);
    expect(daysApart('2026-03-07', '2026-03-09')).toBe(2);
    expect(daysApart('2026-10-31', '2026-11-02')).toBe(2);
  });

  it('V21: the full client name is removed from the words', () => {
    const out = scrub('Al Wu wants two pot lights in the hall', { clientName: 'Al Wu' });
    expect(out).not.toMatch(/Al Wu/);
    expect(out).toContain('two pot lights in the hall');
  });

  it('V22: a valid name is kept and a bad phone is blanked', () => {
    const line = 'Al Wu, phone 12';
    const out = checkClientFields(JSON.stringify({ name: 'Al Wu', siteAddress: '', phone: '12', email: '' }), line);
    expect(out.fields).toEqual({ name: 'Al Wu', siteAddress: '', phone: '', email: '' });
    expect(out.dropped).toBe(1);
  });

  it('V33: 10,000 points pass; one more is refused', () => {
    const strokes = (n: number) => Array.from({ length: Math.ceil(n / 1000) }, (_, s) => ({
      p: Array.from({ length: Math.min(1000, n - s * 1000) }, (_, i) => [i % 1000, 500, s * 1000 + i]).flat(),
    }));
    expect(strokesValid(strokes(9999))).toBe(true);
    expect(strokesValid(strokes(10000))).toBe(true);
    expect(strokesValid(strokes(10001))).toBe(false);
  });

  it('V34: a stroke of 4 values, x 1001, a negative or a falling time is refused', () => {
    expect(strokesValid([{ p: [1, 2, 3, 4] }])).toBe(false);
    expect(strokesValid([{ p: [1001, 2, 3] }])).toBe(false);
    expect(strokesValid([{ p: [1, 2, -1] }])).toBe(false);
    expect(strokesValid([{ p: [1, 2, 10, 3, 4, 9] }])).toBe(false);
    expect(strokesValid([{ p: [1, 2, 10, 3, 4, 11] }])).toBe(true);
  });

  it('V35: an empty draft, missing hours and a missing material price each block signing with their reason', () => {
    const base: GateFacts = { status: 'draft', lines: [], complete: true, recalcEqual: true, draftRevision: 2, detailsApprovedRevision: 2, hasNote: true };
    expect(signBlocker(base)).toBe('Add a line.');
    expect(signBlocker({ ...base, lines: [{ needs: ['hours'] }] })).toBe('Add hours on line 1.');
    expect(signBlocker({ ...base, lines: [{ needs: [] }, { needs: ['price:m1'] }] })).toBe('Add a price on line 2.');
    expect(signBlocker({ ...base, lines: [{ needs: [] }] })).toBeNull();
  });

  it('V52: 300 signed orders and one void: the prompt holds the newest 20 works; code counts all 300; at most 900 code points', () => {
    const orders = Array.from({ length: 300 }, (_, i) => ({ number: i + 1, status: 'signed', works: `Work for order ${i + 1}`, totalCents: 1000, days: 0 }));
    const all = [...orders, { number: 301, status: 'void', works: 'Voided work', totalCents: 5000, days: 3 }];
    const works = jobSummaryWorks(all);
    expect(works).toHaveLength(20);
    expect(works[0]).toBe('Work for order 300');
    expect(works).not.toContain('Work for order 1');
    expect(works).not.toContain('Voided work');
    const p = buildPrompt('job_summary', { works });
    expect([...p.text].length).toBeLessThan(2000);
    const signed = all.filter((o) => o.status === 'signed').map((o) => ({ label: `Change order ${o.number}`, works: o.works, totalCents: o.totalCents, days: o.days }));
    const text = buildJobSummary(CODE_SUMMARY_INTRO, signed, 'CAD');
    expect(text).toContain('300 signed changes add $3,000.00 to the price and 0 days to the job.');
    expect([...text].length).toBeLessThanOrEqual(900);
    expect(text.endsWith('See the ledger export for every change.')).toBe(true);
  });

  it('V56: a cell starting with =, +, - or @ gets an apostrophe; plain numbers stay numbers', () => {
    expect(csvCell('=HYPERLINK("x")')).toBe(`"'=HYPERLINK(""x"")"`);
    expect(csvCell('+1')).toBe("'+1");
    expect(csvCell('-2')).toBe("'-2");
    expect(csvCell('@a')).toBe("'@a");
    expect(csvCell('372.60')).toBe('372.60');
  });

  it('V60: two orders with one number get different labels', () => {
    const a = { number: 3, orderKey: 'aaaaaaaaabc123' };
    const b = { number: 3, orderKey: 'bbbbbbbbbdef456' };
    expect(orderTitle(a, [a, b])).not.toBe(orderTitle(b, [a, b]));
  });

  it('V61: an unknown field in a model answer is refused by the schema', () => {
    const line = { work: 'Install pot lights', source: 'add two pot lights', trade: 'electrical', qty: 2, unit: 'each', credit: false, materials: [] };
    expect(schemaGuard().check('scope-draft.schema.json', { lines: [line] }).ok).toBe(true);
    expect(schemaGuard().check('scope-draft.schema.json', { lines: [{ ...line, price: 5 }] }).ok).toBe(false);
  });
});
