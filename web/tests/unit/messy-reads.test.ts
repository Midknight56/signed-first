import { describe, expect, it } from 'vitest';
import { checkClauseCards, checkIntro, checkScopeDraft, checkSummaryIntro } from '../../src/domain/checks';
import { routerGuard } from '../../src/domain/schemas';
import { answerJson } from '../../kit/answerJson';
import { loadShared } from './fixtures';

type Case<T> = { id: string; input: string; raw: string; check: T };
type Reads = {
  scope: Case<{ credit?: boolean[]; work?: string[]; qty?: number[]; days?: number; minutes?: number; dropped?: string[]; left?: string[]; failed?: boolean }>[];
  clause: Case<{ kinds: string[]; days?: number; quote?: string }>[];
  note: (Case<string | null> & { works: string[] })[];
  summary: Case<boolean>[];
};
const cases = loadShared<Reads>('fixtures/scope-clause-intro-phone-sweep.json');
const phone = loadShared<Pick<Reads, 'scope' | 'note'>>('fixtures/client-scope-phone-replies.json');

describe('Messy phone replies', () => {
  it.each([...phone.scope, ...cases.scope.map((row) => ({ ...row, id: `earlier ${row.id}` }))])('$id', ({ input, raw, check }) => {
    const result = checkScopeDraft(raw, { askScrubbed: input, tradesWithRate: [], book: [], currency: 'CAD' });
    expect(result.failed).toBe(check.failed ?? false);
    expect(routerGuard().check('scope-draft.schema.json', answerJson(raw)).ok).toBe(!check.failed);
    if (check.credit) expect(result.lines.map((line) => line.credit)).toEqual(check.credit);
    if (check.work) expect(result.lines.map((line) => line.work)).toEqual(check.work);
    if (check.qty) expect(result.lines.map((line) => line.qtyMilli)).toEqual(check.qty);
    if (check.days !== undefined && result.lines.length) expect(result.daysAdded).toBe(check.days);
    if (check.minutes !== undefined) expect(result.lines[0]?.minutes).toBe(check.minutes);
    if (check.left) expect(result.leftOut.map((row) => row.work)).toEqual(check.left);
    if (check.dropped) expect(result.droppedLines).toEqual(check.dropped);
  });

  it.each(cases.clause)('$id', ({ input, raw, check }) => {
    const { cards } = checkClauseCards(raw, input);
    expect(cards.map((card) => card.kind).sort()).toEqual([...check.kinds].sort());
    expect(cards.find((card) => card.days !== undefined)?.days).toBe(check.days);
    if (check.quote) expect(cards[0]?.quote).toBe(check.quote);
    for (const card of cards) expect(input).toContain(card.quote);
  });

  it.each([...phone.note, ...cases.note.map((row) => ({ ...row, id: `earlier ${row.id}` }))])('$id', ({ raw, works, check }) => {
    const result = checkIntro(raw, works);
    expect(result.ok ? result.text : null).toBe(check);
  });

  it.each(cases.summary)('$id', ({ raw, check }) => {
    expect(checkSummaryIntro(raw).ok).toBe(check);
  });
});
