import { describe, expect, it } from 'vitest';
import { loadShared } from './fixtures';
import { checkIntro, checkScopeDraft } from '../../src/domain/checks';
import { buildNote, CODE_INTRO } from '../../src/domain/signing';
import { bundledCents, materialCents } from '../../src/domain/pricing';
import { materialName } from '../../src/domain/format';
import { parseMaterialQtyMilli } from '../../src/domain/numbers';
import type { Currency, Line, PriceItem } from '../../src/domain/types';

const cases = loadShared<{
  intros: { id: string; text: string | null; works: string[]; ok: boolean }[];
  notes: { id: string; intro: string; totalCents: number; currency: Currency; complete: boolean; lines: Line[]; expected: string }[];
  quantities: {
    id: string; ask: string; reply?: string; text?: string; expected: number; bundledCents: number;
    edit?: string; materialText: string; materialCents: number;
  }[];
}>('fixtures/client-note.cases.json');
const book = loadShared<{ priceBook: PriceItem[] }>('fixtures/workspace.w1.json').priceBook;

describe('Client note', () => {
  it.each(cases.intros)('$id', ({ text, works, ok }) => {
    const result = checkIntro(text ?? '', works);
    expect(result.ok).toBe(ok);
    expect(result.ok ? result.text : CODE_INTRO).toBe(ok ? text?.trim() : CODE_INTRO);
  });

  it.each(cases.notes)('$id', ({ intro, totalCents, currency, complete, lines, expected }) => {
    const note = buildNote(intro, totalCents, 1, currency, complete, lines);
    expect(note).toBe(expected);
    expect([...note].length).toBeLessThanOrEqual(400);
  });

  it.each(cases.quantities)('$id', (c) => {
    const raw = c.reply ? loadShared<{ raw: string }>(`fixtures/${c.reply}`).raw : c.text!;
    const out = checkScopeDraft(raw, { askScrubbed: c.ask, tradesWithRate: ['electrical'], book, currency: 'CAD' });
    expect(out.failed).toBe(false);
    expect(out.lines).toHaveLength(1);
    const line = out.lines[0]!;
    const material = line.materials[0]!;
    if (c.edit !== undefined) {
      expect(material.qtyMilli).toBe(0);
      material.qtyMilli = parseMaterialQtyMilli(c.edit, material.clientSupplies)!;
    }
    expect(bundledCents(line)).toBe(c.bundledCents);
    expect(material.qtyMilli).toBe(c.expected);
    expect(materialName(material)).toBe(c.materialText);
    expect(materialCents(material)).toBe(c.materialCents);
    if (material.clientSupplies) {
      const note = buildNote(CODE_INTRO, 0, out.daysAdded, 'CAD', true, [line]);
      expect(note).toContain(`${line.credit ? 'You no longer supply' : 'You supply'}: ${c.materialText}.`);
    }
  });
});
