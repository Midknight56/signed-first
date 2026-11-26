// A phone model answered "1. **Circle**" and a screen drew the marks (Pixel, 25 Nov 2026). Every field a model writes
// in its own words is taken in as plain text (kit plainAnswer): the draft's work and material names, what was left out,
// the second reader's missed work, and the client note's first line. The client's own quoted words are never changed.
import { it, expect } from 'vitest';
import { checkScopeDraft, checkSecondReader, checkIntro } from '../../src/domain/checks';

const ask = 'add two pot lights in the hall';
const draft = (lines: object[]) => checkScopeDraft(JSON.stringify({ lines }), { askScrubbed: ask, tradesWithRate: ['electrical'], book: [], currency: 'CAD' });
const line = { work: '**Install** pot lights in the *hall*', source: ask, trade: 'electrical', qty: 2, unit: 'each', credit: false, materials: [{ name: '`Pot light` fixture', qty: 2, unit: 'each', clientSupplies: true }] };

it('the draft\'s work and material names are plain', () => {
  const r = draft([line]);
  expect(r.failed).toBe(false);
  expect(r.lines.map((l) => [l.work, l.materials[0]!.name, l.source])).toEqual([['Install pot lights in the hall', 'Pot light fixture', ask]]);
});

it('the words of a line that was left out are plain', () => {
  const r = draft([line, { ...line, work: '__Paint__ the ceiling', source: 'paint the ceiling' }]);
  expect(r.droppedLines).toEqual(['Paint the ceiling']);
});

it('the second reader\'s missed work is plain, and its quote is the client\'s own words', () => {
  const r = checkSecondReader(JSON.stringify({ missed: [{ item: '**Move** the outlet', quote: ask }] }), { askScrubbed: ask, lines: [], book: [], currency: 'CAD' });
  expect(r.missed).toEqual([{ item: 'Move the outlet', quote: ask }]);
});

it('the client note\'s first line is plain', () => {
  expect(checkIntro('We will install the **door**.', ['Install the door'])).toEqual({ ok: true, text: 'We will install the door.' });
});
