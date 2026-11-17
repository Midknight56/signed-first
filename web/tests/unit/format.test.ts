import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import {
  fmtMoney, fmtDelta, daysPhrase, fmtDaysDelta, fmtHours, fmtQty, fmtPercent, recordCode, fmtTime, fmtDate,
} from '../../src/domain/format';

type Cases = Record<string, Record<string, any>[]>;
const F = loadShared<Cases>('fixtures/format.cases.json');

describe('formats (spec 6.6)', () => {
  it.each(F.fmtMoney!)('fmtMoney $cents $currency', (c: any) => expect(fmtMoney(c.cents, c.currency)).toBe(c.out));
  it.each(F.fmtDelta!)('fmtDelta $cents', (c: any) => expect(fmtDelta(c.cents, c.currency)).toBe(c.out));
  it.each(F.daysPhrase!)('daysPhrase $n', (c: any) => expect(daysPhrase(c.n)).toBe(c.out));
  it.each(F.fmtDaysDelta!)('fmtDaysDelta $n', (c: any) => expect(fmtDaysDelta(c.n)).toBe(c.out));
  it.each(F.fmtHours!)('fmtHours $minutes', (c: any) => expect(fmtHours(c.minutes)).toBe(c.out));
  it.each(F.fmtQty!)('fmtQty $qtyMilli $unit', (c: any) => expect(fmtQty(c.qtyMilli, c.unit)).toBe(c.out));
  it.each(F.fmtPercent!)('fmtPercent $bp', (c: any) => expect(fmtPercent(c.bp)).toBe(c.out));
  it.each(F.recordCode!)('recordCode', (c: any) => expect(recordCode(c.hash)).toBe(c.out));
  it.each(F.fmtTime!)('fmtTime $iso', (c: any) => expect(fmtTime(c.iso, c.offsetMinutes)).toBe(c.out));
  it.each(F.fmtDate!)('fmtDate $date', (c: any) => expect(fmtDate(c.date)).toBe(c.out));
});
