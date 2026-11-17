import { describe, it, expect } from 'vitest';
import { loadShared } from './fixtures';
import { roundHalfAway, mul, add, parseQtyMilli } from '../../src/domain/numbers';

type Cases = Record<string, Record<string, any>[]>;
const P = loadShared<Cases>('fixtures/pricing.cases.json');

describe('number rules (spec 6.1)', () => {
  it.each(P.rounding!)('roundHalfAway($n, $d)', (c: any) => expect(roundHalfAway(c.n, c.d)).toBe(c.out));
  it('refuses a divisor of 0 or below', () => {
    expect(() => roundHalfAway(1, 0)).toThrow();
    expect(() => roundHalfAway(1, -5)).toThrow();
  });
  it('refuses an unsafe product or sum', () => {
    expect(mul(9999999, 9999000)).toBe(99989990001000);
    expect(() => mul(2 ** 40, 2 ** 20)).toThrow();
    expect(() => add(Number.MAX_SAFE_INTEGER, 1)).toThrow();
  });
  it('parses quantities to thousandths without floating point (V08)', () => {
    expect(parseQtyMilli('2')).toBe(2000);
    expect(parseQtyMilli('1.5')).toBe(1500);
    expect(parseQtyMilli('0.001')).toBe(1);
    expect(parseQtyMilli(2.5)).toBe(2500);
    expect(parseQtyMilli('1.2345')).toBeNull();
    expect(parseQtyMilli(0.0004)).toBeNull();
    expect(parseQtyMilli('0')).toBeNull();
    expect(parseQtyMilli('-1')).toBeNull();
    expect(parseQtyMilli('abc')).toBeNull();
  });
});
