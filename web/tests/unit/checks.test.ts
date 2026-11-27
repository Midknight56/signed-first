import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import {
  isTimeOnly,
  isSuppliesStatement,
  checkScopeDraft, checkSecondReader, checkClauseCards, checkClientFields, checkIntro, checkSummaryIntro,
  buildJobSummary, CODE_SUMMARY_INTRO,
} from '../../src/domain/checks';
import { buildPrompt, estimateTokens } from '../../src/domain/prompts';
import { scrub } from '../../src/domain/scrub';
import { priceOrder, ratesFromBusiness } from '../../src/domain/pricing';
import type { PriceItem, Trade } from '../../src/domain/types';

type Rows = Record<string, any>[];
const G = loadShared<{ trades: Trade[]; drafts: Rows; guard: Rows; reader: Rows; clause: Rows; client: Rows; notes: Rows; summaries: Rows }>('fixtures/guard.cases.json');
const W1 = loadShared<{ priceBook: PriceItem[]; job: any; business: any }>('fixtures/workspace.w1.json');
const book: PriceItem[] = W1.priceBook.map((p) => ({ ...p, currency: 'CAD', confirmed: true }));
const raw = (path: string) => loadShared<{ raw: string }>(`fixtures/${path}`).raw;
const ctx = (ask: string, trades?: Trade[]) => ({ askScrubbed: ask, tradesWithRate: trades ?? G.trades, book, currency: 'CAD' as const });

describe('A1 scope draft check (spec 5.2), the asks', () => {
  it.each(G.drafts)('$id', (c) => {
    const out = checkScopeDraft(raw(c.reply), ctx(c.ask));
    expect(out.failed).toBe(false);
    expect(out.lines).toEqual(c.lines);
    expect(out.daysAdded).toBe(c.daysAdded);
    expect(out.dropped).toBe(c.dropped);
    expect(out.droppedLines).toEqual(c.droppedLines);
  });
});

describe('A1 guard cases (G1 to G7, V04, V05, V08, V10)', () => {
  it.each(G.guard)('$id', (c) => {
    const out = checkScopeDraft(raw(c.reply), ctx(c.ask, c.trades));
    if (c.failed) {
      expect(out.failed).toBe(true);
      expect(out.lines).toEqual([]);
      return;
    }
    expect(out.lines.map((l) => l.work)).toEqual(c.keptWorks);
    expect(out.dropped).toBe(c.dropped);
    if (c.droppedLines) expect(out.droppedLines).toEqual(c.droppedLines);
    if (c.leftOut) expect((out as { leftOut?: unknown[] }).leftOut).toEqual(c.leftOut);
    if (c.minutes) expect(out.lines.map((l) => l.minutes)).toEqual(c.minutes);
    if (c.minutesFrom) expect(out.lines.map((l) => l.minutesFrom)).toEqual(c.minutesFrom);
    if (c.credit) expect(out.lines.map((l) => l.credit)).toEqual(c.credit);
    if (c.needs) expect(out.lines.map((l) => l.needs)).toEqual(c.needs);
    if (c.pricedNeeds) expect(priceOrder(out.lines, ratesFromBusiness(W1.business), new Set()).lines.map((l) => l.needs)).toEqual(c.pricedNeeds);
    if (c.daysAdded !== undefined) expect(out.daysAdded).toBe(c.daysAdded);
  });
});

describe('A3 second reader check (spec 5.4)', () => {
  it.each(G.reader)('$id', (c) => {
    const out = checkSecondReader(raw(c.reply), {
      askScrubbed: c.ask,
      lines: c.lineSources.map((s: string, i: number) => ({ source: s, taskItemId: c.lineItems[i] })),
      book,
      currency: 'CAD',
    });
    if (c.failed) return expect(out.failed).toBe(true);
    expect(out.status).toBe(c.status);
    expect(out.missed).toEqual(c.missed);
    expect(out.dropped).toBe(c.dropped);
  });
});

describe('A4 clause cards check (spec 5.5)', () => {
  const c1 = loadShared<{ text: string }>('fixtures/clause.c1.json');
  it.each(G.clause)('$id', (c) => {
    const out = checkClauseCards(raw(c.reply), c1.text);
    if (c.failed) {
      expect(out.failed).toBe(true);
      expect(out.cards).toEqual([]);
      return;
    }
    expect([out.cards.length, out.dropped]).toEqual([c.kept, c.dropped]);
  });
  it('keeps a full exception and leaves an optional item out', () => {
    const quote = 'Sign the change before work unless it is emergency shoring.';
    const clause = quote + ' The date may be left blank.';
    const cards = [
      { kind: 'signed_before_work', quote: 'Sign the change before work' },
      { kind: 'other', quote: 'The date' },
      { kind: 'signed_before_work', quote },
    ];
    expect(checkClauseCards(JSON.stringify({ cards }), clause)).toEqual({ failed: false, cards: [cards[2]], dropped: 2 });
  });
});

describe('A0 client fields check (spec 5.1)', () => {
  it.each(G.client)('$id', (c) => {
    const out = checkClientFields(raw(c.reply), c.line);
    expect(out.fields).toEqual(c.out);
    expect(out.dropped).toBe(c.dropped);
    expect(out.nothingFilled).toBe(!!c.nothingFilled);
  });
  // The first case is a real answer of Chrome's model, 26 Nov 2026 (1 of 10 reads).
  it.each([
    ['Dana Reyes, 14 Elm Street, Dartmouth, 902 555 0142, dana@example.com', '14 Elm Street, Dartmouth, 902 555 0142', '14 Elm Street, Dartmouth'],
    ['Dana Reyes, 14 Elm Street, Dartmouth, dana@example.com', '14 Elm Street, Dartmouth, dana@example.com', '14 Elm Street, Dartmouth'],
    ['Dana, 14 Elm Street, phone 902-555-0142', '14 Elm Street, phone 902-555-0142', '14 Elm Street'],
    ['Dana, 14 Elm Street, (902) 555 0142, Dartmouth', '14 Elm Street, (902) 555 0142, Dartmouth', '14 Elm Street, Dartmouth'],
    ['Dana, 14 Elm Street, 555-0142', '14 Elm Street, 555-0142', '14 Elm Street'],
    ['Dana, +1 902 555 0142', '+1 902 555 0142', ''],
    ['Dana, 1200 Highway 102, Unit 4, Boston MA 02134-1234', '1200 Highway 102, Unit 4, Boston MA 02134-1234', '1200 Highway 102, Unit 4, Boston MA 02134-1234'],
    ['Dana, 12 4th Avenue, Halifax B3K 2S7', '12 4th Avenue, Halifax B3K 2S7', '12 4th Avenue, Halifax B3K 2S7'],
  ])('the address holds no phone or email: %s', (line, address, kept) => {
    const out = checkClientFields(JSON.stringify({ name: 'Dana', siteAddress: address, phone: '', email: '' }), line);
    expect(out.fields.siteAddress).toBe(kept);
  });
  it.each([
    ['drop at 17 Yarrow Ln (rear door); for Oona Fen', '17 Yarrow Ln (rear door)', '17 Yarrow Ln'],
    ['17 Yarrow Ln [use the bell], Dartmouth', '17 Yarrow Ln [use the bell], Dartmouth', '17 Yarrow Ln, Dartmouth'],
    ['17 Yarrow Ln, Dartmouth, use the side entrance', '17 Yarrow Ln, Dartmouth, use the side entrance', '17 Yarrow Ln, Dartmouth'],
    ['17 Yarrow Ln; just knock', '17 Yarrow Ln; just knock', '17 Yarrow Ln'],
    ['17 Yarrow Ln', '17 Yarrow Ln (rear door)', '17 Yarrow Ln'],
    ['18 Yarrow Ln (rear door)', '17 Yarrow Ln (rear door)', ''],
    ['rear door 2', 'rear door 2', ''],
    ['Yarrow Ln, rear door 2', 'Yarrow Ln, rear door 2', ''],
  ])('keeps only a valid address stated in the line: %s', (line, address, kept) => {
    const out = checkClientFields(JSON.stringify({ name: '', siteAddress: address, phone: '', email: '' }), line);
    expect(out.fields.siteAddress).toBe(kept);
    expect(out.leftOut).toEqual(kept ? [] : ['siteAddress']);
  });
  it('a reply that is not JSON fills nothing', () => {
    expect(checkClientFields('no', 'Dana, 902 555 0143').nothingFilled).toBe(true);
  });
  it.each(["Don't call 555-0105", 'Do not call 555-0105', 'No: 555-0105', 'No llame al 555-0105',
    '555-0105 (do not call), use 555-0106'])('leaves out a denied number in %s', (line) => {
    const fields = { name: '', siteAddress: '', phone: '555-0105', email: 'mail@sample.invalid' };
    const input = line + '; use mail@sample.invalid';
    expect(checkClientFields(JSON.stringify(fields), input)).toEqual({
      fields: { ...fields, phone: '' }, leftOut: ['phone'], dropped: 1, nothingFilled: false,
    });
  });
  it('names the denied email and the mixed address', () => {
    const fields = { name: 'occupant:unknown', siteAddress: 'BILL 18 Acornreach JOB 80 Siltbank Mews',
      phone: '555-0106', email: 'old@sample.invalid' };
    const input = "occupant:unknown; BILL 18 Acornreach JOB 80 Siltbank Mews; don't use old@sample.invalid; 555-0105? no, 555-0106";
    expect(checkClientFields(JSON.stringify(fields), input)).toEqual({
      fields: { name: '', siteAddress: '', phone: fields.phone, email: '' },
      leftOut: ['name', 'siteAddress', 'email'], dropped: 3, nothingFilled: false,
    });
  });
});

describe('A2 and A5 text checks', () => {
  it.each(G.notes)('A2 $id', (c) => expect(checkIntro(raw(c.reply), ['Install pot lights in the hall']).ok).toBe(c.ok));
  it('does not present a placeholder alone as work', () => {
    expect(checkIntro('We will pending only.', ['pending only']).ok).toBe(false);
  });
  it.each(G.summaries)('A5 $id', (c) => expect(checkSummaryIntro(raw(c.reply)).ok).toBe(c.ok));
  it.each([
    'The trim was requested by the client.',
    'The trim was asked for at the request of the homeowner.',
    'The trim was asked by the contractor.',
    'Client requested trim.',
    'Owner asked for trim.',
    'Trim was added per the customer.',
    'Trim was added at the owner\u2019s request.',
  ])('drops unsupported request attribution in "%s"', (sentence) => {
    const first = 'The scope changed.';
    const last = 'The hall gets new trim.';
    expect(checkSummaryIntro(`${first} "${sentence}" ${last}`)).toEqual({ ok: true, text: `${first} ${last}` });
    expect(checkSummaryIntro(sentence)).toEqual({ ok: false, text: '' });
  });
  it('keeps request attribution supported by the same role in the signed work', () => {
    const text = 'The trim was added at the request of the owner.';
    expect(checkSummaryIntro(text, true, ['OWNER asked for hall trim'])).toEqual({ ok: true, text });
    expect(checkSummaryIntro(text, true, ['Client asked for hall trim', 'Trim was not requested by the owner']))
      .toEqual({ ok: false, text: '' });
  });
  it('A5 full summary: count, money, days, ledger lines, code intro', () => {
    const s = buildJobSummary(CODE_SUMMARY_INTRO, [
      { label: 'Change order 1', works: 'Move the outlet behind the tv wall', totalCents: 12696, days: 0 },
      { label: 'Change order 3', works: 'Install pot lights in the hall', totalCents: 37260, days: 1 },
    ], 'CAD');
    expect(s).toBe(
      'These are the signed changes on this job. 2 signed changes add $499.56 to the price and 1 day to the job. ' +
        'Change order 1: Move the outlet behind the tv wall, +$126.96. Change order 3: Install pot lights in the hall, +$372.60.',
    );
    const many = Array.from({ length: 40 }, (_, i) => ({ label: `Change order ${i + 1}`, works: 'Paint the long hall wall and trim', totalCents: -1000, days: 0 }));
    const t = buildJobSummary(CODE_SUMMARY_INTRO, many, 'CAD');
    expect([...t].length).toBeLessThanOrEqual(900);
    expect(t).toContain('reduce the price by $400.00');
    expect(t.endsWith('See the ledger export for every change.')).toBe(true);
  });
});

describe('prompt builders (spec 6.4, D1, D3)', () => {
  const sctx = { clientName: W1.job.clientName, siteAddress: W1.job.siteAddress, clientContact: W1.job.clientContact, businessName: W1.business.businessName };
  const personalAsk = 'Dana Whitfield at 14 Birch Lane, call 902 555 0143 or dana@example.com: Tall Thistle will add two pot lights';
  const facts = {
    ask: scrub(personalAsk, sctx),
    trades: G.trades,
    works: [scrub('Install pot lights for Dana', sctx)],
    lineRows: [{ work: 'Install pot lights', source: 'add two pot lights' }],
    clause: scrub('The Owner Dana Whitfield must sign. ' + 'x'.repeat(10), sctx),
    line: 'ignored',
  };
  const features = ['scope_draft', 'scope_draft_tools', 'client_summary', 'second_reader', 'clause_cards', 'job_summary'] as const;
  it.each(features)('D1 %s holds no personal detail', (f) => {
    const p = buildPrompt(f, facts);
    for (const bad of ['Dana', 'Whitfield', '902 555 0143', 'example.com', 'Birch', 'strokes', 'Tall Thistle']) expect(p.text).not.toContain(bad);
    expect(p.text).not.toMatch(/\{\{[A-Z_]+\}\}/);
    expect(p.text).toBe(p.instructions + p.input);
  });
  it.each(features)('D3 %s stays under 3,000 estimated tokens at the largest inputs', (f) => {
    const big = {
      ask: 'a'.repeat(600), trades: G.trades, works: Array.from({ length: 20 }, () => 'w'.repeat(120)),
      lineRows: Array.from({ length: 12 }, () => ({ work: 'w'.repeat(120), source: 's'.repeat(200) })), clause: 'c'.repeat(6000), line: 'l'.repeat(200),
    };
    expect(estimateTokens(buildPrompt(f, big).text)).toBeLessThan(3000);
  });
  it('client_line takes the raw line (it never leaves the device)', () => {
    expect(buildPrompt('client_line', facts).text).toContain('"""ignored"""');
  });
});

describe('a schema break refuses the whole answer before any content check drops a row', () => {
  const ask = 'add two pot lights in the hall';
  const good = { work: 'Install pot lights', source: 'add two pot lights in the hall', trade: 'electrical', qty: 2, unit: 'each', credit: false, materials: [] };
  const notInWords = { ...good, work: 'Add a ceiling fan', source: 'add a ceiling fan' };
  it('A1: one bad row fails the answer; no rows kept and none counted as left out', () => {
    const out = checkScopeDraft(JSON.stringify({ lines: [good, notInWords, { ...good, qty: -1 }] }), ctx(ask));
    expect([out.failed, out.lines, out.dropped, out.droppedLines]).toEqual([true, [], 0, []]);
  });
  it('A1: with the shape right, the row not in the words is dropped and kept for the left out sheet', () => {
    const out = checkScopeDraft(JSON.stringify({ lines: [good, notInWords] }), ctx(ask));
    expect([out.failed, out.lines.length, out.dropped, out.droppedLines]).toEqual([false, 1, 1, ['Add a ceiling fan']]);
  });
  const reader = (missed: unknown[]) => checkSecondReader(JSON.stringify({ missed }), { askScrubbed: ask, lines: [], book, currency: 'CAD' });
  it('A3: one bad item fails the answer', () => {
    expect(reader([{ item: 'Fan', quote: 'add a ceiling fan' }, { item: 'Lights' }]).failed).toBe(true);
  });
  it('A3: with the shape right, a quote not in the words is dropped and the result never reads as agreement', () => {
    const out = reader([{ item: 'Fan', quote: 'add a ceiling fan' }]);
    expect([out.failed, out.status, out.missed, out.dropped]).toEqual([false, 'missed', [], 1]);
  });
  const clause = loadShared<{ text: string }>('fixtures/clause.c1.json').text;
  it('A4: one bad card fails the answer', () => {
    const out = checkClauseCards(JSON.stringify({ cards: [{ kind: 'other', quote: 'not in this clause at all' }, { kind: 'made_up', quote: 'x' }] }), clause);
    expect([out.failed, out.cards, out.dropped]).toEqual([true, [], 0]);
  });
  it('A4: with the shape right, a quote not in the clause is dropped and counted', () => {
    const out = checkClauseCards(JSON.stringify({ cards: [{ kind: 'other', quote: 'not in this clause at all' }] }), clause);
    expect([out.failed, out.cards, out.dropped]).toEqual([false, [], 1]);
  });
});

describe('A1 time only lines (spec 5.2 step 6b, lead pick 17 Nov)', () => {
  it.each([
    ['add one day', true], ['adds one day', true], ['1 extra day', true], ['two more hours', true], ['half a day', true],
    ['add a week to the schedule', true], ['add one day of drywall patching', false], ['2 hours of labour', false],
    ['install pot lights', false], ['day rate electrician', false], ['add pot lights', false],
  ])('%s -> %s', (work, yes) => expect(isTimeOnly(work)).toBe(yes));
});

describe('A1 supplies statements (spec 5.2 step 6c, lead pick 17 Nov)', () => {
  it.each([
    ['client supplies fixtures', true], ['homeowner provided the tile', true], ['the customer will bring the vanity', true],
    ['move the outlet by the door', false], ['supply and install a new sink', false], ['add two pot lights in the hall', false],
    // A source that also names other work is not only a supplies statement (cloud answer of 17 Nov, 9:52 PM).
    ['add two pot lights in the hall, client supplies fixtures, adds one day', false],
    ['client supplies fixtures; owner provided the tile', true],
  ])('%s -> %s', (source, yes) => expect(isSuppliesStatement(source)).toBe(yes));
});
