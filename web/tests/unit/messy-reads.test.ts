import { describe, expect, it } from 'vitest';
import { checkClauseCards, checkIntro, checkScopeDraft, checkSummaryIntro } from '../../src/domain/checks';
import { routerGuard } from '../../src/domain/schemas';
import { answerJson } from '../../kit/answerJson';
import { loadShared } from './fixtures';

type Case<T> = { id: string; input: string; raw: string; check: T };
const cases = loadShared<{
  scope: Case<{ credit?: boolean[]; work?: string[]; days?: number; minutes?: number; left?: string[]; failed?: boolean }>[];
  clause: Case<{ kinds: string[]; days?: number; quote?: string }>[];
  note: (Case<string | null> & { works: string[] })[];
  summary: Case<boolean>[];
}>('fixtures/scope-clause-intro-phone-sweep.json');

describe('Messy phone replies', () => {
  it.each(cases.scope)('$id', ({ input, raw, check }) => {
    const result = checkScopeDraft(raw, { askScrubbed: input, tradesWithRate: [], book: [], currency: 'CAD' });
    expect(result.failed).toBe(check.failed ?? false);
    expect(routerGuard().check('scope-draft.schema.json', answerJson(raw)).ok).toBe(!check.failed);
    if (check.credit) expect(result.lines.map((line) => line.credit)).toEqual(check.credit);
    if (check.work) expect(result.lines.map((line) => line.work)).toEqual(check.work);
    if (check.days !== undefined) expect(result.daysAdded).toBe(check.days);
    if (check.minutes !== undefined) expect(result.lines[0]?.minutes).toBe(check.minutes);
    if (check.left) expect(result.leftOut.map((row) => row.work)).toEqual(check.left);
  });

  it.each(cases.clause)('$id', ({ input, raw, check }) => {
    const { cards } = checkClauseCards(raw, input);
    expect(cards.map((card) => card.kind).sort()).toEqual([...check.kinds].sort());
    expect(cards.find((card) => card.days !== undefined)?.days).toBe(check.days);
    if (check.quote) expect(cards[0]?.quote).toBe(check.quote);
    for (const card of cards) expect(input).toContain(card.quote);
  });

  it.each(cases.note)('$id', ({ raw, works, check }) => {
    const result = checkIntro(raw, works);
    expect(result.ok ? result.text : null).toBe(check);
  });

  it.each(cases.summary)('$id', ({ raw, check }) => {
    expect(checkSummaryIntro(raw).ok).toBe(check);
  });
});
