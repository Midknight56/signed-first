// A device model may answer a bare list in a ```json fence, with words around it, where the check wants an object with
// one list (kit row 21, web kit answerJson.ts). Each check reads that shape the same as the plain object.
import { describe, expect, it } from 'vitest';
import { checkClauseCards, checkScopeDraft, checkSecondReader } from '../../src/domain/checks';
import type { PriceItem, Trade } from '../../src/domain/types';
import { loadShared } from './fixtures';

const CTX_ASK = 'add a ceiling fan';
const W1 = loadShared<{ priceBook: PriceItem[] }>('fixtures/workspace.w1.json');
const book: PriceItem[] = W1.priceBook.map((p) => ({ ...p, currency: 'CAD', confirmed: true }));
const trades: Trade[] = ['electrical', 'carpentry'];

const fenced = (list: unknown) => `Here is the list:\n\`\`\`json\n${JSON.stringify(list)}\n\`\`\`\nThat is all.`;

describe('a bare list in a fence with words around it', () => {
  it('A1 scope draft', () => {
    const lines = [{ work: 'add a ceiling fan', source: 'add a ceiling fan', trade: 'electrical', qty: 1, unit: 'each', credit: false, materials: [] }];
    const ctx = { askScrubbed: CTX_ASK, tradesWithRate: trades, book, currency: 'CAD' as const };
    const plain = checkScopeDraft(JSON.stringify({ lines }), ctx);
    expect([plain.failed, plain.lines.length]).toEqual([false, 1]);
    const out = checkScopeDraft(fenced(lines), ctx);
    expect([out.failed, out.lines.map((l) => l.work)]).toEqual([false, plain.lines.map((l) => l.work)]);
  });

  it('A3 second reader', () => {
    const missed = [{ item: 'Fan', quote: 'add a ceiling fan' }];
    const ctx = { askScrubbed: CTX_ASK, lines: [], book, currency: 'CAD' as const };
    const plain = checkSecondReader(JSON.stringify({ missed }), ctx);
    expect(plain.failed).toBe(false);
    expect(checkSecondReader(fenced(missed), ctx)).toEqual(plain);
  });

  it('A4 clause cards', () => {
    const clause = 'Changes must be signed before the work starts.';
    const cards = [{ kind: 'other', quote: 'not in this clause at all' }];
    const plain = checkClauseCards(JSON.stringify({ cards }), clause);
    expect([plain.failed, plain.dropped]).toEqual([false, 1]);
    expect(checkClauseCards(fenced(cards), clause)).toEqual(plain);
  });
});
